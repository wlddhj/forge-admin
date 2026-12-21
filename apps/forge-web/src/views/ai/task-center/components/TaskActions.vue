<template>
  <div class="actions">
    <el-button v-if="todoId" link type="primary" @click.stop="locateTodo">前往办理</el-button>
    <el-button v-else-if="resultPath" link type="primary" @click.stop="openResult">查看结果</el-button>
    <el-button v-if="canReadDraft" link type="primary" @click.stop="emit('draft', row)">
      {{ project ? '查看结果' : '查看草稿' }}
    </el-button>
    <el-button v-for="id in runs" :key="id" link type="primary" @click.stop="emit('run', id)">
      运行 #{{ id }}
    </el-button>
    <span v-if="!runs.length && !canReadDraft && !resultPath && !todoId" class="muted">
      {{ row.state === 'QUEUED' || row.state === 'RUNNING' ? '尚未结束' : '仅摘要' }}
    </span>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { hasPermission } from '@/directives/permission'
import { taskResultPath } from '@/composables/useTaskResult'
import { isProjectInspection } from '../presentation'
import { canQueryProject } from '../../bot/projectAccess'
import type { TaskDetail, TaskRow } from '@/api/ai/taskCenter'
import type { ScheduleId } from '@/api/ai/schedule'

defineOptions({ name: 'TaskActions' })
const props = defineProps<{ row: TaskRow; detail?: TaskDetail }>()
const emit = defineEmits<{ draft: [row: TaskRow]; run: [id: ScheduleId] }>()
const router = useRouter()
// 列表中的待办仅含可办原单。打开详情后以当前动作替换，包括已由他人处理的情况。
const todoId = computed(() => props.detail ? props.detail.actions.todoId
  : props.row.source === 'TODO' ? props.row.recordId : undefined)
const runs = computed(() => hasPermission('ai:agent:query')
  ? props.detail?.runIds ?? (props.row.runId ? [props.row.runId] : []) : [])
const project = computed(() => isProjectInspection(props.row))
const canReadDraft = computed(() => props.row.source === 'BOT' && props.row.state === 'SUCCEEDED'
  && (!project.value || canQueryProject()) && (!props.detail || props.detail.actions.draft)
  && !!props.row.targetId && hasPermission('ai:agent:run') && hasPermission('ai:bot:run') && hasPermission('ai:bot:query'))

// 缺少业务页面的用户保留获授权的进度摘要，不跳到无权限页面。
const resultPath = computed(() => {
  if (props.row.source !== 'TASK' || props.row.state !== 'SUCCEEDED') return undefined
  if (props.row.taskType === 'ai-evaluation' && !hasPermission('ai:evaluation:report')) return undefined
  const path = taskResultPath(props.row.taskType)
  return path && router.getRoutes().some(route => route.path === path) ? path : undefined
})
function openResult() {
  if (resultPath.value) void router.push({ path: resultPath.value, query: { aiTask: String(props.row.recordId) } })
}
function locateTodo() {
  void router.push({ path: '/my/agent-todos', query: { todoId: String(todoId.value) } })
}
</script>

<style scoped>
.actions { display: flex; flex-wrap: wrap; gap: 4px 10px; align-items: center; }
.actions .el-button { margin: 0; font-size: 13px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
