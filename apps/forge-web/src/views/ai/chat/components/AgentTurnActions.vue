<template>
  <div v-if="issue || recovery" class="issue" role="status">
    <span>{{ issue ? hints[issue] : '部分成员未能交付，可核对失败分派。' }}</span>
    <el-button v-if="canRetry" link type="primary" size="small" :disabled="busy" @click="open(true)">
      {{ recovery ? '核对并恢复' : '核对并重试' }}
    </el-button>
  </div>
  <div class="turn-actions">
    <template v-if="canRead">
      <el-button v-if="ended" link type="primary" size="small" :icon="Reading" @click="open(false)">本轮来源</el-button>
      <el-button link type="primary" size="small" :title="'查看运行 #' + runId + ' 详情'" @click="detail(runId)">
        运行 #{{ runId }}
      </el-button>
      <el-button v-if="item.retryOfRunId" link size="small" @click="detail(item.retryOfRunId)">重试自 #{{ item.retryOfRunId }}</el-button>
      <el-button v-if="item.retryRunId" link size="small" @click="detail(item.retryRunId)">已重试 #{{ item.retryRunId }}</el-button>
      <el-button v-if="item.status === 'LOST'" link type="primary" size="small" @click="emit('refresh')">同步原运行</el-button>
    </template>
    <div class="answer-actions"><slot /></div>
  </div>
  <AgentSourcesDrawer v-if="show && canRead" v-model="show" :run-id="runId" :question="question"
    :archived="archived" :retry="retry" :busy="busy" @detail="detail" @retry="emit('retry', $event)" />
  <RunDetailDrawer v-if="detailId && canRead" ref="drawer" />
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, onDeactivated, ref, watch } from 'vue'
import { Reading } from '@element-plus/icons-vue'
import type { ChatIssue, ConfirmedRetry } from '@/api/ai/agent'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import type { AgentSessionItem } from '../useAgentProgress'
import AgentSourcesDrawer from './AgentSourcesDrawer.vue'

const RunDetailDrawer = defineAsyncComponent(() => import('../../agent/run/components/RunDetailDrawer.vue'))
/** 只挂载到带编号的回复。插槽用于原有记忆、经验等独立授权的操作。 */
const props = defineProps<{
  item: AgentSessionItem
  runId: number | string
  question: string
  archived: boolean
  busy: boolean
}>()
/** refresh 仅补读原运行。retry 是用户在抽屉内确认的新问题。 */
const emit = defineEmits<{ refresh: []; retry: [ConfirmedRetry] }>()
const user = useUserStore()
const canRead = computed(() => hasPermission('ai:agent:query'))
const ended = computed(() => ['DONE', 'FAILED'].includes(props.item.status))
const show = ref(false)
const retry = ref(false)
const detailId = ref<number | string>()
const drawer = ref<{ open: (id: string | number) => Promise<void> }>()
const hints: Record<ChatIssue, string> = {
  REJECTED: '审批已驳回，待批操作未执行。需要调整时请重新提问。',
  ACCESS_DENIED: '权限不足或工具已停用，请先核对授权。',
  TIMEOUT: '执行超时，可能已发出请求。请先核对运行记录。',
  TOOL_FAILED: '部分工具查询失败，回答可能不完整。请核对查询范围和运行记录。',
  MODEL_ERROR: '模型未能完成回答，请核对已执行的工具后再试。',
  UNCERTAIN: '无法确认工具是否已执行。请先核对记录，避免重复调用。',
  RUN_FAILED: '本轮执行失败，请先核对运行详情。',
  CANCELLED: '运行已取消。',
  DUPLICATE: '本轮已有重试记录，请刷新会话查看。',
  REFUSED: '请求未受理，请核对目标和输入。'
}
// SSE 结束时沿用各工具的独立结果。历史只用服务端分类，不解析回答、错误字符串或猜测外发状态。
const issue = computed<ChatIssue | undefined>(() => {
  if (!ended.value) return undefined
  if (props.item.issue === 'UNCERTAIN') return 'UNCERTAIN'
  if (props.item.approval?.status === 'REJECTED') return 'REJECTED'
  const failures = props.item.steps.filter(step => step.tool && step.state === 'FAILED')
  if (failures.some(step => step.denied)) return 'ACCESS_DENIED'
  if (props.item.issue) return props.item.issue
  if (failures.some(step => step.timeout)) return 'TIMEOUT'
  if (failures.length) return 'TOOL_FAILED'
  return props.item.status === 'FAILED' ? 'RUN_FAILED' : undefined
})
// 团队可以在有缺口时正常结束，恢复资格由服务端的总结标记提示，打开抽屉还要重查权限。
const retryable = computed(() => !!issue.value && ['TIMEOUT', 'TOOL_FAILED', 'MODEL_ERROR', 'RUN_FAILED'].includes(issue.value))
const recovery = computed(() => ended.value && !props.item.retryRunId && !props.item.retryOfRunId
  && (!issue.value || retryable.value)
  && props.item.steps.some(step => step.recoverable))
const canRetry = computed(() => canRead.value && hasPermission('ai:agent:run') && !props.item.retryRunId
  && (recovery.value || retryable.value))
function open(edit: boolean) {
  if (!canRead.value || (edit && !canRetry.value)) return
  retry.value = edit
  show.value = true
}

// 详情组件按需加载，永远只传主键。原有运行及步骤接口分别鉴权，避免把来源摘要当成详情。
function detail(id: string | number) {
  if (!canRead.value) return
  detailId.value = id
  if (drawer.value) void drawer.value.open(id)
}
watch(drawer, panel => {
  if (panel && detailId.value && canRead.value) void panel.open(detailId.value)
})
function close() {
  show.value = false
  detailId.value = undefined
}
watch([() => props.runId, () => user.userInfo?.permissions?.join(',')], close, { flush: 'sync' })
onDeactivated(close)
</script>

<style scoped lang="scss">
.turn-actions, .answer-actions, .issue {
  display: flex;
  align-items: center;
  gap: 4px 12px;
  flex-wrap: wrap;
  margin-top: 10px;
  :deep(.el-button) { margin: 0; }
}
.answer-actions { margin: 0; }
.answer-actions:empty { display: none; }
.issue {
  padding: 7px 10px;
  background: var(--el-fill-color-light);
  border-radius: 6px;
  color: var(--el-text-color-regular);
  line-height: 1.6;
  font-size: 13px;
}
</style>
