<template>
  <div v-loading="loading" class="agent-task-list">
    <el-alert v-if="loadError" title="任务加载失败，可刷新重试" type="warning" :closable="false" show-icon />
    <el-empty v-if="!loading && !loadError && tasks.length === 0" description="暂无任务" :image-size="60" />
    <ul v-if="tasks.length" class="agent-task-items">
      <li v-for="task in tasks" :key="task.id" class="agent-task-item">
        <div class="agent-task-header">
          <strong>{{ task.title }}</strong>
          <time>{{ formatDateTime(task.createTime) }}</time>
        </div>
        <div class="agent-task-status" role="status">
          <span>{{ task.message }}</span>
          <span>
            {{ task.completed }} / {{ task.total }} {{ unit }}
            <template v-if="task.runId"> · 运行 #{{ task.runId }}</template>
          </span>
        </div>
        <el-progress :percentage="Math.round(task.completed * 100 / task.total)"
          :status="task.status === 'FAILED' ? 'exception' : task.status === 'SUCCEEDED' ? 'success' : undefined" />
        <el-button v-if="task.status === 'SUCCEEDED'" link type="primary" :loading="previewing === task.id"
          :disabled="previewing !== null" @click="openPreview(task)">
          {{ resultLabel ?? '查看结果' }}
        </el-button>
        <el-button v-else-if="task.status === 'FAILED'" link type="primary" :loading="retrying === task.id"
          :disabled="retrying !== null" @click="retryTask(task)">
          重试
        </el-button>
      </li>
    </ul>
    <el-button v-if="loadError || tasks.length > 0" link :disabled="loading" @click="refresh">刷新任务</el-button>
  </div>
</template>

<script setup lang="ts" generic="R">
import { onBeforeUnmount, ref, watch } from 'vue'
import { agentTaskApi, type AgentTask, type AgentTaskQuery } from '@/api/ai/agentTask'
import { formatDateTime } from '@/utils/dateFormat'

defineOptions({ name: 'AgentTaskList' })

const props = defineProps<{
  /** 当前业务授权范围，切换范围会丢弃旧查询响应。 */
  query: AgentTaskQuery
  unit: string
  resultLabel?: string
  /** 按业务类型加载结果，组件只在用户主动查看时调用。 */
  loadResult: (id: string, signal: AbortSignal) => Promise<R>
}>()
/** 用户查看已完成的任务后，把业务结果交回父组件展示。 */
const emit = defineEmits<{ result: [result: R, task: AgentTask] }>()

const tasks = ref<AgentTask[]>([])
const loading = ref(false)
const loadError = ref(false)
const previewing = ref<string | null>(null)
const retrying = ref<string | null>(null)
let timer: ReturnType<typeof setTimeout> | undefined
let listRequest: AbortController | undefined
let previewRequest: AbortController | undefined
let retryRequest: Promise<AgentTask> | undefined

/** 仅在任务页打开且有任务进行时轮询，查询失败后自动重试。 */
const refresh = async () => {
  if (listRequest) return
  clearTimeout(timer)
  const controller = new AbortController()
  listRequest = controller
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
  if (retryRequest) return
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
.agent-task-items {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 50vh;
  overflow: auto;
}
.agent-task-item {
  padding: 12px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.agent-task-header,
.agent-task-status {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-bottom: 6px;
}
.agent-task-header time,
.agent-task-status {
  color: var(--el-text-color-secondary);
}
</style>
