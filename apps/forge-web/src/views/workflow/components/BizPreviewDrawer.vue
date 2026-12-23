<template>
  <!-- 允许直接操作右侧审批表单，不再叠加一层遮罩。 -->
  <el-drawer
    v-model="visible"
    :title="title ? `单据预览：${title}` : '单据预览'"
    direction="ltr"
    size="50%"
    :modal="false"
    modal-penetrable
    :lock-scroll="false"
    append-to-body
    destroy-on-close
    class="bizview-preview-drawer"
  >
    <iframe :src="previewUrl" :title="title || '单据预览'" class="preview-frame" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useObjectUrl } from '@vueuse/core'

/** 工作流单据左侧预览。调用方在取得文件后打开，关闭时清空 file。 */
const props = defineProps<{ file?: Blob; title?: string }>()
const visible = defineModel<boolean>({ default: false })

// 文件清空或组件卸载时自动释放原始 URL。PDF 默认收起缩略图并适应半屏宽度。
const fileUrl = useObjectUrl(() => props.file)
const previewUrl = computed(() => props.file?.type === 'application/pdf' && fileUrl.value
  ? `${fileUrl.value}#navpanes=0&view=FitH`
  : fileUrl.value)
</script>

<style scoped>
/* 移动端全局样式会强制抽屉全宽，预览仍需保留右半屏。 */
:global(.bizview-preview-drawer) {
  max-width: 50%;
}

:global(.bizview-preview-drawer .el-drawer__body) {
  padding: 0;
}

.preview-frame {
  display: block;
  width: 100%;
  height: 100%;
  border: 0;
}
</style>
