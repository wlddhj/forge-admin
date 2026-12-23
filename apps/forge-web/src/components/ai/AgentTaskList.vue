<template>
  <div v-loading="loading" class="agent-task-list">
    <div class="agent-task-toolbar">
      <h3>{{ heading ?? '任务记录' }}</h3>
      <div class="agent-task-toolbar-actions">
        <el-button :icon="Refresh" :loading="refreshing" @click="refresh">刷新</el-button>
        <slot name="toolbar-actions" />
      </div>
    </div>
    <el-alert v-if="loadError" title="任务加载失败，可刷新重试" type="warning" :closable="false" show-icon />
    <el-empty v-if="!loading && !loadError && tasks.length === 0" :description="emptyDescription ?? '暂无任务'" :image-size="60" />
    <ul v-if="tasks.length" class="agent-task-items">
      <li v-for="task in tasks" :key="task.id" class="agent-task-item">
        <div class="agent-task-details" role="status">
          <el-tooltip trigger="click" placement="top-start" popper-class="agent-task-tooltip">
            <template #content>
              <div v-if="!hideTaskTitle">{{ task.title }}</div>
              <div>{{ formatDateTime(task.createTime) }}</div>
              <div>{{ taskDescription(task) }}</div>
            </template>
            <el-tag class="agent-task-status" effect="light" :type="statusDisplay[task.status].tone" round size="small"
              disable-transitions tabindex="0" role="button" :aria-label="`${statusDisplay[task.status].label}，查看任务详情`">
              {{ statusDisplay[task.status].label }}
            </el-tag>
          </el-tooltip>
          <strong v-if="!hideTaskTitle" class="agent-task-title">{{ task.title }}</strong>
          <time class="agent-task-time" :class="{ 'agent-task-time-compact': !hideTaskTitle }">
            {{ formatDateTime(task.createTime) }}
          </time>
          <span class="agent-task-progress">{{ task.completed }}/{{ task.total }} {{ unit }}</span>
          <el-progress v-if="task.status === 'QUEUED' || task.status === 'RUNNING'" class="agent-task-bar"
            :show-text="false" :percentage="Math.round(task.completed * 100 / task.total)" :stroke-width="4" />
          <span v-if="task.status !== 'SUCCEEDED'" class="agent-task-message">{{ taskDescription(task) }}</span>
        </div>
        <el-button v-if="task.status === 'SUCCEEDED'" class="agent-task-action" type="primary" plain size="small"
          :icon="Document" :loading="previewing === task.id" :disabled="previewing !== null" @click="openPreview(task)">
          {{ resultLabel ?? '查看结果' }}
        </el-button>
        <el-button v-else-if="task.status === 'FAILED' && (!isBusinessTask(query.type) || businessAi.enabled)" class="agent-task-action" size="small" :icon="Refresh"
          :loading="retrying === task.id" :disabled="retrying !== null" @click="retryTask(task)">
          重试
        </el-button>
      </li>
    </ul>
  </div>
</template>

<script setup lang="ts" generic="R">
import { isBusinessTask } from '@/composables/useTaskResult'
import { onBeforeUnmount, ref, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { Document, Refresh } from '@element-plus/icons-vue'
import { agentTaskApi, type AgentTask, type AgentTaskQuery } from '@/api/ai/agentTask'
import { formatDateTime } from '@/utils/dateFormat'

const businessAi = useBusinessAiStore()
defineOptions({ name: 'AgentTaskList' })

const props = defineProps<{
  /** 当前业务授权范围，切换范围会丢弃旧查询响应。 */
  query: AgentTaskQuery
  /** 进度计量单位，例如章、步或个实例。 */
  unit: string
  heading?: string
  resultLabel?: string
  emptyDescription?: string
  /** 同一合同的评审记录可省略重复的任务名称。 */
  hideTaskTitle?: boolean
  /** 按业务类型加载结果，组件只在用户主动查看时调用。 */
  loadResult: (id: string, signal: AbortSignal) => Promise<R>
}>()
/** 用户查看已完成的任务后，把业务结果交回父组件展示。 */
const emit = defineEmits<{ result: [result: R, task: AgentTask] }>()
/** 在刷新右侧补充业务操作，由调用方处理权限和提交状态。 */
defineSlots<{
  'toolbar-actions'?: (props: Record<string, never>) => unknown
}>()

const tasks = ref<AgentTask[]>([])
const loading = ref(false)
const refreshing = ref(false)
const loadError = ref(false)
const previewing = ref<string | null>(null)
const retrying = ref<string | null>(null)
let timer: ReturnType<typeof setTimeout> | undefined
let listRequest: AbortController | undefined
let previewRequest: AbortController | undefined
let retryRequest: Promise<AgentTask> | undefined

const statusDisplay = {
  QUEUED: { label: '排队中', tone: 'info' },
  RUNNING: { label: '运行中', tone: 'primary' },
  SUCCEEDED: { label: '已完成', tone: 'success' },
  CANCELLED: { label: '已取消', tone: 'info' },
  FAILED: { label: '失败', tone: 'danger' }
} as const

/** 窄屏可通过状态标签查看完整说明、时间和运行编号。 */
const taskDescription = (task: AgentTask) =>
  task.runId ? `${task.message} · 运行 #${task.runId}` : task.message

/** 仅在任务页打开且有任务进行时轮询，查询失败后自动重试。 */
const refresh = async () => {
  if (listRequest) return
  clearTimeout(timer)
  const controller = new AbortController()
  listRequest = controller
  refreshing.value = true
  loading.value = tasks.value.length === 0
  try {
    const result = await agentTaskApi.list(props.query, controller.signal)
    if (controller.signal.aborted) return
    tasks.value = result
    loadError.value = false
  } catch {
    if (!controller.signal.aborted) loadError.value = true
  } finally {
    if (listRequest === controller) {
      listRequest = undefined
      refreshing.value = false
      loading.value = false
      if (loadError.value || tasks.value.some(task => task.status === 'QUEUED' || task.status === 'RUNNING')) {
        timer = setTimeout(refresh, 3000)
      }
    }
  }
}

const stopQueries = () => {
  clearTimeout(timer)
  listRequest?.abort()
  previewRequest?.abort()
  listRequest = undefined
  previewRequest = undefined
  // 关闭弹窗只丢弃重试响应，提交本身继续由服务端处理。
  retryRequest = undefined
}

const retryTask = async (task: AgentTask) => {
  if (retryRequest || (isBusinessTask(props.query.type) && !businessAi.enabled)) return
  const request = agentTaskApi.retry(task.id)
  retryRequest = request
  retrying.value = task.id
  try {
    const updated = await request
    if (retryRequest === request) tasks.value = tasks.value.map(item => item.id === updated.id ? updated : item)
  } catch {
    // 请求封装会展示错误。冲突时也刷新列表，让用户看到同范围内当前的任务。
  } finally {
    if (retryRequest === request) {
      retryRequest = undefined
      retrying.value = null
      // 丢弃提交前发出的查询，避免旧失败状态覆盖重试响应并停止轮询。
      listRequest?.abort()
      listRequest = undefined
      void refresh()
    }
  }
}

const openPreview = async (task: AgentTask) => {
  if (previewing.value) return
  const controller = new AbortController()
  previewRequest = controller
  previewing.value = task.id
  try {
    const result = await props.loadResult(task.id, controller.signal)
    if (!controller.signal.aborted) emit('result', result, task)
  } catch {
    // 请求封装会展示错误，任务列表保留，用户可以再次预览。
  } finally {
    if (previewRequest === controller) {
      previewRequest = undefined
      previewing.value = null
    }
  }
}

watch(() => [props.query.type, props.query.scope, props.query.subject], () => {
  stopQueries()
  tasks.value = []
  previewing.value = null
  retrying.value = null
  loadError.value = false
  void refresh()
}, { immediate: true })
onBeforeUnmount(stopQueries)
</script>

<style scoped>
.agent-task-list {
  min-height: 120px;
}
.agent-task-toolbar,
.agent-task-toolbar-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.agent-task-toolbar {
  justify-content: space-between;
  padding: 4px 0 12px;
}
.agent-task-toolbar h3 {
  margin: 0;
  font-size: 15px;
  color: var(--el-text-color-primary);
}
.agent-task-toolbar-actions > :deep(.el-button) {
  margin: 0;
}
.agent-task-items {
  list-style: none;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 6px;
  margin: 0;
  padding: 0;
  max-height: 50vh;
  overflow: auto;
}
.agent-task-item {
  display: flex;
  align-items: center;
  min-height: 38px;
  gap: 8px;
  padding: 5px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-extra-light);
}
.agent-task-details {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 8px;
  min-width: 0;
  white-space: nowrap;
}
.agent-task-status,
.agent-task-time,
.agent-task-progress,
.agent-task-action {
  flex: none;
}
.agent-task-status {
  min-width: 52px;
  cursor: pointer;
}
.agent-task-time,
.agent-task-progress {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.agent-task-title,
.agent-task-message {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
}
.agent-task-title {
  flex: 0 1 180px;
  color: var(--el-text-color-primary);
}
.agent-task-message {
  flex: 1 1 0;
  font-size: 12px;
  color: var(--el-text-color-regular);
}
.agent-task-bar {
  flex: 0 0 44px;
}
:global(.agent-task-tooltip) {
  max-width: min(420px, 85vw);
  overflow-wrap: anywhere;
}
@media (max-width: 600px) {
  .agent-task-bar {
    display: none;
  }
}
@media (max-width: 520px) {
  .agent-task-time-compact {
    display: none;
  }
  .agent-task-title {
    flex: 1 1 160px;
  }
  .agent-task-title ~ .agent-task-message {
    display: none;
  }
}
@media (max-width: 460px) {
  .agent-task-item {
    gap: 4px;
    padding: 4px 5px;
  }
  .agent-task-details {
    gap: 4px;
  }
  .agent-task-item .agent-task-action {
    padding-inline: 4px;
  }
  .agent-task-action :deep(.el-icon:not(.is-loading)) {
    display: none;
  }
  .agent-task-action :deep(.el-icon:not(.is-loading) + span) {
    margin-left: 0;
  }
}
</style>
