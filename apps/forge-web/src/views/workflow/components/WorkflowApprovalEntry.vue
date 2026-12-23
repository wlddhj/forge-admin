<template>
  <el-dialog v-model="choosing" title="选择要办理的审批任务" width="min(480px, 92vw)" append-to-body destroy-on-close>
    <el-button
      v-for="task in tasks" :key="task.taskId" class="approval-task"
      @click="selectTask(task.taskId)"
    >
      <strong>{{ task.taskName }}</strong>
      <span>{{ formatDateTime(task.createTime) }} · 任务 {{ task.taskId }}</span>
    </el-button>
  </el-dialog>
  <TaskDetailDrawer
    v-if="taskId" :key="taskId" :initial-task-id="taskId"
    :expected-instance-id="instanceId" :approval-business-key="businessKey"
    @stale="handleStale" @success="handleSuccess"
    @update:visible="handleTaskVisibility"
  />
  <InstanceDetailDrawer
    v-if="viewing" v-model="viewing" :instance-id="instanceId" title="审批详情" read-only
  />
</template>

<script setup lang="ts">
import { defineAsyncComponent, onBeforeUnmount, onDeactivated, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { processInstanceApi } from '@/api/workflow/process-instance'
import type { ApprovalBinding, ApprovalEntry } from '@/types/workflow'
import { formatDateTime } from '@/utils/dateFormat'

// 每个业务页面只挂载一个入口，按实际分流结果加载相应抽屉。
const TaskDetailDrawer = defineAsyncComponent(() => import('../task/components/TaskDetailDrawer.vue'))
const InstanceDetailDrawer = defineAsyncComponent(() => import('../instance/components/InstanceDetailDrawer.vue'))
const props = defineProps<{ bizType: string }>()
const emit = defineEmits<{ success: []; refresh: [] }>()

const instanceId = ref('')
const businessKey = ref('')
const taskId = ref('')
const tasks = ref<ApprovalEntry['tasks']>([])
const choosing = ref(false)
const viewing = ref(false)
let pending: AbortController | undefined
let retried = false
let refreshTimer: ReturnType<typeof setTimeout> | undefined

function close() {
  pending?.abort()
  choosing.value = false
  viewing.value = false
  taskId.value = ''
  tasks.value = []
}

function dispose() {
  close()
  clearTimeout(refreshTimer)
}

onDeactivated(dispose)
onBeforeUnmount(dispose)

function selectTask(id: string) {
  choosing.value = false
  taskId.value = id
}

function handleTaskVisibility(visible: boolean) {
  if (!visible) taskId.value = ''
}

/** 每次点击按精确绑定重新查询。快速连点时即使早先请求已返回，也只接受最后一次结果。 */
async function open(row: ApprovalBinding) {
  close()
  if (!row.id || !row.processInstanceId) return
  instanceId.value = row.processInstanceId
  businessKey.value = `${props.bizType}:${row.id}`
  retried = false
  await resolveEntry()
}

async function resolveEntry() {
  const request = new AbortController()
  pending = request
  try {
    const entry = await processInstanceApi.getApprovalEntry(instanceId.value, businessKey.value, request.signal)
    if (request.signal.aborted) return
    if (entry.instanceId !== instanceId.value) throw new Error('审批实例已变化')
    if (entry.tasks.length === 1) {
      selectTask(entry.tasks[0].taskId)
    } else if (entry.tasks.length > 1) {
      tasks.value = entry.tasks
      choosing.value = true
    } else {
      if (entry.missingTaskPermission) ElMessage.warning('当前有您的审批任务，但缺少查询或办理权限，仅展示审批详情')
      viewing.value = true
    }
  } catch {
    if (request.signal.aborted) return
    ElMessage.error('无法打开审批，请核对查看权限或刷新后重试')
    emit('refresh')
  }
}

// 任务在解析与办理之间被处理、转办或撤销。销毁旧表单，每次点击至多自动重查一次。
function handleStale() {
  close()
  emit('refresh')
  if (retried) {
    ElMessage.warning('审批任务再次变化，请刷新后重试')
    return
  }
  retried = true
  ElMessage.info('审批任务已变化，正在重新查询')
  void resolveEntry()
}

async function handleSuccess() {
  emit('success')
  const signal = pending?.signal
  try {
    // 节点完成时先立即刷新。若流程已结束，给终态事件一次回写时间，再刷新当前页。
    const entry = await processInstanceApi.getApprovalEntry(instanceId.value, businessKey.value, signal)
    if (!signal?.aborted && entry.ended) {
      clearTimeout(refreshTimer)
      refreshTimer = setTimeout(() => emit('refresh'), 1000)
    }
  } catch {
    // 操作已成功，补查失败不改变办理结果。
  }
}

defineExpose({ open })
</script>

<style scoped>
.approval-task {
  display: block;
  width: 100%;
  height: auto;
  margin: 0 0 10px;
  padding: 12px;
  white-space: normal;
  text-align: left;
}
.approval-task strong {
  margin-right: 12px;
}
</style>
