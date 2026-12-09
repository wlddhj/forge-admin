<template>
  <el-dialog v-model="visible" title="版本对比" width="min(1020px, 96vw)" append-to-body destroy-on-close>
    <div class="version-picker">
      <label>
        <span>对比基准</span>
        <el-select v-model="beforeId" aria-label="对比基准" placeholder="选择版本" filterable>
          <el-option v-for="option in options" :key="option.value" :label="option.label"
            :value="option.value" :disabled="option.value === afterId" />
        </el-select>
      </label>
      <label>
        <span>对比目标</span>
        <el-select v-model="afterId" aria-label="对比目标" placeholder="选择版本" filterable>
          <el-option v-for="option in options" :key="option.value" :label="option.label"
            :value="option.value" :disabled="option.value === beforeId" />
        </el-select>
      </label>
      <el-button v-if="loadingVersions || versionError || versions.length < total" :loading="loadingVersions"
        @click="loadVersions">
        {{ versionError ? '重试加载版本' : '加载更多版本' }}
      </el-button>
    </div>
    <el-alert v-if="versionError" title="版本列表加载失败" type="error" :closable="false" show-icon />
    <p v-if="loading" class="compare-note" role="status">正在读取版本内容…</p>
    <el-alert v-else-if="compareError" title="版本内容读取失败" type="error" :closable="false" show-icon>
      <el-button link type="primary" @click="compare">重试对比</el-button>
    </el-alert>
    <div v-else-if="result" class="compare-results">
      <section class="compare-section">
        <div class="compare-heading">
          <h3>条款变化</h3>
          <span v-if="result.clauses.length">新增 {{ counts.added }} · 修改 {{ counts.modified }} · 删除 {{ counts.removed }}</span>
        </div>
        <p class="compare-note">按正文文字和变量标识比较。</p>
        <p v-if="!result.clauses.length" class="compare-note">未发现条款文字变化。</p>
        <div v-else class="change-list">
          <article v-for="(change, index) in result.clauses" :key="index" class="change">
            <header>
              <el-tag size="small" effect="plain" :type="change.type">{{ change.label }}</el-tag>
              <strong>{{ change.section || '正文' }}</strong>
            </header>
            <div class="comparison-columns">
              <div class="comparison-column">
                <span class="column-label">变更前</span>
                <p v-if="change.before !== undefined" class="clause-text">{{ change.parts.prefix }}<mark v-if="change.parts.before" class="removed-text">{{ change.parts.before }}</mark>{{ change.parts.suffix }}</p>
                <p v-else class="compare-note">无此段落</p>
              </div>
              <div class="comparison-column">
                <span class="column-label">变更后</span>
                <p v-if="change.after !== undefined" class="clause-text">{{ change.parts.prefix }}<mark v-if="change.parts.after" class="added-text">{{ change.parts.after }}</mark>{{ change.parts.suffix }}</p>
                <p v-else class="compare-note">已删除</p>
              </div>
            </div>
          </article>
        </div>
      </section>
      <section class="compare-section">
        <div class="compare-heading">
          <h3>变量定义变化</h3>
          <span v-if="result.fields.length">{{ result.fields.length }} 项</span>
        </div>
        <p v-if="!result.fields.length" class="compare-note">未发现变量定义变化。</p>
        <div v-else class="change-list">
          <article v-for="change in result.fields" :key="change.key" class="change">
            <header>
              <el-tag size="small" effect="plain" :type="change.type">{{ change.label }}</el-tag>
              <strong>{{ change.key }}</strong>
            </header>
            <div class="comparison-columns">
              <div class="comparison-column">
                <span class="column-label">变更前</span>
                <p class="clause-text">{{ describeField(change.before) }}</p>
              </div>
              <div class="comparison-column">
                <span class="column-label">变更后</span>
                <p class="clause-text">{{ describeField(change.after) }}</p>
              </div>
            </div>
          </article>
        </div>
      </section>
    </div>
    <p v-else-if="!loadingVersions && !versions.length && !beforeId" class="compare-note">保存首个版本后即可对比历史。</p>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { templateApi } from '@/api/contract/template'
import type { FieldDef, TemplateItem, TemplateVersionItem } from '@/types/contract'
import { changedText, compareClauses, compareFieldDefs } from '../templateReview'
import type { TemplateReviewSnapshot } from '../templateReview'

defineOptions({ name: 'TemplateVersionCompareDialog' })

const props = defineProps<{
  /** 仅使用该模板的历史版本，详情仍走已有模板版本读取权限。 */
  template: TemplateItem
  /** 点击按钮当时的未保存编辑稿。 */
  draft: TemplateReviewSnapshot
}>()
const visible = defineModel<boolean>({ default: false })
const DRAFT = 'draft'
const PAGE_SIZE = 20

const versions = ref<TemplateVersionItem[]>([])
const total = ref(0)
const page = ref(0)
const beforeId = ref('')
const afterId = ref(DRAFT)
const loadingVersions = ref(false)
const versionError = ref(false)
const loading = ref(false)
const compareError = ref(false)
const loadedVersions = new Map<string, TemplateReviewSnapshot>()
let session = 0
let comparison = 0

const makeComparison = (before: TemplateReviewSnapshot, after: TemplateReviewSnapshot) => ({
  clauses: compareClauses(before.contentHtml, after.contentHtml).map(change => ({
    ...change, ...changeState(change), parts: changedText(change.before, change.after)
  })),
  fields: compareFieldDefs(before.fieldDefs, after.fieldDefs).map(change => ({ ...change, ...changeState(change) }))
})
const result = shallowRef<ReturnType<typeof makeComparison> | null>(null)

const options = computed(() => {
  const current = props.template.currentVersionId
  const history = versions.value.map(version => ({
    value: version.id,
    label: `v${version.versionNo}${version.id === current ? '（当前版本）' : ''}`
  }))
  if (current && !history.some(option => option.value === current)) {
    history.unshift({ value: current, label: props.template.currentVersionNo ? `v${props.template.currentVersionNo}（当前版本）` : '当前版本' })
  }
  return [{ value: DRAFT, label: '当前编辑稿（未保存）' }, ...history]
})
const counts = computed(() => {
  const clauses = result.value?.clauses ?? []
  return {
    added: clauses.filter(change => change.type === 'success').length,
    modified: clauses.filter(change => change.type === 'warning').length,
    removed: clauses.filter(change => change.type === 'danger').length
  }
})

async function loadVersions() {
  if (loadingVersions.value) return
  const active = session
  loadingVersions.value = true
  versionError.value = false
  try {
    const data = await templateApi.pageVersions(props.template.id, { pageNum: page.value + 1, pageSize: PAGE_SIZE })
    if (active !== session) return
    const known = new Set(versions.value.map(item => item.id))
    versions.value.push(...data.list.filter(item => !known.has(item.id)))
    total.value = data.total
    page.value++
    if (!beforeId.value && versions.value[0]) beforeId.value = versions.value[0].id
  } catch {
    if (active === session) versionError.value = true
  } finally {
    if (active === session) loadingVersions.value = false
  }
}

async function versionContent(id: string, active: number): Promise<TemplateReviewSnapshot> {
  if (id === DRAFT) return props.draft
  const cached = loadedVersions.get(id)
  if (cached) return cached
  const version = await templateApi.getVersion(id)
  if (version.templateId !== props.template.id) throw new Error('版本不属于当前模板')
  const snapshot = { contentHtml: version.contentHtml ?? '', fieldDefs: version.fieldDefs ?? [] }
  if (active === session) loadedVersions.set(id, snapshot)
  return snapshot
}

async function compare() {
  const current = ++comparison
  const active = session
  const before = beforeId.value
  const after = afterId.value
  result.value = null
  compareError.value = false
  loading.value = !!(visible.value && before && after && before !== after)
  if (!loading.value) return
  try {
    const [baseline, target] = await Promise.all([versionContent(before, active), versionContent(after, active)])
    if (active === session && current === comparison) result.value = makeComparison(baseline, target)
  } catch {
    if (active === session && current === comparison) compareError.value = true
  } finally {
    if (active === session && current === comparison) loading.value = false
  }
}

function changeState(change: { before?: unknown; after?: unknown }) {
  if (change.before === undefined) return { label: '新增', type: 'success' as const }
  if (change.after === undefined) return { label: '删除', type: 'danger' as const }
  return { label: '修改', type: 'warning' as const }
}

function describeField(field?: FieldDef) {
  if (!field) return '无此定义'
  const types: Record<FieldDef['type'], string> = { text: '单行文本', textarea: '多行文本', number: '数字', date: '日期', select: '下拉选择' }
  return [field.label || '未填写名称', types[field.type] ?? field.type, field.required ? '必填' : '选填',
    field.options?.length ? `选项 ${field.options.join('、')}` : ''].filter(Boolean).join(' · ')
}

watch(visible, open => {
  // 弹窗每次打开建立新的读取会话，旧请求不能写回已关闭或重新打开的对比。
  session++
  if (!open) return
  versions.value = []
  total.value = 0
  page.value = 0
  loadingVersions.value = false
  loadedVersions.clear()
  beforeId.value = props.template.currentVersionId ?? ''
  afterId.value = DRAFT
  void loadVersions()
}, { immediate: true })
watch([visible, beforeId, afterId], compare, { immediate: true })
</script>

<style scoped>
.version-picker {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 12px;
  margin-bottom: 16px;
}
.version-picker label {
  display: grid;
  gap: 5px;
  flex: 1 1 190px;
}
.compare-results {
  display: grid;
  gap: 20px;
  max-height: min(60vh, 720px);
  overflow: auto;
}
.compare-heading,
.change header {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 12px;
}
.compare-heading h3 {
  margin: 0;
  color: var(--el-text-color-primary);
  font-size: 15px;
}
.compare-heading span,
.column-label,
.compare-note {
  color: var(--el-text-color-regular);
}
.compare-note {
  margin: 6px 0;
}
.change-list {
  display: grid;
  gap: 10px;
  margin-top: 10px;
}
.change {
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
}
.change strong,
.clause-text {
  overflow-wrap: anywhere;
}
.comparison-columns {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-top: 8px;
}
.comparison-column {
  padding: 8px 10px;
  border-radius: 4px;
  background: var(--el-fill-color-lighter);
}
.clause-text {
  margin: 4px 0 0;
  white-space: pre-wrap;
  line-height: 1.65;
}
.removed-text {
  background: var(--el-color-danger-light-8);
  color: var(--el-color-danger-dark-2);
}
.added-text {
  background: var(--el-color-success-light-8);
  color: var(--el-color-success-dark-2);
}
@media (max-width: 640px) {
  .comparison-columns {
    grid-template-columns: 1fr;
  }
}
</style>
