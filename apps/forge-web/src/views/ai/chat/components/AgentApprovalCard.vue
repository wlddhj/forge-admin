<template>
  <div v-if="settled" class="approval-result" role="status">
    <DictValue :dict-type="DICT_TYPE.AI_AGENT_TODO_STATUS" :value="settled.status" />
    <span>工具审批 · 待办 #{{ settled.todoId }}</span>
    <span v-if="state === 'RUNNING'">{{ settled.status === 'APPROVED' ? '正在恢复原运行…' : '正在结束本轮调用…' }}</span>
  </div>
  <section v-else-if="waiting" class="approval-card" aria-label="工具审批" :aria-busy="submitting">
    <header>
      <el-icon aria-hidden="true"><Clock /></el-icon>
      <strong>{{ canApprove || canReject ? '请确认工具调用' : '等待人工审批' }}</strong>
      <span v-if="todoId" class="identifier">待办 #{{ todoId }}</span>
    </header>
    <p v-if="!mayReview || review && !review.canApprove && !review.canReject && !review.unavailable" class="hint">
      已生成待办，等待有权限的审批人处理。处理后将在这里更新结果。
    </p>
    <p v-else-if="loading" role="status" class="hint">正在核对本次调用…</p>
    <div v-else-if="error" role="alert" class="notice">
      {{ error }}
      <el-button link type="primary" class="refresh" @click="refresh()">刷新待办</el-button>
    </div>
    <template v-else-if="review">
      <p v-if="review.unavailable" class="notice">
        无法核对全部调用或授权已变化，当前不能通过。
        <el-button link type="primary" @click="refresh()">重新核对</el-button>
      </p>
      <template v-else>
        <p v-if="review.calls.length > 1" class="hint">本次决定将同时应用于以下 {{ review.calls.length }} 项调用。</p>
        <ol class="calls">
          <li v-for="(call, index) in review.calls" :key="index">
            <div v-if="call.expert" class="expert">{{ call.expert }}</div>
            <strong class="target">{{ call.title }}</strong>
            <dl v-if="Object.keys(call.parameters).length">
              <template v-for="(value, key) in call.parameters" :key="key">
                <dt :title="key">{{ mcpParameterLabel(call.adapter, key) }}</dt>
                <dd>{{ value === '' ? '（空字符串）' : mcpOptionLabel(call.adapter, key, value) }}</dd>
              </template>
            </dl>
            <div v-else class="hint">无额外参数</div>
          </li>
        </ol>
        <p v-if="review.calls.some(call => call.external)" class="notice">
          批准后将向外部服务发送查询请求，结果会交给模型处理。
        </p>
        <p v-if="review.firstApproval" class="notice">
          首次审批通过且查询成功后，本会话内同一 Agent 再次调用该仓库工具时，即使参数变化也可免审批。
        </p>
      </template>
      <template v-if="canApprove || canReject">
        <div v-if="choice === undefined" class="actions">
          <el-button v-if="canReject" size="small" class="reject" @click="choice = false">驳回</el-button>
          <el-button v-if="canApprove" size="small" type="primary" class="approve" @click="choice = true">通过</el-button>
        </div>
        <div v-else ref="confirmation" class="confirmation">
          <strong>{{ choice ? '确认通过并恢复原运行？' : '确认驳回以上调用？' }}</strong>
          <el-input v-model="comment" type="textarea" aria-label="审批意见" placeholder="审批意见（可选）"
            :rows="2" maxlength="500" show-word-limit :disabled="submitting" />
          <div class="actions">
            <el-button size="small" :disabled="submitting" @click="cancel">取消</el-button>
            <el-button size="small" class="confirm" :type="choice ? 'primary' : 'danger'" :loading="submitting"
              @click="submit">
              {{ choice ? '确认通过' : '确认驳回' }}
            </el-button>
          </div>
        </div>
      </template>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { Clock } from '@element-plus/icons-vue'
import { decideChatApproval, getChatApproval, type ChatApprovalReview, type ChatApprovalState } from '@/api/ai/agent'
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { mcpOptionLabel, mcpParameterLabel } from '../../mcp/adapters'
import type { ReplyState } from '../agentProgress'

/** 参数只在当前待办卡片内存活。明细就绪后通知父级校正滚动，已办理时通知父级跟踪原运行。 */
const props = defineProps<{ runId: number | string; state: ReplyState; todo?: ChatApprovalState }>()
const emit = defineEmits<{ ready: []; decided: [state: ChatApprovalState] }>()
const active = ref(true)
const waiting = computed(() => props.state === 'WAITING')
const settled = computed(() => props.todo && props.todo.status !== 'PENDING' ? props.todo : undefined)
const review = ref<ChatApprovalReview>()
const todoId = computed(() => review.value?.todo.todoId || props.todo?.todoId)
const permitted = computed(() => hasPermission('ai:agent:query'))
const approve = computed(() => hasPermission('ai:agent:approve'))
const reject = computed(() => hasPermission('ai:agent:reject'))
const mayReview = computed(() => permitted.value && (approve.value || reject.value))
const canApprove = computed(() => approve.value && review.value?.canApprove && review.value.calls.length && !review.value.unavailable)
const canReject = computed(() => reject.value && review.value?.canReject)
const choice = ref<boolean>()
const confirmation = ref<HTMLElement>()
const comment = ref('')
const error = ref('')
const loading = ref(false)
const submitting = ref(false)
let sequence = 0

function cancel() {
  choice.value = undefined
  comment.value = ''
}

function reset() {
  sequence++
  review.value = undefined
  submitting.value = loading.value = false
  error.value = ''
  cancel()
}

/** 新一轮审批或权限变化时丢弃上次选择和意见，过期响应不能替换另一轮的审批范围。 */
async function refresh() {
  reset()
  if (!active.value || !waiting.value || !mayReview.value || settled.value) return
  const request = sequence
  loading.value = true
  try {
    const data = await getChatApproval(props.runId)
    if (request !== sequence) return
    if (data.todo.runId !== String(props.runId) || (props.todo && data.todo.todoId !== props.todo.todoId)) {
      error.value = '当前待办已变化，请等待同步后重新核对。'
    } else if (data.todo.status !== 'PENDING') {
      emit('decided', data.todo)
    } else {
      review.value = data
    }
  } catch {
    if (request === sequence) error.value = '暂时无法读取审批请求，可稍后刷新或前往人工待办。'
  } finally {
    if (request === sequence) {
      loading.value = false
      emit('ready')
    }
  }
}

/** 提交结果未知时仅允许重新读取，避免自动重试或沿用先前的确认。 */
async function submit() {
  const card = review.value
  const approved = choice.value
  if (submitting.value || !card?.version || !active.value || !waiting.value || !mayReview.value
    || approved === undefined || !(approved ? canApprove.value : canReject.value)) return
  const request = sequence
  submitting.value = true
  try {
    const result = await decideChatApproval(props.runId, {
      todoId: card.todo.todoId, version: card.version, approved, comment: comment.value.trim() || undefined
    })
    if (request !== sequence) return
    if (result.runId !== String(props.runId) || result.todoId !== card.todo.todoId || result.status === 'PENDING') {
      throw new Error('审批状态需要重新核对')
    }
    reset()
    emit('decided', result)
  } catch {
    if (request !== sequence) return
    reset()
    error.value = '未能确认提交结果，请刷新待办核对最新状态。'
  }
}

watch(choice, selected => {
  if (selected !== undefined) void nextTick(() => confirmation.value?.scrollIntoView?.({ block: 'nearest' }))
})
watch([() => props.runId, () => props.todo?.todoId, () => props.todo?.status, waiting, permitted, approve, reject, active],
  () => { void refresh() }, { immediate: true })
onDeactivated(() => { active.value = false })
onActivated(() => { active.value = true })
onBeforeUnmount(reset)
</script>

<style scoped lang="scss">
.approval-card, .approval-result {
  max-width: 640px;
  overflow-wrap: anywhere;
  color: var(--el-text-color-regular);
  font-size: 13px;
  line-height: 1.6;
  margin: 8px 0;
}
.approval-card {
  padding: 13px 15px;
  border: 1px solid var(--el-color-warning-light-5);
  border-radius: 10px;
  background: var(--el-bg-color);
  container: approval / inline-size;
}
header, .actions, .approval-result { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; }
header { color: var(--el-text-color-primary); font-size: 14px; }
header .el-icon { color: var(--el-color-warning); font-size: 16px; }
.identifier { margin-left: auto; }
.identifier, .hint, .expert, dt, .approval-result { font-size: 12px; color: var(--el-text-color-secondary); }
.calls { padding: 0; margin: 10px 0 0; list-style: none; }
li { padding: 10px 12px; background: var(--el-fill-color-lighter); border-radius: 7px; }
li + li { margin-top: 6px; }
.target { color: var(--el-text-color-primary); }
dl { display: grid; grid-template-columns: minmax(64px, max-content) minmax(0, 1fr); gap: 2px 12px; margin: 6px 0 0; }
dt { max-width: 130px; }
dd { margin: 0; white-space: pre-wrap; font-family: var(--el-font-family); }
p { margin: 8px 0 0; }
.notice { color: var(--el-color-warning-dark-2); }
.actions { justify-content: flex-end; margin-top: 12px; }
.actions .el-button + .el-button { margin-left: 0; }
.confirmation {
  border-top: 1px solid var(--el-border-color-lighter);
  margin-top: 12px;
  padding-top: 10px;
  scroll-margin-bottom: 22px;
}
.confirmation .el-textarea { margin-top: 7px; }
@container approval (max-width: 330px) {
  dt { max-width: 88px; }
  li { padding: 8px 10px; }
}
@container approval (max-width: 230px) {
  dl { grid-template-columns: 1fr; }
  dt { max-width: none; }
}
</style>
