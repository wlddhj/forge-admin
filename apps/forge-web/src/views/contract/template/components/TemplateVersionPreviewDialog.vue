<template>
  <el-dialog v-model="visible" :title="`v${version.versionNo} 内容预览`" width="fit-content"
    style="max-width: 96vw" align-center append-to-body destroy-on-close>
    <el-alert v-if="failed" title="版本内容读取失败" type="error" :closable="false" show-icon />
    <TemplatePaper v-else v-loading="!preview" class="preview-canvas" :paper="template" :editor="preview" fit-width />
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, shallowRef, watch } from 'vue'
import { Editor } from '@tiptap/vue-3'
import { templateApi } from '@/api/contract/template'
import type { TemplateItem, TemplateVersionItem } from '@/types/contract'
import { createTemplateExtensions } from '../extensions'
import TemplatePaper from './TemplatePaper.vue'

const visible = defineModel<boolean>({ default: false })
const props = defineProps<{
  /** 纸张设置保存在模板上，历史版本与编辑器沿用同一份设置。 */
  template: TemplateItem
  /** 列表行只提供版本标识和标题，打开时按所选版本读取正文。 */
  version: TemplateVersionItem
}>()
const preview = shallowRef<Editor | null>(null)
const failed = ref(false)

watch([visible, () => props.version.id], async ([open, id], _, onCleanup) => {
  if (!open) return
  failed.value = false
  // 切换版本、关闭或卸载时释放只读实例，忽略之前尚未返回的请求。
  let cancelled = false
  onCleanup(() => {
    cancelled = true
    preview.value?.destroy()
    preview.value = null
  })
  try {
    const version = await templateApi.getVersion(id)
    if (cancelled) return
    preview.value = new Editor({
      editable: false,
      content: version.contentHtml ?? '',
      extensions: createTemplateExtensions()
    })
  } catch {
    if (!cancelled) failed.value = true
  }
}, { immediate: true })
</script>

<style scoped>
/* 让长合同在弹窗内滚动，保留标题和关闭入口。 */
.preview-canvas {
  height: min(82vh, calc(100dvh - 84px));
}
</style>
