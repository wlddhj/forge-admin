<template>
  <el-drawer
    v-model="visible"
    :title="contractTitle ? `PDF 预览：${contractTitle}` : 'PDF 预览'"
    direction="rtl"
    :size="isMobile ? '100%' : '50%'"
    append-to-body
    destroy-on-close
    class="contract-pdf-preview-drawer"
  >
    <iframe :src="pdfUrl" :title="contractTitle || '合同预览'" class="pdf-viewer-frame" />
  </el-drawer>
</template>

<script setup lang="ts">
import { useResponsive } from '@/composables/useResponsive'

defineOptions({ name: 'ContractPdfPreviewDrawer' })

/** 合同详情和表单共用的 PDF 预览，手机全屏，宽屏右侧半屏。调用方在 PDF 加载后打开抽屉，并负责释放 pdfUrl 对应的 Blob URL。 */
defineProps<{ pdfUrl: string; contractTitle?: string }>()
const { isMobile } = useResponsive()
const visible = defineModel<boolean>({ default: false })
</script>

<style scoped>
/* 抽屉内部由 Element Plus 渲染，按业务类限定样式，让 iframe 填满正文区域。 */
:global(.contract-pdf-preview-drawer .el-drawer__body) {
  padding: 0;
}

.pdf-viewer-frame {
  display: block;
  width: 100%;
  height: 100%;
  border: 0;
}
</style>
