<template>
  <div class="actions">
    <el-button v-if="row.source === 'TODO'" link type="primary" @click.stop="locateTodo">前往办理</el-button>
    <el-button v-else-if="resultPath" link type="primary" @click.stop="openResult">查看结果</el-button>
    <el-button v-if="canReadDraft" link type="primary" @click.stop="emit('draft', row)">查看草稿</el-button>
    <el-button v-if="row.runId && hasPermission('ai:agent:query')" link type="primary" @click.stop="emit('run', row.runId)">
      运行 #{{ row.runId }}
    </el-button>
    <span v-else-if="!canReadDraft && !resultPath && row.source !== 'TODO'" class="muted">
      {{ row.state === 'QUEUED' || row.state === 'RUNNING' ? '尚未结束' : '仅摘要' }}
    </span>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { hasPermission } from '@/directives/permission'
import { taskResultPath } from '@/composables/useTaskResult'
import type { TaskRow } from '@/api/ai/taskCenter'
import type { ScheduleId } from '@/api/ai/schedule'

defineOptions({ name: 'TaskActions' })
const props = defineProps<{ row: TaskRow }>()
const emit = defineEmits<{ draft: [row: TaskRow]; run: [id: ScheduleId] }>()
const router = useRouter()
const canReadDraft = computed(() => props.row.source === 'BOT' && props.row.state === 'SUCCEEDED'
  && !!props.row.targetId && hasPermission('ai:bot:run') && hasPermission('ai:bot:query'))

// 缺少业务页面的用户保留获授权的进度摘要，不跳到无权限页面。
const resultPath = computed(() => {
  if (props.row.source !== 'TASK' || props.row.state !== 'SUCCEEDED') return undefined
  const path = taskResultPath(props.row.taskType)
  return path && router.getRoutes().some(route => route.path === path) ? path : undefined
})
function openResult() {
  if (resultPath.value) void router.push({ path: resultPath.value, query: { aiTask: String(props.row.recordId) } })
}
function locateTodo() {
  void router.push({ path: '/my/agent-todos', query: { todoId: String(props.row.recordId) } })
}
</script>

<style scoped>
.actions { display: flex; flex-wrap: wrap; gap: 4px 10px; align-items: center; }
.actions .el-button { margin: 0; font-size: 13px; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
