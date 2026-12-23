<template>
  <el-dialog v-model="visible" title="合同详情" width="800px" destroy-on-close append-to-body @opened="loadDetail">
    <div v-loading="loading" class="detail-body">
      <el-descriptions :column="2" border size="small">
        <el-descriptions-item label="合同标题" :span="2">{{ detail?.title || '-' }}</el-descriptions-item>
        <el-descriptions-item label="合同编号">{{ detail?.contractNo || '定稿后生成' }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <dict-value :dict-type="DICT_TYPE.CONTRACT_STATUS" :value="detail?.status ?? null" />
        </el-descriptions-item>
        <el-descriptions-item label="模板">
          {{ detail?.templateName ? `${detail.templateName} · v${detail.templateVersionNo}` : '-' }}
        </el-descriptions-item>
        <el-descriptions-item label="分类">
          {{ detail?.categoryName || '-' }}
        </el-descriptions-item>
        <el-descriptions-item label="审批编号">
          <WorkflowApprovalLink v-if="detail?.id === contractId" :row="detail" permission="contract:contract:list"
            @open="emit('approval', $event)" />
          <span v-else>-</span>
        </el-descriptions-item>
        <el-descriptions-item label="创建时间">{{ formatDateTime(detail?.createTime) }}</el-descriptions-item>
        <el-descriptions-item label="备注" :span="2">{{ detail?.remark || '-' }}</el-descriptions-item>
      </el-descriptions>

      <!-- 变量值 -->
      <el-divider content-position="left">变量内容</el-divider>
      <el-empty v-if="!fieldEntries.length" description="无变量" :image-size="60" />
      <el-descriptions v-else :column="2" border size="small">
        <el-descriptions-item v-for="{ key, label, value } in fieldEntries" :key="key" :label="label">
          {{ value ?? '-' }}
        </el-descriptions-item>
      </el-descriptions>
    </div>

    <template #footer>
      <div class="detail-footer">
        <el-button v-if="businessAi.enabled && detail?.id === contractId"
          v-permission="'contract:contract:review'" type="primary" plain @click="reviewVisible = true">
          AI 评审
        </el-button>
        <!-- 备注是管理性信息：任意状态可改（含审批中/已定稿） -->
        <el-button v-permission="'contract:contract:update'" plain @click="editRemark">
          修改备注
        </el-button>
        <el-button v-permission="'contract:contract:preview'" type="primary" plain :loading="previewing" @click="doPreview">
          {{ detail?.status === 2 ? '预览定稿 PDF' : '实时预览 PDF' }}
        </el-button>
        <el-button v-if="detail?.pdfAttachmentId" type="success" @click="downloadFinalPdf">
          下载定稿 PDF
        </el-button>
        <el-button v-permission="'contract:contract:print'" type="primary" @click="printVisible = true">
          打印
        </el-button>
      </div>
    </template>

    <ContractPdfPreviewDrawer v-model="pdfDrawerVisible" :pdf-url="pdfUrl" :contract-title="detail?.title" />
    <PrintDialog v-model="printVisible" :contract-id="contractId" />
    <ContractReviewDialog v-if="businessAi.enabled && visible && reviewVisible && detail?.id === contractId" v-model="reviewVisible"
      :contract-id="contractId" :contract-title="detail.title" :draft="detail.status === 0" />
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { ElMessage, ElMessageBox } from 'element-plus'
import { contractApi } from '@/api/contract/contract'
import { downloadAttachmentById, saveAttachmentById } from '@/api/system'
import { formatDateTime } from '@/utils/dateFormat'
import { DICT_TYPE } from '@/constants/dict'
import type { ContractItem } from '@/types/contract'
import type { ApprovalBinding } from '@/types/workflow'
import WorkflowApprovalLink from '@/views/workflow/components/WorkflowApprovalLink.vue'
import ContractPdfPreviewDrawer from './ContractPdfPreviewDrawer.vue'
import ContractReviewDialog from './ContractReviewDialog.vue'
import PrintDialog from './PrintDialog.vue'

const businessAi = useBusinessAiStore()
defineOptions({ name: 'ContractDetail' })

const props = defineProps<{ contractId: string }>()
const emit = defineEmits<{ updated: []; approval: [row: ApprovalBinding] }>()
const visible = defineModel<boolean>({ default: false })

const loading = ref(false)
const detail = ref<ContractItem | null>(null)
const pdfUrl = ref('')
const pdfDrawerVisible = ref(false)
const previewing = ref(false)
const printVisible = ref(false)
const reviewVisible = ref(false)
watch(() => businessAi.enabled, enabled => {
  if (!enabled) reviewVisible.value = false
})

// 切换合同或关闭详情时，前一份单据的审批编号和查询结果同时失效。
let requestId = 0
watch([visible, () => props.contractId], ([opened, current], [wasOpen, previous]) => {
  reviewVisible.value = false
  requestId++
  detail.value = null
  if (opened && wasOpen && current !== previous) void loadDetail()
})

const fieldEntries = computed(() => {
  const labels = new Map(detail.value?.fieldDefs?.map(def => [def.key, def.label?.trim()]))
  // 按合同实际保存的变量逐项展示；历史变量缺少显示名时保留原键以便辨认。
  return Object.entries(detail.value?.fieldValues ?? {}).map(([key, value]) => ({
    key, label: labels.get(key) || key, value
  }))
})

/** 供审批完成后同步更新已打开的合同详情，丢弃切换合同前的旧响应。 */
const loadDetail = async () => {
  const id = ++requestId
  loading.value = true
  try {
    const data = await contractApi.detail(props.contractId)
    if (id === requestId) detail.value = data
  } finally {
    if (id === requestId) loading.value = false
  }
}

let previewUrl = ''
onUnmounted(() => {
  if (previewUrl) URL.revokeObjectURL(previewUrl)
})

const downloadFinalPdf = () => {
  if (detail.value?.pdfAttachmentId) {
    return saveAttachmentById(detail.value.pdfAttachmentId, `合同-${detail.value.contractNo || props.contractId}.pdf`)
  }
}

const doPreview = async () => {
  previewing.value = true
  try {
    const blob = detail.value?.pdfAttachmentId
      ? await downloadAttachmentById(detail.value.pdfAttachmentId)
      : await contractApi.previewPdf(props.contractId)
    if (previewUrl) URL.revokeObjectURL(previewUrl)
    previewUrl = URL.createObjectURL(blob)
    pdfUrl.value = previewUrl
    pdfDrawerVisible.value = true
  } finally {
    previewing.value = false
  }
}

/** 修改备注：任意状态可改（含审批中/已定稿），不影响合同内容与审批 */
const editRemark = async () => {
  let value: string
  try {
    ({ value } = await ElMessageBox.prompt('备注为管理性信息，不参与合同内容渲染', '修改备注', {
      inputValue: detail.value?.remark ?? '',
      inputType: 'textarea',
      inputPlaceholder: '选填，最长 500 字',
      inputValidator: (v: string) => !v || v.length <= 500 || '备注最长 500 字',
      confirmButtonText: '保存',
      cancelButtonText: '取消'
    }))
  } catch {
    return // 取消
  }
  await contractApi.updateRemark(props.contractId, value.trim())
  ElMessage.success('备注已更新')
  loadDetail()
  emit('updated')
}

defineExpose({ loadDetail })
</script>

<style scoped>
.detail-body {
  padding: 0 4px;
}
.pdf-actions {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
}
.detail-footer {
  display: flex;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 8px;
}
</style>
