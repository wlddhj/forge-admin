<template>
  <el-drawer v-model="visible" title="任务详情" size="min(610px, 100vw)" append-to-body destroy-on-close>
    <div class="top">
      <span v-if="connection === 'live'" class="live">实时更新中</span>
      <span v-else-if="connection === 'retrying'" class="muted">连接中断，正在重连…</span>
      <span v-else-if="connection === 'offline'" class="warning">实时更新已中断，请手动刷新</span>
      <span v-else class="muted">{{ loading ? '获取最新状态…' : active ? '正在连接…' : '任务记录' }}</span>
      <el-button size="small" :loading="loading" :disabled="busy" @click="refresh">刷新</el-button>
    </div>
    <template v-if="detail">
      <section class="summary">
        <div class="head">
          <strong>{{ detail.row.title }}</strong>
          <dict-value :dict-type="DICT_TYPE.AI_TASK_STATE" :value="detail.row.state" />
        </div>
        <div class="muted">{{ sourceLabel(detail.row.source) }} #{{ detail.row.recordId }} · {{ actor(detail.row.source) }}</div>
        <TaskStage :row="detail.row" />
        <div v-if="detail.currentStep && detail.currentStep !== detail.row.stage" class="step"><span>当前步骤</span> {{ detail.currentStep }}</div>
        <dl>
          <div><dt>提交时间</dt><dd>{{ formatDateTime(detail.row.createdAt, true) }}</dd></div>
          <div><dt>耗时</dt><dd>{{ elapsed(detail.row, now) }}</dd></div>
          <div v-if="detail.row.finishedAt"><dt>结束时间</dt><dd>{{ formatDateTime(detail.row.finishedAt, true) }}</dd></div>
          <div><dt>最近心跳</dt><dd>{{ detail.heartbeatAt ? formatDateTime(detail.heartbeatAt, true) : '暂无上报' }}</dd></div>
        </dl>
        <TaskActions :row="detail.row" :detail="detail" @run="emit('run', $event)" @draft="emit('draft', $event)" />
      </section>
      <section v-if="detail.attempts.length > 1">
        <h4>同一窗口的执行记录</h4>
        <div class="attempts">
          <button v-for="attempt in detail.attempts" :key="attempt.recordId" type="button"
            :aria-pressed="String(attempt.recordId) === String(detail.row.recordId)"
            :disabled="busy" @click="selectAttempt(attempt.recordId)">
            尝试 #{{ attempt.attemptNo }} · {{ stateLabel(attempt.state) }}
          </button>
        </div>
      </section>
      <TaskTimeline :detail="detail" />
    </template>
    <el-skeleton v-else-if="loading" :rows="6" animated />
    <el-empty v-else :image-size="72" :description="connection === 'unavailable'
      ? '无法查看任务，请检查任务状态和访问权限' : '暂时无法获取任务进度，请刷新重试'" />
    <template v-if="detail && (canRetry || detail.actions.cancel)" #footer>
      <el-button v-if="detail.actions.cancel" type="danger" plain :loading="busy" @click="submit('cancel')">取消任务</el-button>
      <el-button v-if="canRetry" type="primary" :loading="busy" @click="submit('retry')">重试</el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { isBusinessTask } from '@/composables/useTaskResult'
import { ElMessage, ElMessageBox } from 'element-plus'
import { agentJobApi } from '@/api/ai/agent'
import { agentTaskApi } from '@/api/ai/agentTask'
import { botApi } from '@/api/ai/bot'
import type { ScheduleId } from '@/api/ai/schedule'
import type { TaskDetail, TaskKey, TaskRow } from '@/api/ai/taskCenter'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import { actor, elapsed } from '../presentation'
import { useTaskDetail } from '../useTaskDetail'
import TaskActions from './TaskActions.vue'
import TaskStage from './TaskStage.vue'
import TaskTimeline from './TaskTimeline.vue'

const businessAi = useBusinessAiStore()
defineOptions({ name: 'TaskDetailDrawer' })
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row: TaskRow }>()
const emit = defineEmits<{ change: []; revoked: []; run: [id: ScheduleId]; draft: [row: TaskRow] }>()
const { getDictLabel: sourceLabel } = useDict(DICT_TYPE.AI_TASK_SOURCE)
const { getDictLabel: stateLabel } = useDict(DICT_TYPE.AI_TASK_STATE)
const current = ref<TaskKey>()
const busy = ref(false)
const now = ref(Date.now())
const { detail, connection, loading, active, refresh } = useTaskDetail(current, () => emit('change'), () => emit('revoked'))

// 已打开的终态详情可能不再接收推送，关闭时立即隐藏重试，重新启用后复核服务端动作。
const businessTask = computed(() => detail.value?.row.source === 'TASK' && isBusinessTask(detail.value.row.taskType))
const canRetry = computed(() => detail.value?.actions.retry && (!businessTask.value || businessAi.enabled))
watch(() => businessAi.enabled, enabled => {
  if (enabled && visible.value && businessTask.value) refresh()
})

watch(() => visible.value && props.row, (row, _, cleanup) => {
  if (!row) return
  current.value = { source: row.source, recordId: row.recordId }
  cleanup(() => { current.value = undefined })
}, { immediate: true, flush: 'sync' })
watch(active, (running, _, cleanup) => {
  if (!running) return
  now.value = Date.now()
  const timer = setInterval(() => { now.value = Date.now() }, 1000)
  cleanup(() => clearInterval(timer))
})

function selectAttempt(id: ScheduleId) {
  if (!current.value || String(current.value.recordId) === String(id)) return
  current.value = { source: current.value.source, recordId: id }
}

// 每个来源调用原写接口。业务任务沿用原编号，调度重试返回同一窗口的新执行编号。
async function execute(action: 'retry' | 'cancel', snapshot: TaskDetail) {
  const { source, recordId, targetId } = snapshot.row
  if (source === 'TASK') {
    await agentTaskApi[action](String(recordId))
  } else if (source === 'JOB' && targetId) {
    if (action === 'retry') return agentJobApi.retry(targetId, recordId)
    await agentJobApi.cancel(targetId, recordId)
  } else if (source === 'BOT' && targetId) {
    if (action === 'retry' && snapshot.actions.revision != null) {
      return botApi.retry({ id: targetId, revision: snapshot.actions.revision }, recordId)
    }
    if (action === 'cancel') await botApi.cancel(targetId, recordId)
  }
}

// 按服务身份能力提示调用额度，按当前详情说明取消与重试的影响。
function confirmMessage(row: TaskRow, cancel: boolean) {
  if (row.source === 'BOT' && row.capabilities?.serviceIdentity) {
    return cancel ? '确认取消巡检？已计入的 MCP 调用和模型用量仍会保留。'
      : '在原窗口重新巡检？将按原授权重新查询授权数据，消耗 MCP 额度并可能产生模型费用。'
  }
  if (cancel) return '确认取消这次任务？已经发出的模型调用仍可能产生用量。'
  return row.source === 'TASK' ? '从已保存的进度继续执行？没有检查点时将从头执行。'
    : '使用当前配置，在原时间窗口新增一次尝试？'
}

// 用户确认期间可能已切换身份或接收终态。丢弃过期确认，写入冲突时同样重新拉取原记录。
async function submit(action: 'retry' | 'cancel') {
  const target = current.value
  const snapshot = detail.value
  if (busy.value || !target || !snapshot?.actions[action]) return
  busy.value = true
  const cancel = action === 'cancel'
  const message = confirmMessage(snapshot.row, cancel)
  try {
    await ElMessageBox.confirm(message, cancel ? '取消任务' : '重试任务', {
      confirmButtonText: cancel ? '确认取消' : '确认重试', cancelButtonText: '返回', type: 'warning'
    })
    if (target !== current.value || !detail.value?.actions[action] || (!cancel && !canRetry.value)) return
    let next: ScheduleId | undefined
    try {
      next = await execute(action, snapshot)
      if (target !== current.value) return
      ElMessage.success(cancel ? '已取消任务' : '已提交重试')
    } finally {
      if (target === current.value) {
        if (next != null && String(next) !== String(target.recordId)) selectAttempt(next)
        else refresh()
        emit('change')
      }
    }
  } catch {
    // 用户关闭确认框无需提示，接口错误由统一请求层展示。
  } finally {
    busy.value = false
  }
}
</script>

<style scoped>
.top, .head, .attempts { display: flex; align-items: center; gap: 8px; }
.top, .head { justify-content: space-between; }
.head { align-items: flex-start; overflow-wrap: anywhere; line-height: 1.5; }
.top, .muted, dl { font-size: 12px; }
.muted, dt { color: var(--el-text-color-secondary); }
.step span { margin-right: 6px; color: var(--el-text-color-secondary); }
.step { font-size: 13px; color: var(--el-text-color-regular); }
.live { color: var(--el-color-success); }
.warning { color: var(--el-color-warning); }
section { padding: 16px 0; }
section + section { border-top: 1px solid var(--el-border-color-lighter); }
.summary { display: grid; gap: 10px; }
h4, dl, dd { margin: 0; }
dl { display: grid; grid-template-columns: repeat(auto-fit, minmax(208px, 1fr)); gap: 8px; }
dl > div { display: flex; gap: 10px; }
dt { min-width: 4em; }
.attempts { margin-top: 10px; flex-wrap: wrap; }
.attempts button { border: 1px solid var(--el-border-color); border-radius: 4px; padding: 6px 9px; color: inherit; background: none; cursor: pointer; font-size: 13px; }
.attempts button[aria-pressed=true] { border-color: var(--el-color-primary); color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
</style>
