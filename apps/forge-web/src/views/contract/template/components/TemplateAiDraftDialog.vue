<template>
  <el-dialog v-model="visible" :title="preview ? '预览 AI 初稿' : editorTarget ? 'AI 起草正文' : 'AI 起草合同模板'"
    :width="dialogWidth" append-to-body destroy-on-close>
    <el-button-group v-if="!preview" class="draft-navigation">
      <el-button :type="tab === 'form' ? 'primary' : 'default'" :aria-pressed="tab === 'form'" :disabled="generating"
        @click="tab = 'form'">
        起草合同
      </el-button>
      <el-button :type="tab === 'tasks' ? 'primary' : 'default'" :aria-pressed="tab === 'tasks'" :disabled="generating"
        @click="tab = 'tasks'">
        分章任务
      </el-button>
    </el-button-group>
    <template v-if="preview">
      <!-- 正文由服务端用固定标签和转义文本生成，保留变量芯片和签署表格。 -->
      <div class="draft-preview" v-html="preview.contentHtml" />
      <p v-if="!readonlyPreview" class="draft-preview-hint">应用会替换编辑区内的正文和变量。编辑完成后请手动保存。</p>
    </template>
    <AgentTaskList v-else-if="tab === 'tasks' && visible" :query="taskQuery" unit="章" heading="起草记录"
      empty-description="暂无分章任务" result-label="预览初稿" :load-result="loadTaskResult" @result="showTaskPreview" />
    <el-form v-else-if="tab === 'form'" ref="formRef" :model="form" :rules="rules" label-position="top" :disabled="generating">
      <el-form-item v-if="editorTarget" label="当前模板">
        {{ editorTarget.name }}
        <el-tag v-if="'categoryName' in editorTarget && editorTarget.categoryName" class="template-category" type="info">
          {{ editorTarget.categoryName }}
        </el-tag>
      </el-form-item>
      <el-form-item v-else label="合同分类" prop="categoryId">
        <el-tree-select
          v-model="form.categoryId"
          :data="categories"
          :props="{ label: 'categoryName', children: 'children', disabled: 'disabled' }"
          node-key="id"
          check-strictly
          filterable
          default-expand-all
          :loading="loadingCategories"
          placeholder="选择启用的叶子分类"
          class="category-picker"
        />
      </el-form-item>
      <el-form-item label="起草方式">
        <el-radio-group v-model="form.mode">
          <el-radio-button value="quick">快速起草</el-radio-button>
          <el-radio-button value="long">分章起草</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="form.mode === 'long'" label="章节数" prop="chapterCount">
        <el-input-number v-model="form.chapterCount" :min="4" :max="10" :step="1" step-strictly />
        <span class="chapter-hint">提交后可关闭弹窗，在分章任务中查看进度</span>
      </el-form-item>
      <el-form-item label="起草需求" prop="requirements">
        <el-input
          v-model="form.requirements"
          type="textarea"
          :rows="5"
          maxlength="1500"
          show-word-limit
          placeholder="例如：办公用品采购合同，包含交付、验收、付款和违约条款，金额和交付日期设为变量。"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">{{ readonlyPreview || tab === 'tasks' ? '关闭' : '取消' }}</el-button>
      <template v-if="preview && !readonlyPreview">
        <el-button @click="preview = null">{{ tab === 'tasks' ? '返回任务' : '返回修改需求' }}</el-button>
        <el-button type="primary" @click="applyPreview">应用到编辑器</el-button>
      </template>
      <el-button v-else-if="!readonlyPreview && tab === 'form'" type="primary" :loading="generating" :disabled="loadingCategories" @click="generate">
        {{ form.mode === 'long' ? '提交后台任务' : '生成初稿' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { agentTaskApi, type AgentTask, type AgentTaskQuery } from '@/api/ai/agentTask'
import { categoryApi } from '@/api/contract/category'
import { templateApi } from '@/api/contract/template'
import AgentTaskList from '@/components/ai/AgentTaskList.vue'
import type { CategoryNode, EditableTemplateDraft, TemplateDraftPreview, TemplateItem } from '@/types/contract'

defineOptions({ name: 'TemplateAiDraftDialog' })

const visible = defineModel<boolean>({ default: false })
const props = defineProps<{
  /** 从任务中心查看指定初稿时不加载分类、不允许应用到编辑器。 */
  readonlyPreview?: TemplateDraftPreview
  /** 编辑器内沿用当前模板分类。已保存模板通过 ID 定位，未保存草稿使用其已有分类。 */
  editorTarget?: Pick<TemplateItem, 'id' | 'name' | 'categoryName'> | Pick<EditableTemplateDraft, 'categoryId' | 'name'>
}>()
/** 列表入口生成新草稿。编辑器入口由用户确认后回填正文和变量。 */
const emit = defineEmits<{
  draftReady: [draft: EditableTemplateDraft]
  applyDraft: [draft: TemplateDraftPreview]
}>()
const form = reactive({ categoryId: '', requirements: '', mode: 'quick', chapterCount: 6 })
const formRef = ref<FormInstance>()
const categories = ref<CategoryNode[]>([])
const loadingCategories = ref(false)
const generating = ref(false)
const preview = ref<TemplateDraftPreview | null>(null)
const tab = ref<'form' | 'tasks'>('form')
/** 分章任务和正文预览使用较宽的版面，起草表单沿用原来的宽度。 */
const dialogWidth = computed(() => preview.value || tab.value === 'tasks' ? 'min(760px, 94vw)' : 'min(560px, 92vw)')
const taskQuery = computed<AgentTaskQuery>(() => {
  const target = props.editorTarget
  return {
    type: 'contract-template-long-draft',
    scope: target && 'id' in target ? `template:${target.id}` : 'new',
    subject: target && 'categoryId' in target ? target.categoryId : undefined
  }
})
const loadTaskResult = agentTaskApi.result<TemplateDraftPreview>
let opening = 0

const rules: FormRules = {
  categoryId: [{ required: true, message: '请选择合同分类', trigger: 'change' }],
  requirements: [{ required: true, whitespace: true, message: '请填写起草需求', trigger: 'blur' }],
  chapterCount: [{ required: true, type: 'integer', min: 4, max: 10, message: '章节数须为 4 至 10 的整数', trigger: 'change' }]
}

const selectableTree = (nodes: CategoryNode[]): CategoryNode[] => nodes.map(node => ({
  ...node,
  disabled: !node.leaf || node.status !== 1,
  children: node.children && selectableTree(node.children)
}))

watch(visible, async (open) => {
  const session = ++opening
  if (!open) return
  if (props.readonlyPreview) {
    preview.value = props.readonlyPreview
    return
  }
  const target = props.editorTarget
  Object.assign(form, { categoryId: target && 'categoryId' in target ? target.categoryId : '', requirements: '', mode: 'quick', chapterCount: 6 })
  preview.value = null
  generating.value = false
  categories.value = []
  loadingCategories.value = false
  if (target) return
  loadingCategories.value = true
  try {
    const tree = await categoryApi.treeAll()
    if (session === opening) categories.value = selectableTree(tree)
  } finally {
    if (session === opening) loadingCategories.value = false
  }
}, { immediate: true })

onBeforeUnmount(() => { opening++ })

const showPreview = (draft: TemplateDraftPreview, categoryId: string) => {
  if (props.editorTarget) {
    preview.value = draft
  } else {
    visible.value = false
    emit('draftReady', { ...draft, categoryId })
  }
}

/** 共用任务接口的对象键是提交时的合同分类 ID。 */
const showTaskPreview = (draft: TemplateDraftPreview, task: AgentTask) => showPreview(draft, task.subject)

const generate = async () => {
  if (!formRef.value || generating.value) return
  const session = opening
  if (!(await formRef.value.validate().catch(() => false)) || !visible.value || session !== opening || generating.value) return
  const target = props.editorTarget
  const { categoryId } = form
  const requirements = form.requirements.trim()
  generating.value = true
  try {
    if (form.mode === 'long') {
      const source = target && 'id' in target ? { templateId: target.id } : { categoryId }
      await templateApi.submitLongDraftTask({ ...source, chapterCount: form.chapterCount, requirements })
      // 提交成功只打开进度列表，读取并应用初稿仍由用户决定。
      if (visible.value && session === opening) tab.value = 'tasks'
      return
    }
    const result = target && 'id' in target
      ? await templateApi.generateEditorDraft(target.id, { requirements })
      : await templateApi.generateDraft({ categoryId, requirements })
    // 生成可能跨越一次弹窗关闭，忽略上一轮返回，避免打开错误的草稿。
    if (!visible.value || session !== opening) return
    if (result.status !== 'SUCCEEDED' || !result.draft) {
      const message = result.status === 'INVALID_OUTPUT' ? '模板内容或变量校验失败，请重试' : '模板初稿暂未生成，请重试'
      ElMessage.warning(result.runId ? `${message}（运行 #${result.runId}）` : message)
      return
    }
    showPreview(result.draft, categoryId)
  } finally {
    if (session === opening) generating.value = false
  }
}

const applyPreview = () => {
  if (!preview.value) return
  visible.value = false
  emit('applyDraft', preview.value)
}
</script>

<style scoped>
.category-picker {
  width: 100%;
}
.template-category {
  margin-left: 8px;
}
.chapter-hint {
  margin-left: 8px;
  color: var(--el-text-color-secondary);
}
.draft-navigation {
  margin-bottom: 14px;
}
.draft-preview {
  max-height: 55vh;
  overflow: auto;
  padding: 12px 18px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);
  line-height: 1.65;
  overflow-wrap: anywhere;
}
.draft-preview :deep(table) {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
}
.draft-preview :deep(:is(th, td)) {
  padding: 4px 8px;
  border: 1px solid var(--el-border-color);
  text-align: left;
  vertical-align: top;
}
.draft-preview :deep(td p:empty) {
  min-height: 1em;
}
.draft-preview :deep(.ct-var) {
  padding: 1px 4px;
  border-radius: var(--el-border-radius-small);
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.draft-preview-hint {
  margin: 10px 0 0;
  color: var(--el-text-color-secondary);
}
</style>
