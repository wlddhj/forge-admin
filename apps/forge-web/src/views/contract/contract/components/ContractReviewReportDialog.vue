<template>
  <el-dialog v-model="visible" title="合同评审报告" fullscreen append-to-body destroy-on-close
    class="contract-review-report-dialog" header-class="contract-review-report-header"
    body-class="contract-review-report-body" :show-close="false" @closed="emit('closed')">
    <template #header>
      <div class="report-header">
        <el-button class="report-back" :icon="ArrowLeft" @click="visible = false">{{ fromCenter ? '关闭报告' : '返回评审记录' }}</el-button>
        <div class="report-title">
          <h2>合同评审报告</h2>
          <p>{{ contractTitle }}<span> · {{ formatDateTime(createdAt) }} 发起</span></p>
        </div>
        <el-button class="report-download" type="primary" :icon="Download" :loading="downloading" @click="downloadPdf">
          下载 PDF
        </el-button>
      </div>
    </template>

    <ContractReviewReport :view="view" />
  </el-dialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { ArrowLeft, Download } from '@element-plus/icons-vue'
import { contractApi, type ContractReviewReportView } from '@/api/contract/contract'
import { formatDateTime } from '@/utils/dateFormat'
import ContractReviewReport from './ContractReviewReport.vue'

defineOptions({ name: 'ContractReviewReportDialog' })

/** 只展示用户主动打开的报告，下载使用同一报告任务。 */
const props = defineProps<{
  view: ContractReviewReportView
  contractTitle: string
  taskId: string
  createdAt: number
  /** 任务中心直达报告时，下层为业务列表。 */
  fromCenter?: boolean
}>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ closed: [] }>()
const downloading = ref(false)
let downloadRequest: AbortController | undefined

/** 通过鉴权接口获取 PDF，交给浏览器下载后释放临时地址。 */
const downloadPdf = async () => {
  if (downloading.value) return
  const controller = new AbortController()
  downloadRequest = controller
  downloading.value = true
  try {
    const blob = await contractApi.downloadReviewReport(props.view.report.contractId, props.taskId, controller.signal)
    if (!visible.value || controller.signal.aborted) return
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `合同评审报告-${props.taskId}.pdf`
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  } catch {
    // 鉴权和下载失败由请求封装显示，报告继续可读。
  } finally {
    downloadRequest = undefined
    downloading.value = false
  }
}

onBeforeUnmount(() => downloadRequest?.abort())
</script>

<style scoped>
:global(.contract-review-report-dialog.el-dialog.is-fullscreen) {
  --el-dialog-padding-primary: 0;
  width: 100% !important;
  height: 100dvh;
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  overflow: hidden;
  border-radius: 0;
  background: var(--el-fill-color-extra-light);
}
:global(.contract-review-report-header.el-dialog__header) {
  flex: none;
  padding: 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
  background: var(--el-bg-color);
}
:global(.contract-review-report-body.el-dialog__body) {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-height: 0;
  max-height: none;
  padding: 0;
  overflow: hidden;
}
.report-header {
  display: grid;
  grid-template-areas: 'back title download';
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px 18px;
  max-width: 1760px;
  margin: 0 auto;
  padding: 14px clamp(14px, 3vw, 42px);
}
.report-back {
  grid-area: back;
  justify-self: start;
}
.report-title {
  grid-area: title;
}
.report-download {
  grid-area: download;
  justify-self: end;
}
.report-title h2 {
  margin: 0;
  font-size: clamp(20px, 2vw, 26px);
  line-height: 1.3;
  color: var(--el-text-color-primary);
}
.report-title p {
  margin: 4px 0 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
}
.report-title span {
  color: var(--el-text-color-secondary);
}
@media (max-width: 760px) {
  .report-header {
    grid-template-areas: 'back download' 'title title';
    grid-template-columns: minmax(0, 1fr) auto;
  }
}
</style>
