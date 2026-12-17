<template>
  <el-dialog v-model="visible" title="流程批量诊断" width="min(720px, 94vw)" append-to-body destroy-on-close>
    <template v-if="report">
      <el-collapse>
        <el-collapse-item v-for="item in report.items" :key="item.instance.id" :name="item.instance.id">
          <template #title>{{ item.instance.title || item.instance.id }} · {{ item.diagnosis.title }}</template>
          <InstanceDiagnosisDetails :diagnosis="item.diagnosis" />
        </el-collapse-item>
      </el-collapse>
    </template>
    <template v-else-if="visible">
      <p v-if="instanceIds.length && !submitted" class="batch-selection" role="status">
        已选 {{ instanceIds.length }} 个实例，每次最多诊断 {{ maxInstances }} 个。
      </p>
      <AgentTaskList :key="refreshKey" :query="taskQuery" unit="个实例" heading="诊断记录" empty-description="暂无诊断记录"
        :load-result="loadResult" @result="showReport" />
    </template>

    <template #footer>
      <el-button v-if="report && !initialReport" @click="report = undefined">返回任务</el-button>
      <el-button v-else @click="visible = false">关闭</el-button>
      <el-button v-if="!report && instanceIds.length && !submitted" type="primary" :loading="submitting"
        :disabled="instanceIds.length > maxInstances" @click="submit">
        提交诊断
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { agentTaskApi, type AgentTaskQuery } from '@/api/ai/agentTask'
import { processInstanceApi, type BatchDiagnosisReport } from '@/api/workflow/process-instance'
import AgentTaskList from '@/components/ai/AgentTaskList.vue'
import InstanceDiagnosisDetails from './InstanceDiagnosisDetails.vue'

defineOptions({ name: 'BatchDiagnosisDialog' })
const visible = defineModel<boolean>({ default: false })
const props = defineProps<{
  /** 本次从列表勾选的实例。不传选中项时只打开历史任务。 */
  instanceIds: string[]
  /** 任务中心精确定位的只读报告，不触发勾选、重新诊断或加载其他任务。 */
  initialReport?: BatchDiagnosisReport
}>()
const maxInstances = 10
const taskQuery: AgentTaskQuery = { type: 'workflow-batch-diagnosis', scope: 'instances' }
const loadResult = agentTaskApi.result<BatchDiagnosisReport>
const report = ref<BatchDiagnosisReport | undefined>(props.initialReport)
const submitting = ref(false)
const submitted = ref(false)
const refreshKey = ref(0)
let openNumber = 0

watch(visible, () => {
  openNumber++
  report.value = undefined
  submitting.value = false
  submitted.value = false
})
onBeforeUnmount(() => { openNumber++ })

const submit = async () => {
  if (submitting.value || !props.instanceIds.length || props.instanceIds.length > maxInstances) return
  const opening = openNumber
  submitting.value = true
  try {
    await processInstanceApi.submitBatchDiagnosis(props.instanceIds)
    // 关闭弹窗只停止轮询。晚到的提交响应不会修改新打开的弹窗。
    if (opening === openNumber) {
      submitted.value = true
      refreshKey.value++
    }
  } catch {
    // 请求封装显示错误，保留选中项供再次提交。
  } finally {
    if (opening === openNumber) submitting.value = false
  }
}

const showReport = (result: BatchDiagnosisReport) => { report.value = result }
</script>

<style scoped>
.batch-selection {
  margin: 0 0 12px;
  color: var(--el-text-color-secondary);
}
</style>
