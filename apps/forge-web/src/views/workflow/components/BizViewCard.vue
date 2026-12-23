<template>
  <el-card shadow="never" class="bizview-card" :class="{ 'bizview-card--preview-open': previewVisible && !isMobile }">
    <template #header>
      <div class="card-header">
        <span>业务单据</span>
        <el-button
          v-if="preview"
          type="primary"
          size="small"
          :disabled="previewVisible"
          @click="previewVisible = true"
        >
          预览单据
        </el-button>
      </div>
    </template>

    <el-descriptions :column="isMobile ? 1 : 2" size="small" border>
      <el-descriptions-item v-for="field in data.fields || []" :key="field.label" :label="field.label">
        {{ formatBizViewField(field) }}
      </el-descriptions-item>
    </el-descriptions>

    <div v-if="(data.attachments || []).length > 0" class="attachments">
      <div class="attachments-title">附件（{{ (data.attachments || []).length }}）</div>
      <div v-for="att in data.attachments" :key="att.id" class="attachment-row">
        <el-icon class="attachment-icon"><Document /></el-icon>
        <span class="attachment-name" :title="att.name">{{ att.name }}</span>
        <span class="attachment-size">{{ formatSize(att.size) }}</span>
        <el-button
          link
          type="primary"
          size="small"
          :loading="downloadingId === att.id"
          @click="download(att)"
        >
          下载
        </el-button>
      </div>
    </div>

    <BizPreviewDrawer v-if="preview" v-model="previewVisible" :instance-id="instanceId" :preview="preview" />
  </el-card>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Document } from '@element-plus/icons-vue'
import { processInstanceApi } from '@/api/workflow/process-instance'
import { useResponsive } from '@/composables/useResponsive'
import type { BizViewAttachment, BizViewData } from '@/types/workflow'
import BizPreviewDrawer from './BizPreviewDrawer.vue'
import { buildBizPreview } from './bizPreview'
import { formatBizViewField } from './bizViewFormat'

/** 任务办理与流程详情共用的业务单据卡，仅在当前实例允许预览时提供入口。 */
defineOptions({ name: 'BizViewCard' })

const props = defineProps<{
  /** 流程实例ID（预览/附件代理端点入参） */
  instanceId: string
  /** 业务单据视图数据（父组件经 getBizView 获取） */
  data: BizViewData
}>()

const { isMobile } = useResponsive()

const preview = computed(() => buildBizPreview(props.data, props.instanceId))
const previewVisible = ref(false)
const downloadingId = ref<BizViewAttachment['id'] | null>(null)

// 同一个抽屉可能刷新或切换实例，不能让上一份文件留在新单据旁边。
watch([() => props.instanceId, () => props.data], () => { previewVisible.value = false })

const download = async (att: BizViewAttachment) => {
  downloadingId.value = att.id
  try {
    const blob = await processInstanceApi.downloadBizAttachment(props.instanceId, att.id)
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = att.name || `attachment-${att.id}`
    document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    URL.revokeObjectURL(url)
  } finally {
    downloadingId.value = null
  }
}

const formatSize = (size: number | null | undefined): string => {
  if (!size || size <= 0) return '-'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}
</script>

<style scoped>
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.attachments {
  margin-top: 12px;
}

.attachments-title {
  font-size: 13px;
  color: var(--el-text-color-secondary);
  margin-bottom: 6px;
}

.attachment-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 0;
  font-size: 13px;
}

.attachment-icon {
  color: var(--el-text-color-secondary);
  flex-shrink: 0;
}

.attachment-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.attachment-size {
  color: var(--el-text-color-secondary);
  flex-shrink: 0;
}

/* 仅在宽屏预览时收窄右侧抽屉。手机保持审批表单原宽，关闭预览即可继续填写。 */
:global(.el-drawer.workflow-approval-drawer:has(.bizview-card--preview-open)) {
  width: 50% !important;
}
</style>
