<template>
  <section class="assist-panel">
    <button class="assist-heading" type="button" :aria-expanded="expanded" @click="expanded = !expanded">
      <el-icon><MagicStick /></el-icon>
      <strong>AI 辅助填表</strong>
      <span>{{ applied ? '已填入 ' + applied + ' 项，请核对' : '从申请说明提取建议' }}</span>
      <el-icon><ArrowUp v-if="expanded" /><ArrowDown v-else /></el-icon>
    </button>
    <div v-if="expanded" class="assist-body">
      <el-input
        v-model="text" type="textarea" aria-label="申请说明" placeholder="粘贴申请说明，尽量写明名称、数量和具体日期"
        maxlength="2000" show-word-limit :autosize="{ minRows: 3, maxRows: 6 }" :disabled="busy"
      />
      <div class="extract-line">
        <span>说明会发送给模型。请勿填写敏感信息。</span>
        <el-button type="primary" size="small" plain :loading="loading" :disabled="!text.trim() || checking" @click="extract">
          {{ preview ? '重新提取' : '提取建议' }}
        </el-button>
      </div>
      <p v-if="error" role="alert" class="notice">{{ error }}</p>
      <template v-if="preview">
        <div v-if="rows.length" class="selection-line">
          <strong>已选 {{ chosen.length }} / {{ rows.length }} 项</strong>
          <span>勾选并应用才会修改表单</span>
        </div>
        <div v-for="item in rows" :key="item.field.key" class="suggestion">
          <el-checkbox v-model="item.selected" :disabled="checking" :aria-label="'采用' + item.field.label">
            {{ item.field.label }}
          </el-checkbox>
          <div class="field-content">
            <el-select v-if="item.field.type === 'choice'" v-model="item.value" :disabled="checking" :aria-label="item.field.label">
              <el-option v-for="option in item.field.options" :key="option.label" :label="option.label" :value="option.label" />
            </el-select>
            <el-date-picker
              v-else-if="item.field.type === 'date'" v-model="item.value" :disabled="checking"
              type="date" value-format="YYYY-MM-DD" :aria-label="item.field.label" :clearable="false"
            />
            <el-input v-else v-model="item.value" :aria-label="item.field.label" :maxlength="item.field.maxLength" :disabled="checking" />
            <div class="evidence">
              <span v-if="!empty(values[item.field.key])" class="current">
                当前为「{{ currentLabel(item.field) }}」，勾选将替换
              </span>
              <span>原文「{{ item.quote }}」</span>
            </div>
          </div>
        </div>
        <p v-if="preview.message" class="notice" role="status">{{ preview.message }}</p>
        <p v-if="missing.length" class="notice">请补充或核对 {{ missing.join('、') }}</p>
        <p v-if="preview.skipped.length" class="hint">暂不支持 {{ preview.skipped.join('、') }}，请按原表单填写。</p>
        <div class="actions">
          <span v-if="preview.runId">运行 #{{ preview.runId }}</span>
          <el-button size="small" :disabled="checking" @click="discard">放弃建议</el-button>
          <el-button v-if="rows.length" type="primary" size="small" :disabled="!canApply" :loading="checking" @click="apply">
            应用所选（{{ chosen.length }}）
          </el-button>
        </div>
      </template>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, MagicStick } from '@element-plus/icons-vue'
import { formAssistApi, type AssistField, type AssistPreview, type AssistSuggestion } from '@/api/workflow/form-assist'

// 每次打开流程都新建面板。values 是实时控件值，只有回填前的权限校验会提交勾选后的建议值。
const props = defineProps<{
  processId: string
  formVersion: string
  /** 来自查找流程的说明只用于预填输入框，仍须本人点击提取。 */
  initialText?: string
  values: Record<string, unknown>
  fill: (values: Record<string, string | number>) => boolean
}>()
const emit = defineEmits<{ checking: [value: boolean]; pending: [count: number] }>()
const expanded = ref(!!props.initialText)
const text = ref(props.initialText ?? '')
const loading = ref(false)
const checking = ref(false)
const busy = computed(() => loading.value || checking.value)
const error = ref('')
const applied = ref(0)
const preview = ref<AssistPreview>()
const rows = ref<(AssistSuggestion & { selected: boolean })[]>([])
const chosen = computed(() => rows.value.filter(item => item.selected))
watch(() => chosen.value.length, count => emit('pending', count))
const canApply = computed(() => chosen.value.length > 0 && chosen.value.every(item => item.value?.trim()))
const missing = computed(() => (preview.value?.missing ?? [])
  .filter(field => empty(props.values[field.key])).map(field => field.label + (field.required ? '（必填）' : '')))
const controller = new AbortController()

function empty(value: unknown) {
  return value === undefined || value === null || value === ''
}

function currentLabel(field: AssistField) {
  const value = props.values[field.key]
  return field.options.find(option => option.value === value)?.label ?? String(value)
}

// 用户等待期间手填或擦除的字段必须重新勾选，数字 0 是有效的旧值。
watch(() => rows.value.map(item => props.values[item.field.key]), (next, previous) => {
  if (previous.length !== next.length) return
  rows.value.forEach((item, index) => {
    if (!Object.is(next[index], previous[index])) item.selected = false
  })
}, { flush: 'sync' })

function discard() {
  preview.value = undefined
  rows.value = []
  error.value = ''
}
watch(text, discard)
onBeforeUnmount(() => controller.abort())

async function extract() {
  if (busy.value || !text.value.trim()) return
  discard()
  applied.value = 0
  loading.value = true
  const before = { ...props.values }
  try {
    const data = await formAssistApi.suggest(props.processId, props.formVersion, text.value, controller.signal)
    if (controller.signal.aborted) return
    preview.value = data
    rows.value = data.suggestions.map(item => ({
      ...item,
      selected: empty(props.values[item.field.key]) && Object.is(before[item.field.key], props.values[item.field.key])
    }))
  } catch (reason) {
    error.value = reason instanceof Error ? reason.message : '提取失败，请继续手动填写。'
  } finally {
    loading.value = false
  }
}

async function apply() {
  if (!preview.value || busy.value || !canApply.value) return
  const picks = chosen.value
  const values = Object.fromEntries(picks.map(item => [item.field.key, item.value]))
  const before = { ...props.values }
  checking.value = true
  emit('checking', true)
  error.value = ''
  try {
    const data = await formAssistApi.check(props.processId, preview.value.version, values, controller.signal)
    if (controller.signal.aborted) return
    // 校验在途时仍可正常手填。任一所选值发生变化则整批暂停，避免部分回填。
    if (picks.some(item => !item.selected || !Object.is(before[item.field.key], props.values[item.field.key]))) {
      error.value = '表单已修改，请重新核对并勾选。'
      return
    }
    const keys = Object.keys(values)
    if (keys.length !== Object.keys(data).length || keys.some(key => !Object.prototype.hasOwnProperty.call(data, key)) || !props.fill(data)) {
      error.value = '字段已变化，请重新打开流程。'
      return
    }
    applied.value = keys.length
    discard()
    expanded.value = false
  } catch (reason) {
    error.value = reason instanceof Error ? reason.message : '核验失败，已保留手填内容。'
  } finally {
    checking.value = false
    emit('checking', false)
  }
}
</script>

<style scoped lang="scss">
.assist-panel {
  margin-bottom: 16px;
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 8px;
  overflow: hidden;
}
.assist-heading, .selection-line, .extract-line, .actions {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;

  span { color: var(--el-text-color-secondary); font-size: 12px; }
}
.assist-heading {
  width: 100%;
  padding: 12px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  border: 0;
  cursor: pointer;

  span { flex: 1; text-align: left; }
  .el-icon { font-size: 16px; }
}
.assist-body { padding: 12px; }
.extract-line, .selection-line, .actions { margin-top: 10px; justify-content: space-between; }
.selection-line { margin-bottom: 6px; }
.actions {
  justify-content: flex-end;
  span { margin-right: auto; font-variant-numeric: tabular-nums; }
  .el-button + .el-button { margin-left: 0; }
}
.suggestion {
  display: grid;
  grid-template-columns: minmax(90px, 28%) 1fr;
  gap: 10px;
  align-items: start;
  border-top: 1px solid var(--el-border-color-lighter);
  padding: 8px 0;
  overflow-wrap: anywhere;

  .el-checkbox { height: auto; min-height: 32px; margin: 0; white-space: normal; }
  :deep(.el-checkbox__label) { line-height: 1.35; }
  .field-content { min-width: 0; }
  :deep(.el-date-editor.el-input) { width: 100%; }
}
.evidence, .hint, .notice {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  line-height: 1.55;
  margin: 4px 0 0;
}
.evidence { display: flex; gap: 0 10px; flex-wrap: wrap; }
.current, .notice { color: var(--el-color-warning-dark-2); }
@media (max-width: 520px) {
  .suggestion { grid-template-columns: 1fr; gap: 2px; }
  .assist-heading span { text-align: right; }
}
</style>
