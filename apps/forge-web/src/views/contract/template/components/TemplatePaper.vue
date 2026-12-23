<template>
  <div ref="canvasRef" class="editor-canvas">
    <div class="paper-frame" :class="{ scaled: scale < 1 }" :style="{ height: paperHeight * scale + 'px' }">
      <div ref="paperRef" class="editor-paper" :style="paperStyle">
        <EditorContent v-if="editor" ref="contentRef" :editor="editor" class="editor-content" />
        <!-- 虚线只用于编辑时估算分页，不属于版本正文。 -->
        <div v-for="i in pageGuides" :key="i" class="page-guide"
          :style="{ top: layout.marginTop + i * layout.contentHeight + 'px' }">
          <span class="page-guide-label">第 {{ i }} 页</span>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { useElementSize } from '@vueuse/core'
import { EditorContent, type Editor } from '@tiptap/vue-3'
import type { PaperMarginCode, PaperSizeCode, TemplateItem } from '@/types/contract'

/** 合同编辑和历史版本预览共用的纸张。调用方负责创建和销毁 Tiptap 实例，加载期间可传 null。 */
const props = defineProps<{
  editor: Editor | null
  /** 预览时按可用宽度等比缩小，默认保持编辑时的原始尺寸。 */
  fitWidth?: boolean
  /** 自定义宽高按纵向毫米数传入，横向时统一交换宽高。 */
  paper: Pick<TemplateItem, 'paperSize' | 'paperOrientation' | 'marginPreset' | 'customWidthMm' | 'customHeightMm'>
}>()

// 纸张毫米数和 96dpi 下的上下、左右边距像素值与 PDF 的 @page 设置一致。
const sizes: Record<Exclude<PaperSizeCode, 'CUSTOM'>, [number, number]> = {
  A4: [210, 297], A5: [148, 210], B3: [250, 353], LETTER: [215.9, 279.4], LEGAL: [215.9, 355.6]
}
const margins: Record<PaperMarginCode, [number, number]> = {
  NARROW: [48, 48], NORMAL: [96, 120], WIDE: [96, 192]
}
const mmToPx = (mm: number) => Math.round(mm * (96 / 25.4))

const layout = computed(() => {
  const paper = props.paper
  const [width, height] = paper.paperSize === 'CUSTOM'
    ? [paper.customWidthMm ?? sizes.A4[0], paper.customHeightMm ?? sizes.A4[1]]
    : sizes[paper.paperSize] ?? sizes.A4
  const landscape = paper.paperOrientation === 'LANDSCAPE'
  const [marginTop, marginLeft] = margins[paper.marginPreset ?? 'NORMAL'] ?? margins.NORMAL
  return {
    width: Math.max(200, mmToPx(landscape ? height : width)),
    padding: `${marginTop}px ${marginLeft}px`,
    marginTop,
    contentHeight: Math.max(200, mmToPx(landscape ? width : height) - marginTop * 2)
  }
})

// 按原纸宽完成排版后再缩放，避免窄屏预览改变换行。外层按缩放后的高度滚动。
const canvasRef = ref<HTMLElement>()
const paperRef = ref<HTMLElement>()
const { width: canvasWidth } = useElementSize(canvasRef)
const { height: paperHeight } = useElementSize(paperRef, undefined, { box: 'border-box' })
const scale = computed(() => props.fitWidth && canvasWidth.value
  ? Math.min(1, canvasWidth.value / layout.value.width)
  : 1)
const paperStyle = computed(() => ({
  width: layout.value.width + 'px',
  padding: layout.value.padding,
  transform: scale.value < 1 ? `scale(${scale.value})` : undefined
}))

// 只观测本张纸的正文，避免预览和编辑器同时挂载时跨窗口计算分页。
const contentRef = ref<InstanceType<typeof EditorContent>>()
const { height: contentHeight } = useElementSize(contentRef)
const pageGuides = computed(() => {
  if (!props.editor?.isEditable) return 0
  return Math.max(0, Math.ceil(contentHeight.value / layout.value.contentHeight) - 1)
})
</script>

<style scoped>
/* 纸张画布：灰底衬托 + 居中白纸（内容自适应，min-height 兜底） */
.editor-canvas {
  flex: 1;
  min-height: 0;
  overflow: auto;
  background: var(--el-fill-color-light);
  border-radius: 6px;
  padding: 16px;
}
.paper-frame {
  display: contents;
}
.paper-frame.scaled {
  display: block;
  overflow: clip;
  overflow-clip-margin: 12px;
}
.scaled .editor-paper {
  min-height: 0;
  transform-origin: top left;
}
.editor-paper {
  position: relative;
  margin: 0 auto;
  min-height: 100%;
  max-width: none;
  /* 弹窗正文默认是灰色，纸张统一使用编辑区的正文颜色。 */
  color: initial;
  background: var(--el-bg-color);
  border-radius: 4px;
  box-shadow: 0 2px 10px rgb(0 0 0 / 8%);
  box-sizing: border-box;
}
.page-guide {
  position: absolute;
  left: 0;
  right: 0;
  border-top: 1px dashed #c0c4cc;
  pointer-events: none;
}
.page-guide-label {
  position: absolute;
  right: 4px;
  top: 2px;
  font-size: 11px;
  color: #c0c4cc;
  background: var(--el-bg-color);
  padding: 0 4px;
}

/* 合同正文基础样式：逐条对齐 PDF BASE_CSS（12pt=16px 口径，所见即所渲染） */
.editor-content :deep(.tiptap) {
  outline: none;
  min-height: 200px;
  font-family: 'Noto Serif SC', 'Songti SC', serif;
  font-size: 16px; /* =12pt */
  line-height: 1.7;
}
.editor-content :deep(.tiptap h1) { font-family: 'Noto Sans SC', 'PingFang SC', sans-serif; font-size: 24px; text-align: center; margin: 0 0 19px; }
.editor-content :deep(.tiptap h2) { font-family: 'Noto Sans SC', 'PingFang SC', sans-serif; font-size: 20px; margin: 16px 0 8px; }
.editor-content :deep(.tiptap h3) { font-family: 'Noto Sans SC', 'PingFang SC', sans-serif; font-size: 17px; margin: 13px 0 7px; }
.editor-content :deep(.tiptap h4) { font-family: 'Noto Sans SC', 'PingFang SC', sans-serif; font-size: 16px; margin: 13px 0 7px; }
.editor-content :deep(.tiptap p) { margin: 0 0 8px; text-align: justify; }
.editor-content :deep(.tiptap table) { width: 100%; border-collapse: collapse; margin: 8px 0; }
.editor-content :deep(.tiptap th),
.editor-content :deep(.tiptap td) { border: 1px solid #333; padding: 5px 8px; }
.editor-content :deep(.tiptap th) { background: #f2f2f2; font-family: 'Noto Sans SC', 'PingFang SC', sans-serif; }
.editor-content :deep(.tiptap ul),
.editor-content :deep(.tiptap ol) { margin: 0 0 8px; padding-left: 32px; }
.editor-content :deep(.tiptap li) { margin: 0 0 3px; }
.editor-content :deep(.tiptap li > p) { margin: 0; }
.editor-content :deep(.tiptap th > p),
.editor-content :deep(.tiptap td > p) { margin: 0; }
.editor-content :deep(.tiptap blockquote) { margin: 0 0 8px; padding-left: 32px; border-left: 3px solid #ccc; color: #555; }

/* 变量芯片 */
.editor-content :deep(.ct-var) {
  display: inline-block;
  padding: 0 6px;
  margin: 0 2px;
  border-radius: 3px;
  background: var(--el-color-primary-light-8);
  color: var(--el-color-primary);
  border: 1px solid var(--el-color-primary-light-5);
  font-size: 13px;
  white-space: nowrap;
}
</style>
