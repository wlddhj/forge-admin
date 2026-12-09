<template>
  <div v-loading="loading" class="draft-task-list">
    <el-alert v-if="loadError" title="分章任务加载失败，可刷新重试" type="warning" :closable="false" show-icon />
    <el-empty v-if="!loading && !loadError && tasks.length === 0" description="暂无分章起草任务" :image-size="60" />
    <ul v-if="tasks.length" class="draft-task-items">
      <li v-for="task in tasks" :key="task.id" class="draft-task-item">
        <div class="draft-task-header">
          <strong>{{ task.name }}</strong>
          <time>{{ formatDateTime(task.createTime) }}</time>
        </div>
        <div class="draft-task-status" role="status">
          <span>{{ task.message }}</span>
          <span>
            {{ task.completedChapters }} / {{ task.chapterCount }} 章
            <template v-if="task.runId"> · 运行 #{{ task.runId }}</template>
          </span>
        </div>
        <el-progress :percentage="Math.round(task.completedChapters * 100 / task.chapterCount)"
          :status="task.status === 'FAILED' ? 'exception' : task.status === 'SUCCEEDED' ? 'success' : undefined" />
        <el-button v-if="task.status === 'SUCCEEDED'" link type="primary" :loading="previewing === task.id"
          :disabled="previewing !== null" @click="openPreview(task)">
          预览初稿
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

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { templateApi, type TemplateDraftTask, type TemplateDraftTaskScope } from '@/api/contract/template'
import type { TemplateDraftPreview } from '@/types/contract'
import { formatDateTime } from '@/utils/dateFormat'

defineOptions({ name: 'TemplateDraftTaskList' })

const props = defineProps<{
  /** 按现有模板查询；省略模板 ID 时展示新模板任务。 */
  scope: TemplateDraftTaskScope
}>()
/** 用户选中完成的任务后才把预览交给编辑器。 */
const emit = defineEmits<{ preview: [draft: TemplateDraftPreview, categoryId: string] }>()

const tasks = ref<TemplateDraftTask[]>([])
const loading = ref(false)
const loadError = ref(false)
const previewing = ref<string | null>(null)
const retrying = ref<string | null>(null)
let timer: ReturnType<typeof setTimeout> | undefined
let listRequest: AbortController | undefined
let previewRequest: AbortController | undefined
let retryRequest: Promise<TemplateDraftTask> | undefined

/** 仅在任务页打开且有任务进行时轮询，查询失败后自动重试。 */
const refresh = async () => {
  if (listRequest) return
  clearTimeout(timer)
  const controller = new AbortController()
  listRequest = controller
  loading.value = tasks.value.length === 0
  try {
    const result = await templateApi.listLongDraftTasks(props.scope, controller.signal)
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

const retryTask = async (task: TemplateDraftTask) => {
  if (retryRequest) return
  const request = templateApi.retryLongDraftTask({ id: task.id, templateId: task.templateId })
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

const openPreview = async (task: TemplateDraftTask) => {
  if (previewing.value) return
  const controller = new AbortController()
  previewRequest = controller
  previewing.value = task.id
  try {
    const draft = await templateApi.getLongDraftPreview(task.id, controller.signal)
    if (!controller.signal.aborted) emit('preview', draft, task.categoryId)
  } catch {
    // 请求封装会展示错误，任务列表保留，用户可以再次预览。
  } finally {
    if (previewRequest === controller) {
      previewRequest = undefined
      previewing.value = null
    }
  }
}

watch(() => [props.scope.templateId, props.scope.categoryId], () => {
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
.draft-task-list {
  min-height: 120px;
}
.draft-task-items {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 50vh;
  overflow: auto;
}
.draft-task-item {
  padding: 12px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.draft-task-header,
.draft-task-status {
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-bottom: 6px;
}
.draft-task-header time,
.draft-task-status {
  color: var(--el-text-color-secondary);
}
</style>
