<template>
  <!-- 固定 modal，避免 Element Plus 切换遮罩时卸载详情。手机全屏并关闭点击穿透，宽屏保留右侧操作。 -->
  <el-drawer
    v-model="visible"
    :title="preview.title ? `单据预览：${preview.title}` : '单据预览'"
    direction="ltr"
    :size="isMobile ? '100%' : '50%'"
    :modal="false"
    :modal-penetrable="!isMobile"
    :lock-scroll="isMobile"
    append-to-body
    destroy-on-close
    class="bizview-preview-drawer"
  >
    <div v-loading="loading" class="preview-body">
      <el-empty v-if="failed" description="单据暂时无法预览">
        <el-button type="primary" size="small" @click="retry++">重试</el-button>
      </el-empty>
      <component :is="page" v-else-if="page && preview.kind === 'detail'"
        :biz-id="preview.bizId" :instance-id="instanceId" preview />
      <iframe v-else-if="pdfUrl" :src="`${pdfUrl}#toolbar=0&navpanes=0&view=FitH`"
        :title="preview.title || '单据 PDF'" class="preview-frame" />
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, shallowRef, watch, type Component } from 'vue'
import { useObjectUrl } from '@vueuse/core'
import { useResponsive } from '@/composables/useResponsive'
import { processInstanceApi } from '@/api/workflow/process-instance'
import type { BizPreview } from './bizPreview'

/** 任务办理和流程详情共用的预览抽屉，手机全屏、宽屏左侧半屏。只挂载已核对地址的只读组件或 PDF。 */
const props = defineProps<{ instanceId: string; preview: BizPreview }>()
const visible = defineModel<boolean>({ default: false })
const { isMobile } = useResponsive()
const page = shallowRef<Component>()
const loading = ref(false)
const failed = ref(false)
const retry = ref(0)
const pdf = shallowRef<Blob>()
const pdfUrl = useObjectUrl(pdf)

// 关闭或换单后卸载业务组件、释放文件地址，避免迟到的文件和异步组件覆盖新单据。
watch([visible, () => props.preview, () => props.instanceId, retry], async ([open, target, id], _, onCleanup) => {
  page.value = undefined
  pdf.value = undefined
  failed.value = false
  loading.value = open
  if (!open) return
  const controller = new AbortController()
  const { signal } = controller
  onCleanup(() => controller.abort())
  try {
    if (target.kind === 'detail') {
      const module = await target.load()
      if (!signal.aborted) page.value = module.default
      return
    }
    const file = target.attachmentId
      ? await processInstanceApi.downloadBizAttachment(id, target.attachmentId, signal)
      : await processInstanceApi.getBizPreview(id, signal)
    if (signal.aborted) return
    // iframe 只允许加载已认证接口返回的非空 PDF，不能执行下载到的 HTML 等内容。
    if (file.size && file.type.split(';')[0].trim().toLowerCase() === 'application/pdf') pdf.value = file
    else failed.value = true
  } catch {
    if (!signal.aborted) failed.value = true
  } finally {
    if (!signal.aborted) loading.value = false
  }
}, { immediate: true })
</script>

<style scoped>
:global(.bizview-preview-drawer .el-drawer__title) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

:global(.bizview-preview-drawer .el-drawer__body) {
  padding: 0;
}

.preview-body {
  height: 100%;
  overflow: auto;
}

.preview-frame {
  display: block;
  width: 100%;
  height: 100%;
  border: 0;
}
</style>
