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
          <strong>本地检查</strong>
          <span v-if="review.findings.length" class="notice">{{ review.findings.length }} 项待核对</span>
          <el-button text size="small" :disabled="busy" @click="inspect">刷新材料</el-button>
        </div>
        <p v-if="!review.fields.length" class="hint">暂无支持审核的字段，请直接查看原申请。</p>
        <template v-else>
          <p v-if="!review.findings.length" class="hint">已检查的字段未发现明确缺项或冲突，请结合原申请复核。</p>
          <ReviewEvidence :notes="review.findings" :fields="review.fields" />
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
                <span class="field-label">{{ field.label }}</span>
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
          <div v-if="analysis" class="analysis" aria-live="polite">
            <div class="toolbar">
              <strong>{{ analysis.message ? 'AI 分析' : '申请摘要' }}</strong>
              <span v-if="analysis.runId" class="hint">运行 #{{ analysis.runId }}</span>
            </div>
            <p v-if="analysis.message" class="notice">{{ analysis.message }}</p>
            <template v-else>
              <dl class="summary">
                <template v-for="field in highlights" :key="field.slot">
                  <dt>{{ field.label }}</dt>
                  <dd>{{ field.value }}</dd>
                </template>
              </dl>
              <strong>建议追问</strong>
              <ReviewEvidence v-if="analysis.questions.length" :notes="analysis.questions" :fields="analysis.fields" />
              <p v-else class="hint">根据所选材料，暂未提出需澄清的问题。</p>
            </template>
          </div>
          <div v-if="review.opinion" class="draft">
            <strong>建议意见</strong>
            <p class="opinion">{{ review.opinion }}</p>
            <div class="toolbar">
              <span class="hint">{{ adoptionHint }}</span>
              <el-button
                type="primary" size="small" :loading="status === 'checking'"
                :disabled="busy || disabled || duplicate || overLimit" @click="adopt"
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

// 只追加尚未采用的完整句子。先采用本地检查、后生成追问也不会重复插入原提示。
const addition = computed(() => (review.value?.opinion ?? '').split('\n')
  .filter(line => line && !comment.value.includes(line)).join('\n'))
const merged = computed(() => [comment.value, addition.value].filter(Boolean).join('\n'))
const duplicate = computed(() => !addition.value)
const overLimit = computed(() => merged.value.length > 500)
const adoptionHint = computed(() => {
  if (duplicate.value) return '已填入，可在下方编辑。'
  if (overLimit.value) return '合并后超过 500 字，请手动编辑。'
  return '填入后仍可编辑，不会提交任务。'
})

/** 切换身份、关闭或更换待办时立即丢弃结果。即使请求无法取消也不能回写新任务。 */
function reset() {
  pending?.abort()
  pending = undefined
  expanded.value = false
  local.value = null
  analysis.value = null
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
      const valid = await formReviewApi.check(props.taskId, current.version, signal)
      if (signal.aborted || props.disabled) return
      if (!valid) throw new Error('申请材料或待办归属已变化，请刷新任务。')
      // 校验期间仍允许输入，基于此刻的手写内容重新判断长度及重复项。
      if (!duplicate.value && !overLimit.value) comment.value = merged.value
    }
  } catch (reason) {
    if (signal.aborted) return
    local.value = null
    analysis.value = null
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
  if (!props.disabled && !duplicate.value && !overLimit.value) return run('checking')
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
.selection, .analysis, .draft {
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
.summary {
  display: grid;
  grid-template-columns: minmax(76px, 26%) minmax(0, 1fr);
  gap: 4px 10px;
  margin: 8px 0 10px;
  dt { color: var(--el-text-color-secondary); }
  dd { margin: 0; white-space: pre-wrap; }
}
.opinion { white-space: pre-wrap; padding: 8px 10px; background: var(--el-fill-color-light); border-radius: 4px; }
@media (max-width: 540px) {
  .review-heading span { display: none; }
  .review-heading .el-icon:last-child { margin-left: auto; }
  .review-body { padding: 10px; }
  .field-list .el-checkbox :deep(.el-checkbox__label) { grid-template-columns: minmax(76px, 35%) minmax(0, 1fr); gap: 6px; }
}
</style>
