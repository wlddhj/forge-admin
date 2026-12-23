<template>
  <el-drawer
    v-model="visible"
    :title="initialDraft ? '编辑 AI 模板草稿' : `编辑模板：${template?.name ?? ''}`"
    class="contract-editor-drawer"
    size="94%"
    destroy-on-close
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    :show-close="!saving"
    @opened="initEditor"
  >
    <div class="editor-layout">
      <!-- 主编辑区 -->
      <div class="editor-main">
        <!-- 工具栏：图标+语义文字混合，分组完整、单行横滚 -->
        <div class="editor-toolbar">
          <el-button v-if="aiDraftTarget" size="small" type="primary" plain :disabled="!editor || saving"
            @click="aiDraftVisible = true">
            AI 起草
          </el-button>
          <div class="toolbar-group">
            <el-button v-if="template && canReadVersions" size="small" :disabled="!editor || saving"
              @click="openReview('compare')">
              版本对比
            </el-button>
            <el-button size="small" :disabled="!editor || saving" @click="openReview('check')">模板检查</el-button>
          </div>
          <div class="toolbar-group">
            <el-tooltip content="撤销" placement="bottom">
              <el-button size="small" class="tb-icon" @click="editor?.chain().focus().undo().run()">
                <el-icon><RefreshLeft /></el-icon>
              </el-button>
            </el-tooltip>
            <el-tooltip content="重做" placement="bottom">
              <el-button size="small" class="tb-icon" @click="editor?.chain().focus().redo().run()">
                <el-icon><RefreshRight /></el-icon>
              </el-button>
            </el-tooltip>
          </div>
          <div class="toolbar-group">
            <el-button size="small" class="tb-text" :type="editor?.isActive('heading', { level: 1 }) ? 'primary' : ''"
              @click="editor?.chain().focus().toggleHeading({ level: 1 }).run()">
H1
</el-button>
            <el-button size="small" class="tb-text" :type="editor?.isActive('heading', { level: 2 }) ? 'primary' : ''"
              @click="editor?.chain().focus().toggleHeading({ level: 2 }).run()">
H2
</el-button>
            <el-button size="small" class="tb-text" :type="editor?.isActive('heading', { level: 3 }) ? 'primary' : ''"
              @click="editor?.chain().focus().toggleHeading({ level: 3 }).run()">
H3
</el-button>
            <el-button size="small" class="tb-text" :type="editor?.isActive('paragraph') ? 'primary' : ''"
              @click="editor?.chain().focus().setParagraph().run()">
正文
</el-button>
          </div>
          <div class="toolbar-group">
            <el-tooltip content="加粗" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive('bold') ? 'primary' : ''"
                @click="editor?.chain().focus().toggleBold().run()">
<b>B</b>
</el-button>
            </el-tooltip>
            <el-tooltip content="斜体" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive('italic') ? 'primary' : ''"
                @click="editor?.chain().focus().toggleItalic().run()">
<i>I</i>
</el-button>
            </el-tooltip>
            <el-tooltip content="下划线" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive('underline') ? 'primary' : ''"
                @click="editor?.chain().focus().toggleUnderline().run()">
<u>U</u>
</el-button>
            </el-tooltip>
            <el-tooltip content="删除线" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive('strike') ? 'primary' : ''"
                @click="editor?.chain().focus().toggleStrike().run()">
<s>S</s>
</el-button>
            </el-tooltip>
          </div>
          <div class="toolbar-group">
            <el-select v-model="currentFontSize" size="small" style="width: 86px"
              @change="applyFontSize">
              <el-option label="默认字号" value="" />
              <el-option v-for="sz in ['12pt', '14pt', '16pt', '18pt', '24pt', '36pt']" :key="sz"
                :label="sz" :value="sz" />
            </el-select>
          </div>
          <div class="toolbar-group">
            <el-dropdown trigger="click" @command="applyHighlight">
              <el-button size="small" class="tb-icon"
                :type="editor?.isActive('highlight') ? 'primary' : ''">
                <el-icon><Brush /></el-icon>
              </el-button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-for="c in highlightColors" :key="c.value" :command="c.value">
                    <span class="hl-swatch" :style="{ background: c.value }" />{{ c.label }}
                  </el-dropdown-item>
                  <el-dropdown-item divided command="">取消高亮</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
          <div class="toolbar-group">
            <el-tooltip content="左对齐" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive({ textAlign: 'left' }) ? 'primary' : ''"
                @click="editor?.chain().focus().setTextAlign('left').run()">
左
</el-button>
            </el-tooltip>
            <el-tooltip content="居中" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive({ textAlign: 'center' }) ? 'primary' : ''"
                @click="editor?.chain().focus().setTextAlign('center').run()">
中
</el-button>
            </el-tooltip>
            <el-tooltip content="右对齐" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive({ textAlign: 'right' }) ? 'primary' : ''"
                @click="editor?.chain().focus().setTextAlign('right').run()">
右
</el-button>
            </el-tooltip>
          </div>
          <div class="toolbar-group">
            <el-tooltip content="无序列表" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive('bulletList') ? 'primary' : ''"
                @click="editor?.chain().focus().toggleBulletList().run()">
• 列表
</el-button>
            </el-tooltip>
            <el-tooltip content="有序列表" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive('orderedList') ? 'primary' : ''"
                @click="editor?.chain().focus().toggleOrderedList().run()">
1. 列表
</el-button>
            </el-tooltip>
            <el-tooltip content="引用块" placement="bottom">
              <el-button size="small" class="tb-text" :type="editor?.isActive('blockquote') ? 'primary' : ''"
                @click="editor?.chain().focus().toggleBlockquote().run()">
❝ 引用
</el-button>
            </el-tooltip>
          </div>
          <div class="toolbar-group">
            <el-tooltip content="插入表格" placement="bottom">
              <el-button size="small" class="tb-icon" @click="editor?.chain().focus().insertTable({ rows: 3, cols: 3, withHeaderRow: true }).run()">
                <el-icon><Grid /></el-icon>
              </el-button>
            </el-tooltip>
            <el-button size="small" class="tb-mini" @click="editor?.chain().focus().addRowAfter().run()">+行</el-button>
            <el-button size="small" class="tb-mini" @click="editor?.chain().focus().addColumnAfter().run()">+列</el-button>
            <el-button size="small" class="tb-mini" @click="editor?.chain().focus().deleteRow().run()">-行</el-button>
            <el-button size="small" class="tb-mini" @click="editor?.chain().focus().deleteColumn().run()">-列</el-button>
          </div>
          <div class="toolbar-group">
            <el-tooltip content="插入图片（≤5MB）" placement="bottom">
              <el-button size="small" class="tb-icon" @click="triggerImageUpload">
                <el-icon><Picture /></el-icon>
              </el-button>
            </el-tooltip>
            <el-tooltip content="水平分割线" placement="bottom">
              <el-button size="small" class="tb-icon" @click="editor?.chain().focus().setHorizontalRule().run()">
                <el-icon><Minus /></el-icon>
              </el-button>
            </el-tooltip>
            <el-tooltip content="清除格式" placement="bottom">
              <el-button size="small" class="tb-icon" @click="editor?.chain().focus().unsetAllMarks().run()">
                <el-icon><MagicStick /></el-icon>
              </el-button>
            </el-tooltip>
          </div>
          <input ref="imageInputRef" type="file" accept="image/*" hidden @change="handleImageUpload" />
        </div>

        <!-- 纸张画布：灰底衬托，白纸撑满剩余高度（内容超出继续滚动） -->
        <div class="editor-canvas">
          <div class="editor-paper" :style="{ width: paperWidthPx + 'px', padding: paperPadding }">
            <editor-content v-if="editor" :editor="editor" class="editor-content" />
            <!-- 分页参考虚线：每页内容高 = 纸高 - 上下边距（与 @page 同源计算） -->
            <div v-for="i in pageGuides" :key="i" class="page-guide" :style="{ top: guideTopPx(i) + 'px' }">
              <span class="page-guide-label">第 {{ i }} 页</span>
            </div>
          </div>
        </div>
        <div class="paper-hint">编辑区宽度按纸张内容宽约束 · 分页以预览/打印 PDF 为准</div>
      </div>

      <!-- 右侧面板 -->
      <div class="editor-side">
        <el-card shadow="never" class="side-card">
          <template #header>
            <div class="side-header">插入变量</div>
          </template>
          <div class="var-form">
            <el-input v-model="newVarKey" placeholder="标识，如 party_a" size="small" />
            <el-input v-model="newVarLabel" placeholder="名称，如 甲方名称" size="small" />
            <el-button type="primary" size="small" @click="addVariable">插入芯片</el-button>
          </div>
          <div class="var-tip">标识仅限字母数字下划线；芯片整只增删不可拆分，插入后可随文字移动</div>
        </el-card>

        <el-card shadow="never" class="side-card side-card-grow">
          <template #header>
            <div class="side-header">
              <span>变量字段属性（{{ fieldDefs.length }}）</span>
              <el-tag v-if="hasDefDiff" type="warning" size="small">有未同步改动</el-tag>
            </div>
          </template>
          <el-empty v-if="!fieldDefs.length" description="正文中插入变量芯片后，此处自动生成字段配置" :image-size="60" />
          <div v-else class="def-list">
            <div v-for="row in fieldDefs" :key="row.key" class="def-item">
              <div class="def-item-head">
                <el-tag size="small" type="info" class="def-key">{{ row.key }}</el-tag>
                <el-select v-model="row.type" size="small" style="width: 92px" @change="confirmField(row.key)">
                  <el-option label="单行" value="text" />
                  <el-option label="多行" value="textarea" />
                  <el-option label="数字" value="number" />
                  <el-option label="日期" value="date" />
                  <el-option label="下拉" value="select" />
                </el-select>
                <el-checkbox v-model="row.required" label="必填" size="small" @change="confirmField(row.key)" />
              </div>
              <div class="def-item-body">
                <el-input v-model="row.label" size="small" placeholder="显示名称" @change="confirmField(row.key)" />
                <el-input v-if="row.type === 'select'" v-model="row.optionsText" size="small"
                  placeholder="下拉选项，逗号分隔：选项1,选项2" @change="confirmField(row.key)" />
              </div>
            </div>
          </div>
        </el-card>

        <!-- 纸张设置（编辑器内直接调整，随保存生效）：一行无标签，控件自释 -->
        <el-card shadow="never" class="side-card paper-card">
          <template #header>
            <div class="side-header">纸张设置</div>
          </template>
          <div class="paper-row">
            <el-select v-model="paper.paperSize" size="small" class="paper-ctl">
              <el-option label="A4" value="A4" />
              <el-option label="A5" value="A5" />
              <el-option label="B3" value="B3" />
              <el-option label="Letter" value="LETTER" />
              <el-option label="Legal" value="LEGAL" />
              <el-option label="自定义" value="CUSTOM" />
            </el-select>
            <el-radio-group v-model="paper.paperOrientation" size="small">
              <el-radio-button value="PORTRAIT">纵向</el-radio-button>
              <el-radio-button value="LANDSCAPE">横向</el-radio-button>
            </el-radio-group>
            <el-radio-group v-model="paper.marginPreset" size="small">
              <el-radio-button value="NARROW">窄边距</el-radio-button>
              <el-radio-button value="NORMAL">正常</el-radio-button>
              <el-radio-button value="WIDE">宽边距</el-radio-button>
            </el-radio-group>
          </div>
          <div v-if="paper.paperSize === 'CUSTOM'" class="paper-row">
            <el-input-number v-model="paper.customWidthMm" :min="50" :max="600" :precision="1"
              size="small" controls-position="right" placeholder="宽" class="paper-num" />
            <span class="paper-x">×</span>
            <el-input-number v-model="paper.customHeightMm" :min="50" :max="900" :precision="1"
              size="small" controls-position="right" placeholder="高" class="paper-num" />
            <span class="paper-label-hint">mm·纵向口径</span>
          </div>
          <div class="var-tip">保存时生效；横向=交换宽高</div>
        </el-card>

        <!-- 保存版本 -->
        <el-card shadow="never" class="side-card save-card">
          <template #header>
            <div class="side-header">{{ initialDraft ? '保存草稿' : '保存版本' }}</div>
          </template>
          <el-form-item v-if="initialDraft" label="模板名称">
            <el-input v-model="draftName" maxlength="100" placeholder="请输入模板名称" />
          </el-form-item>
          <el-input v-model="changeLog" placeholder="版本变更说明（选填）" maxlength="500" size="small" />
          <div class="save-actions">
            <el-button class="save-btn" :disabled="saving" @click="visible = false">取消</el-button>
            <el-button class="save-btn" type="primary" :loading="saving" :disabled="!editor" @click="save">
              {{ initialDraft ? '保存为草稿' : '保存为新版本' }}
            </el-button>
          </div>
        </el-card>
      </div>
    </div>
    <TemplateAiDraftDialog v-if="visible && aiDraftTarget" v-model="aiDraftVisible" :editor-target="aiDraftTarget"
      @apply-draft="applyAiDraft" />
    <TemplateVersionCompareDialog v-if="visible && template && reviewSnapshot && canReadVersions"
      v-model="compareVisible" :template="template" :draft="reviewSnapshot" />
    <TemplateCheckDialog v-if="visible && reviewSnapshot" v-model="checkVisible"
      :snapshot="reviewSnapshot" :auto-field-keys="autoFieldKeys" />
  </el-drawer>
</template>


<script setup lang="ts">
import { computed, reactive, ref, shallowRef, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { Editor, EditorContent } from '@tiptap/vue-3'
import StarterKit from '@tiptap/starter-kit'
import { Table, TableCell, TableHeader, TableRow } from '@tiptap/extension-table'
import Image from '@tiptap/extension-image'
import TextAlign from '@tiptap/extension-text-align'
import Highlight from '@tiptap/extension-highlight'
import { TextStyle } from '@tiptap/extension-text-style'
import { FontSize } from '@tiptap/extension-font-size'
import { ElMessage } from 'element-plus'
import { templateApi } from '@/api/contract/template'
import { uploadAttachment } from '@/api/system'
import { hasAllPermissions } from '@/directives/permission'
import { isValidFieldKey, VariableNode } from '../extensions/variable'
import type { TemplateReviewSnapshot } from '../templateReview'
import type { EditableTemplateDraft, FieldDef, PaperMarginCode, PaperOrientationCode, PaperSizeCode, TemplateDraftPreview, TemplateItem } from '@/types/contract'
import TemplateAiDraftDialog from './TemplateAiDraftDialog.vue'
import TemplateCheckDialog from './TemplateCheckDialog.vue'
import TemplateVersionCompareDialog from './TemplateVersionCompareDialog.vue'

const businessAi = useBusinessAiStore()
defineOptions({ name: 'TemplateEditor' })

const props = defineProps<{
  template: TemplateItem | null
  /** 已生成但还未持久化的模板，与现有模板编辑互斥。 */
  initialDraft?: EditableTemplateDraft | null
}>()
/** 人工保存模板或版本成功后通知父页面刷新。 */
const emit = defineEmits<{ saved: [] }>()

const visible = defineModel<boolean>({ default: false })

const editor = shallowRef<Editor | null>(null)
const draftName = ref('')
const saving = ref(false)
const aiDraftVisible = ref(false)
const compareVisible = ref(false)
const checkVisible = ref(false)
const reviewSnapshot = shallowRef<TemplateReviewSnapshot | null>(null)
const canReadVersions = computed(() => hasAllPermissions(['contract:template:version']))
watch(() => businessAi.enabled, enabled => {
  if (!enabled) aiDraftVisible.value = false
})
// 已保存模板沿用内容版本权限，未保存草稿仍要求新建和版本权限。
const aiDraftTarget = computed(() => {
  if (!businessAi.enabled) return null
  if (!canReadVersions.value) return null
  if (props.template) {
    const { id, name, categoryName } = props.template
    return { id, name, categoryName }
  }
  if (props.initialDraft && hasAllPermissions(['contract:template:create'])) {
    return { categoryId: props.initialDraft.categoryId, name: draftName.value || props.initialDraft.name }
  }
  return null
})
const changeLog = ref('')
const newVarKey = ref('')
const newVarLabel = ref('')
/** 字号（textStyle.fontSize，空=默认 12pt 基础样式） */
const currentFontSize = ref('')
const applyFontSize = (v: string) => {
  if (v) {
    editor.value?.chain().focus().setFontSize(v).run()
  } else {
    editor.value?.chain().focus().unsetFontSize().run()
  }
}
const syncFontSize = () => {
  currentFontSize.value = (editor.value?.getAttributes('textStyle').fontSize as string) ?? ''
}

/** 高亮色板（multicolor） */
const highlightColors = [
  { label: '黄色', value: '#ffff00' },
  { label: '绿色', value: '#66ff66' },
  { label: '青色', value: '#66ffff' },
  { label: '粉色', value: '#ff99cc' },
  { label: '橙色', value: '#ffcc99' }
]
const applyHighlight = (color: string) => {
  if (color) {
    editor.value?.chain().focus().setHighlight({ color }).run()
  } else {
    editor.value?.chain().focus().unsetHighlight().run()
  }
}

/** 纸张设置（编辑器内可改，保存时与版本一起生效） */
const paper = reactive({
  paperSize: 'A4' as PaperSizeCode,
  paperOrientation: 'PORTRAIT' as PaperOrientationCode,
  marginPreset: 'NORMAL' as PaperMarginCode,
  customWidthMm: undefined as number | undefined,
  customHeightMm: undefined as number | undefined
})
const paperDirty = computed(() => {
  const t = props.template
  return !!t && (paper.paperSize !== t.paperSize
    || paper.paperOrientation !== (t.paperOrientation ?? 'PORTRAIT')
    || paper.marginPreset !== (t.marginPreset ?? 'NORMAL')
    || (paper.customWidthMm ?? undefined) !== (t.customWidthMm ?? undefined)
    || (paper.customHeightMm ?? undefined) !== (t.customHeightMm ?? undefined))
})
const imageInputRef = ref<HTMLInputElement | null>(null)

/** 字段定义（含编辑态 optionsText 便捷字段） */
interface EditableFieldDef extends FieldDef {
  optionsText?: string
}
const fieldDefs = ref<EditableFieldDef[]>([])
/** 编辑器根据正文自动补齐的默认配置，用户修改字段属性后视为已处理。 */
const autoFieldKeys = ref<string[]>([])
/** 内容芯片集与字段定义是否失配（保存前提醒） */
const contentKeys = ref<Set<string>>(new Set())
const hasDefDiff = computed(() => {
  const defKeys = new Set(fieldDefs.value.map(d => d.key))
  if (defKeys.size !== contentKeys.value.size) return true
  for (const k of defKeys) if (!contentKeys.value.has(k)) return true
  return false
})

/**
 * 整页纸宽（mm→px @96dpi；横向取交换后的宽）。白纸 padding 即 PDF 页边距
 * （上 25.4mm=96px / 左右 31.8mm=120px），编辑器与 PDF 顶部/两侧空白同口径。
 */
const paperWidthPx = computed(() => {
  const tableW: Record<PaperSizeCode, number> = { A4: 210, A5: 148, B3: 250, LETTER: 215.9, LEGAL: 215.9, CUSTOM: 0 }
  const tableH: Record<PaperSizeCode, number> = { A4: 297, A5: 210, B3: 353, LETTER: 279.4, LEGAL: 355.6, CUSTOM: 0 }
  let widthMm = paper.paperSize === 'CUSTOM' ? Number(paper.customWidthMm ?? 210) : tableW[paper.paperSize]
  if (paper.paperOrientation === 'LANDSCAPE') {
    widthMm = paper.paperSize === 'CUSTOM' ? Number(paper.customHeightMm ?? 297) : tableH[paper.paperSize]
  }
  // 钳制最小 200px，防窄纸张出现负宽/零宽
  return Math.max(200, Math.round(widthMm * (96 / 25.4)))
})

/** 每页内容高 px（纸高-上下边距，与 @page 分页同源；方向/自定义/边距档联动） */
const pageContentPx = computed(() => {
  const tableH: Record<PaperSizeCode, number> = { A4: 297, A5: 210, B3: 353, LETTER: 279.4, LEGAL: 355.6, CUSTOM: 0 }
  let hMm = paper.paperSize === 'CUSTOM' ? Number(paper.customHeightMm ?? 297) : tableH[paper.paperSize]
  if (paper.paperOrientation === 'LANDSCAPE') {
    const tableW: Record<PaperSizeCode, number> = { A4: 210, A5: 148, B3: 250, LETTER: 215.9, LEGAL: 215.9, CUSTOM: 0 }
    hMm = paper.paperSize === 'CUSTOM' ? Number(paper.customWidthMm ?? 210) : tableW[paper.paperSize]
  }
  const tbPx = marginTbPx.value
  return Math.max(200, Math.round(hMm * (96 / 25.4)) - tbPx * 2)
})

/** 档位→上下边距 px */
const marginTbPx = computed(() => (paper.marginPreset === 'NARROW' ? 48 : 96))

/** 内容实际高（ResizeObserver 跟随输入） */
const contentEl = ref<HTMLElement | null>(null)
const contentHeightPx = ref(0)
let contentObserver: ResizeObserver | null = null
const watchContent = (el: HTMLElement | null) => {
  contentEl.value = el
  contentObserver?.disconnect()
  if (!el) return
  contentObserver = new ResizeObserver(() => {
    contentHeightPx.value = el.offsetHeight
  })
  contentObserver.observe(el)
  contentHeightPx.value = el.offsetHeight
}

/** 参考线序号集合：内容每越过一个"页内容高"画一条（首条=第1页结束线） */
const pageGuides = computed(() => {
  const n = pageContentPx.value
  if (!n || !contentHeightPx.value) return [] as number[]
  const count = Math.floor((contentHeightPx.value - 1) / n)
  return Array.from({ length: Math.max(0, count) }, (_, k) => k + 1)
})

/** 线顶 = 纸上边距 + 第 i 页内容高 */
const guideTopPx = (i: number) => marginTbPx.value + i * pageContentPx.value

/** 档位→页边距 px（mm*96/25.4），与 @page 注入完全同口径 */
const paperPadding = computed(() => {
  const map: Record<PaperMarginCode, string> = {
    NARROW: '48px 48px',
    NORMAL: '96px 120px',
    WIDE: '96px 192px'
  }
  return map[paper.marginPreset] ?? map.NORMAL
})

/** editor DOM 就绪后绑定高度观测 */
const nextTickBoundWatch = () => {
  requestAnimationFrame(() => {
    const el = document.querySelector('.contract-editor-drawer .editor-content') as HTMLElement | null
    watchContent(el)
  })
}

const initEditor = async () => {
  const t = props.template
  const draft = props.initialDraft
  paper.paperSize = t?.paperSize ?? 'A4'
  paper.paperOrientation = t?.paperOrientation ?? 'PORTRAIT'
  paper.marginPreset = t?.marginPreset ?? 'NORMAL'
  paper.customWidthMm = t?.customWidthMm ?? undefined
  paper.customHeightMm = t?.customHeightMm ?? undefined
  if (draft) {
    draftName.value = draft.name
    loadEditor(draft.contentHtml, draft.fieldDefs)
    return
  }
  if (!t?.currentVersionId) {
    loadEditor('', [])
    return
  }
  const version = await templateApi.getVersion(t.currentVersionId)
  if (visible.value && !props.initialDraft && props.template?.id === t.id) {
    loadEditor(version.contentHtml ?? '', version.fieldDefs ?? [])
  }
}

const loadEditor = (content: string, definitions: FieldDef[]) => {
  buildEditor(content)
  autoFieldKeys.value = []
  fieldDefs.value = definitions.map(d => ({ ...d, optionsText: (d.options ?? []).join(',') }))
  syncDefsFromContent()
}

/** 预览确认后成对替换正文与变量，名称、纸张和持久化仍由编辑器原有流程处理。 */
const applyAiDraft = (draft: TemplateDraftPreview) => {
  if (!businessAi.enabled) return
  if (!visible.value || !editor.value || saving.value) return
  loadEditor(draft.contentHtml, draft.fieldDefs)
}

const buildEditor = (content: string) => {
  editor.value?.destroy()
  nextTickBoundWatch()
  editor.value = new Editor({
    content: content || '<h1>合同标题</h1><p>正文段落…</p>',
    extensions: [
      StarterKit,
      Table.configure({ resizable: false }),
      TableRow,
      TableHeader,
      TableCell,
      Image,
      TextAlign.configure({ types: ['heading', 'paragraph'] }),
      TextStyle,
      FontSize,
      Highlight.configure({ multicolor: true }),
      VariableNode
    ],
    onUpdate: () => {
      syncDefsFromContent()
      syncFontSize()
    }
  })
}

/** 从编辑器文档提取芯片 → 合并进字段定义（保留既有属性，新增项给默认值） */
const syncDefsFromContent = () => {
  const ed = editor.value
  if (!ed) return
  const chips = new Map<string, string>()
  ed.state.doc.descendants(node => {
    const key = node.attrs.fieldKey
    // 正文可以重复引用同一变量，右侧配置按首次出现的位置保留一份。
    if (node.type.name === 'variable' && key && !chips.has(key)) {
      chips.set(key, node.attrs.label || key)
    }
    return true
  })
  contentKeys.value = new Set(chips.keys())
  const byKey = new Map(fieldDefs.value.map(d => [d.key, d]))
  autoFieldKeys.value = [...chips.keys()].filter(key => !byKey.has(key) || autoFieldKeys.value.includes(key))
  fieldDefs.value = Array.from(chips, ([key, label]) =>
    byKey.get(key) ?? { key, label, type: 'text', required: false, optionsText: '' })
}

const confirmField = (key: string) => {
  autoFieldKeys.value = autoFieldKeys.value.filter(added => added !== key)
}

/** 保存和检查共用序列化，比较时保留当前编辑稿中的变量属性和下拉选项。 */
const editorSnapshot = (ed: Editor): TemplateReviewSnapshot => ({
  contentHtml: ed.getHTML(),
  fieldDefs: fieldDefs.value.map(d => ({
    key: d.key,
    label: d.label,
    type: d.type,
    required: !!d.required,
    options: d.type === 'select' && d.optionsText
      ? d.optionsText.split(/[,，]/).map(value => value.trim()).filter(Boolean)
      : undefined
  }))
})

const openReview = (kind: 'compare' | 'check') => {
  if (!editor.value || saving.value) return
  reviewSnapshot.value = editorSnapshot(editor.value)
  if (kind === 'compare') compareVisible.value = true
  else checkVisible.value = true
}

const addVariable = () => {
  const key = newVarKey.value.trim()
  const label = newVarLabel.value.trim() || key
  if (!key) {
    ElMessage.warning('请填写变量标识')
    return
  }
  if (!isValidFieldKey(key)) {
    ElMessage.warning('变量标识仅限字母数字下划线')
    return
  }
  if (contentKeys.value.has(key)) {
    ElMessage.warning(`变量「${key}」已在正文中`)
    return
  }
  editor.value?.chain().focus().insertVariable({ fieldKey: key, label }).run()
  newVarKey.value = ''
  newVarLabel.value = ''
}

const triggerImageUpload = () => imageInputRef.value?.click()

const handleImageUpload = async (event: Event) => {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  const currentEditor = editor.value
  if (!file || !currentEditor) return
  if (file.size > 5 * 1024 * 1024) {
    ElMessage.warning('图片不超过 5MB')
    input.value = ''
    return
  }
  const attachment = await uploadAttachment(file, 'contract_template')
  // 起草回填可能在上传期间替换整个文档，图片只插回发起上传的编辑器。
  if (editor.value === currentEditor) currentEditor.chain().focus().setImage({ src: attachment.fileUrl }).run()
  input.value = ''
}

const save = async () => {
  const ed = editor.value
  const t = props.template
  const draft = props.initialDraft
  const name = draftName.value.trim()
  if (!ed || (!t && !draft) || saving.value) return
  if (draft && !name) {
    ElMessage.warning('请填写模板名称')
    return
  }
  if (!ed.getText().trim()) {
    ElMessage.warning('模板内容为空')
    return
  }
  if (hasDefDiff.value) {
    ElMessage.warning('变量字段属性与正文芯片不一致，保存前请先补全右侧面板')
    return
  }
  const custom = paper.paperSize === 'CUSTOM'
  if (custom && (!paper.customWidthMm || !paper.customHeightMm)) {
    ElMessage.warning('自定义纸张须填写宽高（mm）')
    return
  }
  const paperSettings = {
    paperSize: paper.paperSize,
    customWidthMm: custom ? paper.customWidthMm : undefined,
    customHeightMm: custom ? paper.customHeightMm : undefined,
    paperOrientation: paper.paperOrientation,
    marginPreset: paper.marginPreset
  }
  const version = {
    ...editorSnapshot(ed),
    changeLog: changeLog.value || undefined
  }
  saving.value = true
  try {
    if (draft) {
      await templateApi.createWithVersion({ template: { name, categoryId: draft.categoryId, ...paperSettings }, version })
      ElMessage.success('模板已保存为草稿')
    } else if (t) {
      if (paperDirty.value) await templateApi.updatePaper({ id: t.id, ...paperSettings })
      await templateApi.saveVersion(t.id, version)
      ElMessage.success('已保存为新版本')
    }
    visible.value = false
    emit('saved')
  } finally {
    saving.value = false
  }
}

watch(visible, open => {
  if (!open) {
    aiDraftVisible.value = false
    compareVisible.value = false
    checkVisible.value = false
    reviewSnapshot.value = null
    editor.value?.destroy()
    editor.value = null
    contentObserver?.disconnect()
    changeLog.value = ''
  }
})
</script>

<style scoped>
.editor-layout {
  display: flex;
  gap: 12px;
  height: 100%;
  min-height: 0;
}
.editor-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

/* 工具栏：单行不换行，分组完整（窄屏横向滚动），分组间留白替代 divider */
.editor-toolbar {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 6px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-bg-color);
  overflow-x: auto;
  white-space: nowrap;
  flex-shrink: 0;
}
.toolbar-group {
  display: inline-flex;
  gap: 0;
}
.toolbar-group .el-button + .el-button {
  margin-left: 0;
}
.toolbar-group .el-button {
  border-radius: 0;
}
.tb-icon {
  width: 32px;
  padding: 8px 0;
}
.hl-swatch {
  display: inline-block;
  width: 14px;
  height: 14px;
  border: 1px solid var(--el-border-color);
  border-radius: 2px;
  margin-right: 6px;
  vertical-align: -2px;
}
.tb-text {
  min-width: 32px;
  padding: 8px 8px;
}
.tb-mini {
  padding: 8px 6px;
  font-size: 12px;
}
.toolbar-group .el-button:first-child {
  border-radius: 4px 0 0 4px;
}
.toolbar-group .el-button:last-child {
  border-radius: 0 4px 4px 0;
}
.toolbar-group .el-button + .el-button::before {
  content: '';
  position: absolute;
  left: -1px;
  top: 50%;
  transform: translateY(-50%);
  height: 55%;
  border-left: 1px solid var(--el-border-color);
  opacity: 0.6;
}

/* 纸张画布：灰底衬托 + 居中白纸（内容自适应，min-height 兜底） */
.editor-canvas {
  flex: 1;
  min-height: 0;
  overflow: auto;
  background: var(--el-fill-color-light);
  border-radius: 6px;
  padding: 16px;
}
.editor-paper {
  position: relative;
  margin: 0 auto;
  min-height: 100%;
  max-width: none;
  /* 兜底口径，实际由 :style 按档位动态注入 */
  padding: 96px 120px;
  background: var(--el-bg-color);
  border-radius: 4px;
  box-shadow: 0 2px 10px rgb(0 0 0 / 8%);
  box-sizing: border-box;
}
.paper-hint {
  flex-shrink: 0;
  margin-top: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  text-align: center;
}

/* 右侧面板：400px，两卡上下；属性行改两行卡片式（不再一行五件套） */
.editor-side {
  width: 400px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-height: 0;
  overflow-y: auto;
}
.side-card :deep(.el-card__header) {
  padding: 8px 12px;
  font-weight: 600;
}
.side-card :deep(.el-card__body) {
  padding: 10px 12px;
}
.side-card-grow {
  flex: 1;
  min-height: 160px;
  display: flex;
  flex-direction: column;
}
.side-card-grow :deep(.el-card__body) {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
}
.save-actions {
  display: flex;
  gap: 8px;
  margin-top: 10px;
}
.save-btn {
  flex: 1;
}
.side-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}
.var-form {
  display: grid;
  grid-template-columns: 1fr 1fr auto;
  gap: 8px;
}
.paper-card {
  flex-shrink: 0;
}
.paper-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  min-height: 24px;
}
.paper-row + .paper-row {
  margin-top: 8px;
}
.paper-ctl {
  width: 104px;
}
.paper-num {
  width: 112px;
}
.paper-row :deep(.el-input-number.is-controls-right .el-input__inner) {
  padding-left: 6px;
  padding-right: 26px;
  text-align: left;
}
.paper-row :deep(.el-radio-button__inner) {
  padding: 5px 10px;
  font-size: 12px;
}
.paper-x {
  color: var(--el-text-color-secondary);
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
.paper-label-hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
.var-tip {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.6;
  margin-top: 8px;
}

/* 字段属性行：头部（标识+类型+必填）一行，主体（名称+选项）一行 */
.def-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.def-item {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  background: var(--el-bg-color);
}
.def-item-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.def-key {
  max-width: 140px;
  overflow: hidden;
  text-overflow: ellipsis;
  font-family: monospace;
}
.def-item-head .el-checkbox {
  margin-left: auto;
}
.def-item-body {
  display: flex;
  gap: 8px;
}
.def-item-body .el-input:first-child {
  flex: 0 0 132px;
}


/* 编辑器正文基础样式：逐条对齐 PDF BASE_CSS（12pt=16px 口径，所见即所渲染） */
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

@media (max-width: 760px) {
  .editor-layout {
    flex-direction: column;
    overflow-y: auto;
  }
  .editor-main {
    flex: 0 0 min(60dvh, 520px);
    min-height: 340px;
  }
  .editor-side {
    width: auto;
    overflow: visible;
  }
}
</style>

<style>
/* 编辑器抽屉 body 布局：el-drawer 内部节点不带本组件 scope id，:deep 选不中（真机几何验证结论），
   须非 scoped + 自定义类限定 */
.contract-editor-drawer .el-drawer__body {
  padding: 12px 16px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
</style>
