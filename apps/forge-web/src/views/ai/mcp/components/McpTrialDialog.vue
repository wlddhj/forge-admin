<template>
  <el-dialog v-model="visible" :title="row.name + ' · 试查工具'" :width="isMobile ? '94%' : '620px'"
    append-to-body :close-on-click-modal="false">
    <el-form label-position="top" :disabled="busy" @submit.prevent>
      <el-form-item label="只读工具">
        <el-select v-model="name" :teleported="false">
          <el-option v-for="item in tools" :key="item.name" :value="item.name" :label="item.title + ' · ' + item.name" />
        </el-select>
      </el-form-item>
      <p v-if="form?.repository">授权仓库 <strong>{{ form.repository }}</strong></p>
      <div v-if="form" :key="name" class="fields">
        <el-form-item v-for="{ key, field, label, required } in fields" :key="key" :label="label" :required="required">
          <el-select v-if="field.enum || field.type === 'boolean'" v-model="values[key]" :clearable="!required"
            :teleported="false" placeholder="请选择">
            <el-option v-for="option in field.enum || [true, false]" :key="String(option)" :value="option"
              :label="String(option)" />
          </el-select>
          <el-select v-else-if="field.type === 'array'" v-model="values[key]" multiple filterable
            :allow-create="!field.items?.enum" default-first-option :multiple-limit="field.maxItems"
            :teleported="false" :placeholder="field.items?.enum ? '可多选' : '输入一项后按回车'">
            <el-option v-for="option in field.items?.enum" :key="option" :value="option" :label="option" />
          </el-select>
          <el-input-number v-else-if="field.type === 'integer' || field.type === 'number'"
            :model-value="numericValue(key)" :min="field.minimum" :max="field.maximum"
            :precision="field.type === 'integer' ? 0 : undefined" controls-position="right"
            :placeholder="required ? '请输入数字' : '选填'" @update:model-value="value => values[key] = value" />
          <el-input v-else :model-value="textValue(key)" clearable
            :maxlength="field.maxLength" :placeholder="placeholder(key, required)"
            @update:model-value="value => values[key] = value" />
        </el-form-item>
      </div>
    </el-form>
    <p>
      <span v-if="row.effectiveTimeoutSeconds">整轮超时 {{ row.effectiveTimeoutSeconds }} 秒。</span>
      试查会访问真实服务并消耗租户调用额度。请勿填写令牌或敏感信息。结果仅在此展示，不会发送给模型。
    </p>
    <div v-if="result" ref="resultArea" class="result" aria-live="polite">
      <strong>{{ result.success ? '查询结果 · 外部数据，仅供参考' : '查询未完成' }}</strong>
      <pre>{{ display }}</pre>
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button type="primary" :loading="busy" :disabled="!ready" @click="run">开始试查</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { mcpApi, type McpOutcome, type McpService } from '@/api/ai/mcp'
import { useResponsive } from '@/composables/useResponsive'
import { hasPermission } from '@/directives/permission'

/** 只使用已授权的服务快照。切换工具清空参数，关闭、撤权或换租户时取消未完成的查询。 */
const props = defineProps<{ modelValue: boolean; row: McpService }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; refresh: [] }>()
const visible = computed({
  get: () => props.modelValue,
  set(value: boolean) {
    emit('update:modelValue', value)
    if (!value && submitted) emit('refresh')
  }
})
const { isMobile } = useResponsive()
const tools = computed(() => props.row.tools.filter(tool => tool.form && !tool.reason && props.row.grants.includes(tool.name)))
const name = ref(tools.value[0]?.name)
const form = computed(() => tools.value.find(item => item.name === name.value)?.form)
const values = ref<Record<string, string | number | boolean | string[] | undefined>>({})
const busy = ref(false)
const result = ref<McpOutcome>()
const resultArea = ref<HTMLElement>()
const request = new AbortController()
let submitted = false
const labels: Record<string, string> = {
  method: '读取内容', issue_number: 'Issue 编号', pullNumber: '拉取请求编号', state: '状态', labels: '标签',
  orderBy: '排序字段', direction: '顺序', perPage: '每页数量（最多 20）', page: '页码', after: '下一页游标',
  since: '起始时间', until: '截止时间', sha: '分支或提交', author: '提交人', path: '文件路径',
  base: '目标分支', head: '来源分支', sort: '排序'
}
// 必填项和常用筛选靠前，避免用户进入列表查询时先遇到难以填写的下一页游标。
const order = ['issue_number', 'pullNumber', 'method', 'state', 'perPage', 'labels', 'sha', 'author', 'path']
const fields = computed(() => Object.entries(form.value?.schema.properties ?? {}).map(([key, field]) => ({
  key, field, required: !!form.value?.schema.required.includes(key),
  rank: form.value?.github && order.includes(key) ? order.indexOf(key) : order.length,
  label: form.value?.github && labels[key] ? labels[key] + ' · ' + key : key
})).sort((a, b) => Number(b.required) - Number(a.required) || a.rank - b.rank))

function placeholder(key: string, required: boolean) {
  if (form.value?.github && key === 'after') return '首次查询留空，翻页时填 endCursor'
  if (form.value?.github && ['since', 'until'].includes(key)) return '例如 2026-01-01T00:00:00Z'
  return required ? '请输入' : '选填'
}

function numericValue(key: string) {
  const current = values.value[key]
  return typeof current === 'number' ? current : undefined
}
function textValue(key: string) {
  const current = values.value[key]
  return typeof current === 'string' ? current : ''
}

watch(form, () => {
  values.value = Object.fromEntries(fields.value.map(({ key, field }) => [
    key, field.type === 'array' ? [] : field.default
  ]))
}, { immediate: true })
watch(values, () => { result.value = undefined }, { deep: true })

/** 空白选填项不外发，显式选择的 false 和 0 必须保留。最终类型和范围由后端复核。 */
const args = computed(() => Object.fromEntries(Object.entries(values.value)
  .filter(([, v]) => v != null && (Array.isArray(v) ? v.length > 0 : String(v).trim() !== ''))))
const ready = computed(() => form.value && form.value.schema.required.every(key => Object.prototype.hasOwnProperty.call(args.value, key)))
const display = computed(() => {
  const text = result.value?.message || ''
  try { return JSON.stringify(JSON.parse(text), null, 2) } catch { return text }
})

watch(result, data => {
  if (data) resultArea.value?.scrollIntoView?.({ block: 'nearest' })
}, { flush: 'post' })

async function run() {
  if (!ready.value || !name.value || busy.value || !hasPermission('ai:mcp:debug')) return
  busy.value = true
  submitted = true
  result.value = undefined
  try {
    const data = await mcpApi.trial(props.row, name.value, args.value, request.signal)
    if (!request.signal.aborted) result.value = data
  } catch {
    if (!request.signal.aborted) result.value = { success: false, message: '请关闭弹窗，核对服务授权与参数后重试。' }
  } finally {
    busy.value = false
  }
}
onBeforeUnmount(() => request.abort())
</script>

<style scoped>
.fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(230px, 100%), 1fr)); column-gap: 16px; }
.fields :deep(.el-input-number) { width: 100%; }
.fields :deep(.el-form-item) { min-width: 0; }
p, pre { margin: 0 0 14px; line-height: 1.65; overflow-wrap: anywhere; font-size: 13px; }
p { color: var(--el-text-color-secondary); }
.result { padding: 12px; border-radius: 6px; background: var(--el-fill-color-light); }
pre { max-height: 30vh; overflow: auto; white-space: pre-wrap; margin: 8px 0 0; }
</style>
