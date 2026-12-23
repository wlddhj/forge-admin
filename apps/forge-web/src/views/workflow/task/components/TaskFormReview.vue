<template>
  <section class="review-panel" aria-label="AI 辅助审核">
    <button class="review-heading" type="button" :aria-expanded="expanded" @click="toggle">
      <el-icon><MagicStick /></el-icon>
      <strong>AI 辅助审核</strong>
      <span>{{ expanded ? '审核建议仅供参考，办理决定由你作出' : '展开核对申请材料，按需使用 AI' }}</span>
      <el-icon><ArrowUp v-if="expanded" /><ArrowDown v-else /></el-icon>
    </button>
    <div v-if="expanded" class="review-body" :aria-busy="busy">
      <div v-if="status === 'loading'" role="status">正在核对申请材料…</div>
      <div v-else-if="error" class="toolbar" role="alert">
        <span class="notice">{{ error }}</span>
        <el-button size="small" @click="inspect">重新加载</el-button>
      </div>
      <template v-else-if="review">
        <div class="toolbar">
          <strong>{{ analysis && !analysis.message ? '审核结果' : '本地检查' }}</strong>
          <span v-if="issueCount" class="notice" role="status">{{ issueCount }} 项待核对</span>
          <el-button text size="small" :disabled="busy" @click="inspect">刷新材料</el-button>
        </div>
        <p v-if="!review.fields.length" class="hint">暂无支持审核的字段，请直接查看原申请。</p>
        <template v-else>
          <p v-if="!issueCount" class="hint">已检查的字段未发现明确缺项或冲突，请结合原申请复核。</p>
          <ReviewEvidence :notes="review.findings" :fields="review.fields" />
          <div v-if="analysis" class="analysis" aria-live="polite">
            <p v-if="analysis.message" class="notice">
              {{ analysis.message }} <span v-if="analysis.runId" class="hint">运行 #{{ analysis.runId }}</span>
            </p>
            <template v-else>
              <ReviewEvidence :notes="analysis.questions" :fields="analysis.fields" ai />
              <div class="toolbar summary-heading">
                <strong>申请摘要</strong>
                <span v-if="analysis.runId" class="hint">运行 #{{ analysis.runId }}</span>
              </div>
              <dl class="summary">
                <template v-for="field in highlights" :key="field.slot">
                  <dt>{{ field.label }}</dt>
                  <dd>{{ field.value }}</dd>
                </template>
              </dl>
            </template>
          </div>
          <div v-if="analysis && !analysis.message && !editing" class="selection toolbar">
            <strong>已分析 {{ selected.length }} 项材料</strong>
            <el-button text type="primary" size="small" :disabled="busy" @click="editing = true">调整范围</el-button>
          </div>
          <div v-else class="selection">
            <div class="toolbar">
              <strong>申请材料</strong>
              <el-checkbox
                v-model="allSelected" class="select-all"
                :indeterminate="selected.length > 0 && !allSelected"
                :disabled="busy || !selectableSlots.length"
              >
                {{ selectableSlots.length > maxFields ? '选满 ' + maxFields + ' 项' : '全选' }}
              </el-checkbox>
              <span v-if="selectableSlots.length" class="hint">已选 {{ selected.length }} / {{ selectableSlots.length }} 项</span>
              <span v-else class="hint">暂无可选字段</span>
            </div>
            <p class="hint">点击「AI 分析」才会发送勾选的字段名和值。请取消勾选敏感信息，附件仅在本地核对。</p>
            <p v-if="selectableSlots.length > maxFields" class="hint">
              每次最多选 {{ maxFields }} 项，默认勾选前 {{ maxFields }} 项。取消勾选后可改选其他字段。
            </p>
            <el-checkbox-group
              v-model="selected" class="field-list" :max="maxFields" :disabled="busy"
              aria-label="发送给模型的字段"
            >
              <el-checkbox
                v-for="field in review.fields" :key="field.slot" :value="field.slot" :disabled="!field.selectable"
              >
                <span class="field-label" :class="{ notice: attention.has(field.slot) }">
                  {{ field.label }}<small v-if="attention.has(field.slot)">待核对</small>
                </span>
                <span class="field-value">{{ field.value || '未填写' }}</span>
              </el-checkbox>
            </el-checkbox-group>
            <div class="toolbar">
              <span class="hint">{{ tooLong ? '已选内容超过 7000 字，请减少字段。' : '分析会产生模型用量。' }}</span>
              <el-button
                type="primary" size="small" plain :loading="status === 'analyzing'"
                :disabled="!selected.length || tooLong || busy || disabled" @click="analyze"
              >
                {{ analysis ? '重新分析' : 'AI 分析' }}
              </el-button>
            </div>
          </div>
          <div v-if="lines.length" class="draft">
            <div class="toolbar">
              <strong>审批意见草稿</strong>
              <span class="hint" :class="{ notice: overLimit }">合并后 {{ merged.length }} / 500 字</span>
            </div>
            <!-- 草稿只取舍完整建议，与发送给模型的材料勾选相互独立。 -->
            <div class="opinion" role="group" aria-label="选择要填入的审批意见">
              <template v-if="lines.length === 1 && !omitted.has(lines[0])">{{ lines[0] }}</template>
              <template v-else>
                <el-checkbox
                  v-for="line in lines" :key="line" :model-value="comment.includes(line) || !omitted.has(line)"
                  :disabled="busy || disabled || comment.includes(line)" @change="toggleLine(line, $event === true)"
                >
                  {{ line }}<small v-if="comment.includes(line)">已填入</small>
                </el-checkbox>
              </template>
            </div>
            <div class="toolbar">
              <span class="hint">{{ adoptionHint }}</span>
              <el-button
                type="primary" size="small" :loading="status === 'checking'"
                :disabled="!canAdopt" @click="adopt"
              >
                {{ comment.trim() ? '追加到审批意见' : '填入审批意见' }}
              </el-button>
            </div>
          </div>
        </template>
      </template>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, MagicStick } from '@element-plus/icons-vue'
import { formReviewApi, type FormReview } from '@/api/workflow/form-review'
import { useUserStore } from '@/stores/user'
import ReviewEvidence from './ReviewEvidence.vue'

/** 仅提供审批意见草稿。任务操作和最终意见仍由外层审批表单负责。 */
const props = defineProps<{ taskId: string; disabled: boolean }>()
const comment = defineModel<string>('comment', { required: true })
const user = useUserStore()
const expanded = ref(false)
const status = ref<'loading' | 'analyzing' | 'checking' | ''>('')
const busy = computed(() => !!status.value)
const local = ref<FormReview | null>(null)
const analysis = ref<FormReview | null>(null)
const review = computed(() => analysis.value ?? local.value)
const issueCount = computed(() => (review.value?.findings.length ?? 0) + (review.value?.questions.length ?? 0))
// 金额差异需要核对申报合计，参与运算的明细不逐项标为异常。
const attention = computed(() => {
  const localSlots = review.value?.findings.flatMap(note => note.calculation ? note.slots.slice(0, 1) : note.slots)
  const questionSlots = review.value?.questions.flatMap(note => note.slots)
  return new Set([...(localSlots ?? []), ...(questionSlots ?? [])])
})
const maxFields = 20
const selected = ref<number[]>([])
const editing = ref(false)
const error = ref('')
let pending: AbortController | undefined

// 只使用服务端允许外发的字段。超过单次上限时，先保留手工勾选，再按表单顺序补满。
const selectableSlots = computed(() => local.value?.fields.filter(field => field.selectable).map(field => field.slot) ?? [])
const allSelected = computed({
  get: () => selected.value.length > 0 && selected.value.length === Math.min(maxFields, selectableSlots.value.length),
  set(checked: boolean) {
    selected.value = checked ? [...new Set([...selected.value, ...selectableSlots.value])].slice(0, maxFields) : []
  }
})

// 单选和批量操作都会改变模型可见范围，不能继续采用上次的追问。
watch(selected, () => { analysis.value = null })

const tooLong = computed(() => (local.value?.fields ?? [])
  .filter(field => selected.value.includes(field.slot))
  .reduce((length, field) => length + field.label.length + field.value.length, 0) > 7000)
const highlights = computed(() => analysis.value?.summarySlots.flatMap(slot =>
  analysis.value?.fields.filter(field => field.slot === slot) ?? []) ?? [])

// 同批材料重新分析时保留已取消的建议。以整句标识，不因 AI 追问增删改变原有选择。
const omitted = ref(new Set<string>())
const lines = computed(() => (review.value?.opinion ?? '').split('\n').filter(Boolean))
function toggleLine(line: string, checked: boolean) {
  if (checked) omitted.value.delete(line)
  else omitted.value.add(line)
}
const addition = computed(() => lines.value.filter(line => !omitted.value.has(line) && !comment.value.includes(line)))
const merged = computed(() => {
  const separator = comment.value && addition.value.length && !comment.value.endsWith('\n') ? '\n' : ''
  return comment.value + separator + addition.value.join('\n')
})
const overLimit = computed(() => merged.value.length > 500)
const canAdopt = computed(() => !busy.value && !props.disabled && addition.value.length > 0 && !overLimit.value)
const adoptionHint = computed(() => {
  if (!addition.value.length) return lines.value.every(line => comment.value.includes(line))
    ? '已填入，可在下方编辑。' : '请勾选需要采用的建议。'
  if (overLimit.value) return '合并后超过 500 字，请减少建议或手动编辑。'
  return '填入后仍可编辑，不会提交任务。'
})

/** 切换身份、关闭或更换待办时立即丢弃结果。即使请求无法取消也不能回写新任务。 */
function reset() {
  pending?.abort()
  pending = undefined
  expanded.value = false
  local.value = null
  analysis.value = null
  omitted.value.clear()
  editing.value = false
  selected.value = []
  error.value = ''
  status.value = ''
}
watch([() => props.taskId, () => user.tenantId, () => user.userInfo?.userId], reset, { flush: 'sync' })
onBeforeUnmount(reset)

function toggle() {
  if (expanded.value) {
    reset()
    return
  }
  expanded.value = true
  inspect()
}

/** 失效或请求失败时隐藏全部旧材料，手写意见与手工办理不受影响。 */
async function run(state: 'loading' | 'analyzing' | 'checking') {
  if (busy.value || !expanded.value) return
  const current = review.value
  const controller = new AbortController()
  pending = controller
  status.value = state
  error.value = ''
  const { signal } = controller
  try {
    if (state === 'loading') {
      omitted.value.clear()
      local.value = null
      analysis.value = null
      selected.value = []
      const result = await formReviewApi.inspect(props.taskId, signal)
      if (signal.aborted) return
      local.value = result
      allSelected.value = true
    } else if (current && state === 'analyzing') {
      analysis.value = null
      const result = await formReviewApi.analyze(props.taskId, current.version, [...selected.value], signal)
      if (signal.aborted) return
      if (result.version !== current.version) throw new Error('申请材料已更新，请重新审核。')
      editing.value = false
      analysis.value = result
    } else if (current && state === 'checking') {
      // 只采用点击时选中的句子。等待期间改写已填入内容，不得重新插入其旧版本。
      const requested = new Set(addition.value)
      const valid = await formReviewApi.check(props.taskId, current.version, signal)
      if (signal.aborted || props.disabled) return
      if (!valid) throw new Error('申请材料或待办归属已变化，请刷新任务。')
      for (const line of addition.value) {
        if (!requested.has(line)) omitted.value.add(line)
      }
      if (addition.value.length && !overLimit.value) comment.value = merged.value
    }
  } catch (reason) {
    if (signal.aborted) return
    local.value = null
    analysis.value = null
    omitted.value.clear()
    selected.value = []
    error.value = reason instanceof Error ? reason.message : '审核暂不可用，请手动核对申请。'
  } finally {
    if (pending === controller) {
      pending = undefined
      status.value = ''
    }
  }
}

function inspect() {
  return run('loading')
}

function analyze() {
  if (!props.disabled && selected.value.length && !tooLong.value) return run('analyzing')
}

function adopt() {
  if (canAdopt.value) return run('checking')
}
</script>

<style scoped lang="scss">
.review-panel {
  margin-bottom: 16px;
  border: 1px solid var(--el-color-primary-light-7);
  border-radius: 8px;
  overflow: hidden;
  font-size: 13px;
  line-height: 1.6;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
  p { margin: 5px 0; }
}
.review-heading, .toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
}
.review-heading {
  width: 100%;
  padding: 12px;
  border: 0;
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  cursor: pointer;
  text-align: left;
  span { flex: 1; }
  .el-icon { font-size: 16px; }
}
.review-heading span, .hint { font-size: 12px; color: var(--el-text-color-secondary); }
.notice { color: var(--el-color-warning-dark-2); }
.review-body { padding: 12px; }
.toolbar {
  flex-wrap: wrap;
  > :last-child { margin-left: auto; }
}
.selection, .draft {
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.select-all { height: auto; margin-right: 0; }
.field-list {
  max-height: 210px;
  overflow-y: auto;
  margin: 6px 0 10px;
  .el-checkbox {
    display: flex;
    align-items: baseline;
    margin-right: 0;
    padding: 6px 2px;
    height: auto;
    white-space: normal;
    line-height: 1.55;
    & + .el-checkbox { border-top: 1px solid var(--el-border-color-extra-light); }
    :deep(.el-checkbox__label) {
      flex: 1;
      display: grid;
      grid-template-columns: minmax(64px, 26%) minmax(0, 1fr);
      gap: 10px;
      font-size: 13px;
      line-height: inherit;
    }
  }
  .field-value { color: var(--el-text-color-regular); white-space: pre-wrap; }
}
small { margin-left: 6px; font-size: 11px; white-space: nowrap; }
.summary-heading { margin-top: 12px; }
.summary {
  display: grid;
  grid-template-columns: minmax(76px, 26%) minmax(0, 1fr);
  gap: 4px 10px;
  margin: 8px 0 10px;
  dt { color: var(--el-text-color-secondary); }
  dd { margin: 0; white-space: pre-wrap; }
}
.opinion {
  margin: 6px 0 10px;
  padding: 8px 10px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  .el-checkbox {
    display: flex;
    align-items: baseline;
    margin: 0;
    height: auto;
    white-space: normal;
    line-height: 1.6;
    & + .el-checkbox { margin-top: 6px; }
    :deep(.el-checkbox__label) { color: var(--el-text-color-regular); font-size: 13px; line-height: inherit; }
    &.is-disabled :deep(.el-checkbox__label) { color: var(--el-text-color-secondary); }
  }
}
@media (max-width: 540px) {
  .review-heading span { display: none; }
  .review-heading .el-icon:last-child { margin-left: auto; }
  .review-body { padding: 10px; }
  .field-list .el-checkbox :deep(.el-checkbox__label) { grid-template-columns: minmax(76px, 35%) minmax(0, 1fr); gap: 6px; }
}
</style>
