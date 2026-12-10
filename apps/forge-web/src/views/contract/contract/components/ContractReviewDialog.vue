<template>
  <el-dialog v-model="visible" title="合同评审" width="min(1000px, 96vw)" append-to-body destroy-on-close>
    <template v-if="view">
      <el-button link type="primary" class="review-back" @click="view = null">返回评审任务</el-button>
      <ContractReviewReport :view="view" />
    </template>
    <template v-else>
      <div class="review-actions">
        <el-button v-if="draft" type="primary" :loading="submitting" @click="submitReview">发起评审</el-button>
      </div>
      <AgentTaskList :key="listKey" :query="query" unit="步" result-label="查看报告"
        :load-result="loadReport" @result="showReport" />
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import AgentTaskList from '@/components/ai/AgentTaskList.vue'
import { contractApi, type ContractReviewReportView } from '@/api/contract/contract'
import ContractReviewReport from './ContractReviewReport.vue'

defineOptions({ name: 'ContractReviewDialog' })

/** contractId 来自已加载的合同详情。只有草稿显示发起入口，历史报告按任务权限读取。 */
const props = defineProps<{ contractId: string; draft: boolean }>()
const visible = defineModel<boolean>({ default: false })
const view = ref<ContractReviewReportView | null>(null)
const submitting = ref(false)
const listKey = ref(0)
const query = computed(() => ({ type: 'contract-review', scope: `contract:${props.contractId}` }))

const loadReport = (taskId: string, signal: AbortSignal) => contractApi.reviewReport(props.contractId, taskId, signal)

const showReport = (report: ContractReviewReportView) => {
  view.value = report
}

/** 入队后重新加载共用任务列表。关闭弹窗只停止界面查询，任务仍由服务端处理。 */
const submitReview = async () => {
  submitting.value = true
  try {
    const task = await contractApi.submitReview(props.contractId)
    if (!visible.value) return
    listKey.value++
    ElMessage.success(task.status === 'RUNNING' ? '评审正在进行' : '评审任务已入队')
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.review-actions {
  display: flex;
  justify-content: flex-end;
}
.review-back {
  margin-bottom: 12px;
}
</style>
