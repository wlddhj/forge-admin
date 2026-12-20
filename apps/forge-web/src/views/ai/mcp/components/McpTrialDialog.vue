<template>
  <el-dialog v-model="visible" class="mcp-trial-dialog" align-center :title="row.name + ' · 试查工具'" :width="isMobile ? '94%' : '620px'"
    append-to-body :close-on-click-modal="false">
    <el-form label-position="top" :disabled="busy" @submit.prevent>
      <el-form-item label="只读工具">
        <el-select v-model="name">
          <el-option v-for="item in tools" :key="item.name" :value="item.name" :label="item.title + ' · ' + item.name" />
        </el-select>
      </el-form-item>
      <p v-if="form?.repository">授权仓库 <strong>{{ form.repository }}</strong></p>
      <p v-if="github && name === 'pull_request_read'">填写 PR 编号，选择要查询的内容。</p>
      <p v-if="github && name === 'list_commits'">留空时查询默认分支。仅查某个 PR 的提交，请使用「拉取请求详情」中的「PR 内提交」。</p>
      <div v-if="form" :key="name" class="fields">
        <el-form-item v-for="{ key, field, label, required } in fields" :key="key" :label="label" :required="required">
          <el-select v-if="field.enum || field.type === 'boolean'" v-model="values[key]" :clearable="!required"
            placeholder="请选择">
            <el-option v-for="option in field.enum || [true, false]" :key="String(option)" :value="option"
              :label="mcpOptionLabel(adapter?.id, key, option)" />
          </el-select>
          <el-select v-else-if="field.type === 'array'" v-model="values[key]" multiple filterable
            :allow-create="!field.items?.enum" default-first-option :multiple-limit="field.maxItems"
            :placeholder="field.items?.enum ? '可多选' : '输入一项后按回车'">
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
      <p v-if="timeError" class="error" role="alert">{{ timeError }}</p>
    </el-form>
    <p>
      <span v-if="row.effectiveTimeoutSeconds">整轮超时 {{ row.effectiveTimeoutSeconds }} 秒。</span>
      试查会访问真实服务并消耗租户调用额度。请勿填写令牌或敏感信息。结果仅在此展示，不会发送给模型。
    </p>
    <div v-if="result" ref="resultArea" class="result" aria-live="polite">
      <strong>{{ result.success ? '查询结果 · 外部数据，仅供参考' : '查询未完成' }}</strong>
      <template v-if="rows.length">
        <ul class="summary">
          <li v-for="(item, index) in rows" :key="index">
            <code>{{ item.id }}</code>
            <span>{{ item.text }}</span>
            <div v-if="item.actions.length" class="actions">
              <el-button v-for="method in item.actions" :key="method" link type="primary"
                @click="fillPull(item.pullNumber, method)">
                {{ method === 'get' ? '填入详情' : '填入 PR 内提交' }}
              </el-button>
            </div>
          </li>
        </ul>
        <details><summary>查看完整返回内容</summary><pre>{{ display }}</pre></details>
      </template>
      <pre v-else>{{ display }}</pre>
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
import { mcpOptionLabel, mcpViewAdapter } from '../adapters'
import { githubCommitTimeError, githubPullActions, githubTrialRows } from '../githubTrial'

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
// 仅使用本地适配器的字段提示，未知服务保留字段原名和契约顺序。
const adapter = computed(() => mcpViewAdapter(props.row))
const github = computed(() => adapter.value?.id === 'github')
const fields = computed(() => {
  const order = adapter.value?.order ?? []
  const entries = Object.entries(form.value?.schema.properties ?? {})
  // 历史快照中的 after 只适用于未开放的评审评论，不适用于 PR 内提交。
  const isPull = github.value && name.value === 'pull_request_read'
  return entries.filter(([key]) => !isPull || key !== 'after').map(([key, field]) => {
    const label = adapter.value?.labels?.[key]
    return {
      key, field, required: !!form.value?.schema.required.includes(key),
      rank: order.includes(key) ? order.indexOf(key) : order.length,
      label: label ? label + ' · ' + key : key
    }
  }).sort((a, b) => Number(b.required) - Number(a.required) || a.rank - b.rank)
})

function placeholder(key: string, required: boolean) {
  return adapter.value?.hints?.[key] ?? (required ? '请输入' : '选填')
}

function numericValue(key: string) {
  const current = values.value[key]
  return typeof current === 'number' ? current : undefined
}
function textValue(key: string) {
  const current = values.value[key]
  return typeof current === 'string' ? current : ''
}

watch([form, name], () => {
  values.value = Object.fromEntries(fields.value.map(({ key, field }) => [
    key, field.type === 'array' ? [] : field.default
  ]))
}, { immediate: true, flush: 'sync' })
watch(values, () => { result.value = undefined }, { deep: true })

/** 空白选填项不外发，显式选择的 false 和 0 必须保留。最终类型和范围由后端复核。 */
const args = computed(() => Object.fromEntries(Object.entries(values.value)
  .filter(([, v]) => v != null && (Array.isArray(v) ? v.length > 0 : String(v).trim() !== ''))))
const timeError = computed(() => github.value && name.value === 'list_commits'
  ? githubCommitTimeError(textValue('since'), textValue('until')) : '')
const ready = computed(() => form.value && !timeError.value
  && form.value.schema.required.every(key => Object.prototype.hasOwnProperty.call(args.value, key)))
const rows = computed(() => {
  if (!github.value || !result.value?.success) return []
  return githubTrialRows(name.value, values.value.method, result.value.message).map(item => ({
    ...item,
    actions: name.value === 'list_pull_requests' && item.pullNumber
      ? githubPullActions(tools.value, form.value?.repository, item.pullNumber) : []
  }))
})

/** 点击仅切换到已授权的详情工具，重置旧参数后回填编号和读取方式，不发起请求。 */
function fillPull(number: number | undefined, method: string) {
  if (busy.value || !github.value || name.value !== 'list_pull_requests' || !number
    || !githubPullActions(tools.value, form.value?.repository, number).includes(method)) return
  name.value = 'pull_request_read'
  values.value.pullNumber = number
  values.value.method = method
}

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
  const submittedForm = form.value
  const input = args.value
  const current = () => !request.signal.aborted && submittedForm === form.value && input === args.value
  try {
    const data = await mcpApi.trial(props.row, name.value, input, request.signal)
    if (current()) result.value = data
  } catch {
    if (current()) result.value = { success: false, message: '请关闭弹窗，核对服务授权与参数后重试。' }
  } finally {
    busy.value = false
  }
}
onBeforeUnmount(() => request.abort())
</script>

<style scoped>
/* 窄屏与结果展开时只滚动内容区，保留标题和操作按钮。 */
:global(.el-dialog.mcp-trial-dialog) { display: flex; flex-direction: column; max-height: calc(100dvh - 32px); }
:global(.mcp-trial-dialog .el-dialog__body) { overflow-y: auto; overscroll-behavior: contain; padding: 0 2px; }
.fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(230px, 100%), 1fr)); column-gap: 16px; }
.fields :deep(.el-input-number) { width: 100%; }
.fields :deep(.el-form-item) { min-width: 0; margin-bottom: 14px; }
p, pre { margin: 0 0 14px; line-height: 1.65; overflow-wrap: anywhere; font-size: 13px; }
p { color: var(--el-text-color-secondary); }
.result { padding: 12px; border-radius: 6px; background: var(--el-fill-color-light); }
.error { color: var(--el-color-danger); }
.summary { list-style: none; padding: 0; margin: 6px 0; max-height: 30vh; overflow: auto; }
.summary li { display: flex; flex-wrap: wrap; align-items: baseline; gap: 6px 10px; padding: 8px 0; }
.summary li + li { border-top: 1px solid var(--el-border-color-lighter); }
.summary span { flex: 1 1 160px; overflow-wrap: anywhere; }
.summary code { color: var(--el-text-color-secondary); }
.actions { margin-left: auto; }
summary { color: var(--el-text-color-secondary); cursor: pointer; font-size: 13px; }
pre { max-height: 30vh; overflow: auto; white-space: pre-wrap; margin: 8px 0 0; }
</style>
