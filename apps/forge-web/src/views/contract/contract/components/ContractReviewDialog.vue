<template>
  <el-dialog v-model="visible" title="合同评审" width="min(720px, 96vw)" align-center append-to-body destroy-on-close
    :close-on-press-escape="!reportVisible">
    <template #header="{ titleClass }">
      <div class="review-heading">
        <h2 :class="titleClass">合同评审</h2>
        <p>{{ contractTitle }}</p>
      </div>
    </template>

    <AgentTaskList :key="listKey" :query="query" unit="步" heading="评审记录" empty-description="暂无评审记录"
      result-label="查看报告" hide-task-title :load-result="loadReport" @result="showReport">
      <template #toolbar-actions>
        <el-button v-if="draft" type="primary" :loading="submitting" @click="submitReview">发起评审</el-button>
      </template>
    </AgentTaskList>
  </el-dialog>
  <ContractReviewReportDialog v-if="selectedReport" v-model="reportVisible" :contract-title="contractTitle"
    :view="selectedReport.view" :task-id="selectedReport.task.id" :created-at="selectedReport.task.createTime"
    @closed="selectedReport = null" />
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import AgentTaskList from '@/components/ai/AgentTaskList.vue'
import type { AgentTask } from '@/api/ai/agentTask'
import { contractApi, type ContractReviewReportView } from '@/api/contract/contract'
import ContractReviewReportDialog from './ContractReviewReportDialog.vue'

defineOptions({ name: 'ContractReviewDialog' })

/** 当前合同中的草稿可发起评审，历史报告按任务权限读取。 */
const props = defineProps<{ contractId: string; contractTitle: string; draft: boolean }>()
const visible = defineModel<boolean>({ default: false })
const selectedReport = shallowRef<{ view: ContractReviewReportView; task: AgentTask } | null>(null)
const reportVisible = ref(false)
const submitting = ref(false)
let disposed = false
onBeforeUnmount(() => { disposed = true })
const listKey = ref(0)
const query = computed(() => ({ type: 'contract-review', scope: `contract:${props.contractId}` }))

const loadReport = (taskId: string, signal: AbortSignal) => contractApi.reviewReport(props.contractId, taskId, signal)

/** 报告在独立弹窗打开，任务列表保留滚动位置和轮询状态。 */
const showReport = (view: ContractReviewReportView, task: AgentTask) => {
  selectedReport.value = { view, task }
  reportVisible.value = true
}

/** 入队后重新加载共用任务列表。关闭弹窗只停止界面查询，任务仍由服务端处理。 */
const submitReview = async () => {
  submitting.value = true
  try {
    const task = await contractApi.submitReview(props.contractId)
    if (disposed || !visible.value) return
    listKey.value++
    ElMessage.success(task.status === 'RUNNING' ? '评审正在进行' : '评审任务已入队')
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.review-heading h2 {
  margin: 0;
  font-weight: 600;
}
.review-heading p {
  margin: 6px 0 0;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}
</style>
