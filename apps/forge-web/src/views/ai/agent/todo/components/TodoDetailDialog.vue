<template>
  <el-dialog v-model="visible" :title="`待办详情 #${todo?.id}`" width="640px">
    <el-descriptions :column="2" border size="small">
      <el-descriptions-item label="运行ID">#{{ todo?.runId }}</el-descriptions-item>
      <el-descriptions-item label="状态">
        <dict-value :dict-type="DICT_TYPE.AI_AGENT_TODO_STATUS" :value="todo?.status" />
      </el-descriptions-item>
      <el-descriptions-item label="创建时间">{{ todo?.createTime ? formatDateTime(todo.createTime) : '-' }}</el-descriptions-item>
      <el-descriptions-item label="处理时间">{{ todo?.handleTime ? formatDateTime(todo.handleTime) : '-' }}</el-descriptions-item>
      <el-descriptions-item label="处理人">{{ todo?.handlerName || '-' }}</el-descriptions-item>
      <el-descriptions-item label="标题" :span="2">{{ todo?.title }}</el-descriptions-item>
      <el-descriptions-item label="待执行内容" :span="2">
        <div class="todo-review-detail">{{ todo?.content || '（无明细）' }}</div>
      </el-descriptions-item>
      <el-descriptions-item v-if="todo?.runStatus" label="执行状态" :span="2">
        <dict-value :dict-type="DICT_TYPE.AI_AGENT_RUN_STATUS" :value="todo.runStatus" />
        {{ todo.runError }}
      </el-descriptions-item>
      <el-descriptions-item label="处理意见" :span="2">{{ todo?.handleComment || '-' }}</el-descriptions-item>
    </el-descriptions>
  </el-dialog>
</template>

<script setup lang="ts">
import { DICT_TYPE } from '@/constants/dict'
import type { AgentTodo } from '@/api/ai/agent'
import { formatDateTime } from '@/utils/dateFormat'

/** 展示候选人可核对的冻结变更与办理意见。 */
defineProps<{ todo: AgentTodo | null }>()
const visible = defineModel<boolean>()
</script>

<style scoped>
.todo-review-detail {
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 13px;
  line-height: 1.6;
  max-height: 320px;
  overflow-y: auto;
  padding: 10px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
}
</style>
