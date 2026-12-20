<template>
  <el-drawer v-model="visible" :title="runId ? '运行 #' + runId + ' · MCP 调用' : 'MCP 调用记录'"
    :size="compact ? '100%' : '1020px'" append-to-body destroy-on-close>
    <div class="history">
      <form class="filters" @submit.prevent="search">
        <el-select v-model="service" filterable allow-create default-first-option clearable
          placeholder="服务编码" aria-label="服务编码">
          <el-option v-for="code in services" :key="code" :label="code" :value="code" />
        </el-select>
        <el-select v-model="tool" filterable allow-create default-first-option clearable
          placeholder="工具名或调用类型" aria-label="工具名或调用类型">
          <el-option v-for="[key, label] in tools" :key="key" :value="key" :label="label" />
        </el-select>
        <el-select v-model="result" clearable placeholder="调用结果" aria-label="调用结果">
          <el-option v-for="item in results" :key="item.dictValue" :value="item.dictValue" :label="item.dictLabel" />
        </el-select>
        <!-- 双月面板在窄屏无法完整操作，改用两个单日选择器，仍按完整自然日提交。 -->
        <div v-if="isMobile" class="dates">
          <el-date-picker v-model="start" type="date" value-format="YYYY-MM-DD HH:mm:ss" placeholder="开始日期"
            popper-class="mcp-day-picker" :default-time="dayBounds[0]" :editable="false" />
          <el-date-picker v-model="end" type="date" value-format="YYYY-MM-DD HH:mm:ss" placeholder="结束日期"
            popper-class="mcp-day-picker" :default-time="dayBounds[1]" :editable="false" />
        </div>
        <el-date-picker v-else v-model="range" class="dates" type="daterange" value-format="YYYY-MM-DD HH:mm:ss"
          start-placeholder="开始日期" end-placeholder="结束日期" range-separator="至" :default-time="dayBounds" />
        <div class="actions">
          <el-button type="primary" native-type="submit" :loading="loading">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </div>
      </form>
      <vxe-toolbar v-if="!compact" ref="toolbarRef" custom>
        <template #buttons>
          <span class="note">{{ hint }}</span>
        </template>
      </vxe-toolbar>
      <p v-else class="note">{{ hint }}</p>
      <div ref="viewport" v-loading="loading" class="viewport">
        <div v-if="failed" class="failure">
          无法读取调用记录，请核对访问权限。
          <el-button link type="primary" @click="load">重试</el-button>
        </div>
        <template v-else-if="compact">
          <el-empty v-if="!loading && !rows.length" :description="empty" :image-size="56" />
          <article v-for="item in rows" :key="item.id">
            <div class="line">
              <strong>{{ item.serviceCode || '未登记服务' }}</strong>
              <DictValue :dict-type="DICT_TYPE.AI_MCP_RESULT" :value="item.resultCode" />
            </div>
            <div>{{ toolName(item.toolCode) }}<span v-if="item.botIdentityId"> #{{ item.botIdentityId }}</span> <code>{{ item.remoteTool }}</code></div>
            <div class="line">
              <span>{{ formatDateTime(item.createTime, true) }} · {{ duration(item) }}</span>
              <el-button type="primary" link @click="inspect(item)">诊断</el-button>
            </div>
          </article>
        </template>
        <vxe-table v-else id="aiMcpHistoryTable" ref="tableRef" :data="rows" :height="tableHeight"
          :custom-config="{ mode: 'modal' }" :row-config="{ isCurrent: true, isHover: true }"
          :column-config="{ resizable: true }" stripe size="small" border="none" show-overflow="tooltip"
          show-header-overflow="tooltip" :empty-text="empty" @current-change="handleCurrentChange">
          <vxe-column type="seq" title="序号" width="56" align="center" :seq-method="seqMethod" />
          <vxe-column field="createTime" title="调用时间" width="170">
            <template #default="{ row }">{{ formatDateTime(row.createTime, true) }}</template>
          </vxe-column>
          <vxe-column field="serviceCode" title="服务编码" min-width="132" />
          <vxe-column field="toolCode" title="调用类型" width="112">
            <template #default="{ row }">{{ toolName(row.toolCode) }}<span v-if="row.botIdentityId"> #{{ row.botIdentityId }}</span></template>
          </vxe-column>
          <vxe-column field="remoteTool" title="远端工具" min-width="132" />
          <vxe-column field="resultCode" title="调用结果" width="126">
            <template #default="{ row }"><DictValue :dict-type="DICT_TYPE.AI_MCP_RESULT" :value="row.resultCode" /></template>
          </vxe-column>
          <vxe-column field="elapsedMs" title="耗时" width="90" align="right">
            <template #default="{ row }">{{ duration(row) }}</template>
          </vxe-column>
          <vxe-column title="操作" width="70" align="center" fixed="right">
            <template #default="{ row }"><el-button type="primary" link @click.stop="inspect(row)">诊断</el-button></template>
          </vxe-column>
        </vxe-table>
      </div>
      <TablePagination v-if="!failed" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
    </div>
    <McpTraceDrawer v-if="callId && tracing" v-model="tracing" :call-id="callId" :from-run="!!runId" @run="emit('run', $event)" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { useWindowSize } from '@vueuse/core'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { mcpApi, type McpCall, type McpCallQuery, type McpDirectory } from '@/api/ai/mcp'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import { useDict } from '@/composables/useDict'
import { useDrawerTableHeight } from '@/composables/useDrawerTableHeight'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableSeq } from '@/composables/useTableSeq'
import { DICT_TYPE } from '@/constants/dict'
import { useUserStore } from '@/stores/user'
import { formatDateTime } from '@/utils/dateFormat'
import McpTraceDrawer from './McpTraceDrawer.vue'

/** 从 MCP 页看全租户历史，运行详情传入不可移除的 runId。目录只补全筛选项，不代表调用时授权。 */
const props = defineProps<{ runId?: string; directory?: McpDirectory; recent?: McpCall[] }>()
const emit = defineEmits<{ run: [id: string] }>()
const visible = defineModel<boolean>({ required: true })
const user = useUserStore()
const { isMobile } = useResponsive()
const { width } = useWindowSize()
const compact = computed(() => isMobile.value || width.value < 1020)
const { dictData: results } = useDict(DICT_TYPE.AI_MCP_RESULT)
const { dictData: kinds, getDictLabel: toolName } = useDict(DICT_TYPE.AI_MCP_TOOL)
const page = ref(1)
const size = ref(20)
const total = ref(0)
const rows = ref<McpCall[]>([])
const loading = ref(false)
const failed = ref(false)
const service = ref<string>()
const tool = ref<string>()
const result = ref<string>()
const start = ref<string>()
const end = ref<string>()
const range = computed({
  get: () => start.value || end.value ? [start.value || '', end.value || ''] : [],
  set: (dates: string[] | null) => {
    start.value = dates?.[0]
    end.value = dates?.[1]
  }
})
const dayBounds: [Date, Date] = [new Date(2000, 0, 1, 0, 0, 0), new Date(2000, 0, 1, 23, 59, 59)]
const callId = ref<string>()
const tracing = ref(false)
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const viewport = ref<HTMLElement>()
const { tableHeight } = useDrawerTableHeight({ containerRef: viewport })
const { seqMethod } = useTableSeq({ currentPage: page, pageSize: size })
const { clearCurrentRow, handleCurrentChange } = useTableCurrentRow(tableRef, compact)
const hint = computed(() => props.runId
  ? '仅显示本轮已登记的 MCP 调用。审批驳回或登记前被拦截时，请核对运行步骤。'
  : '支持查询已删除的服务。手动输入服务编码或工具名后，按回车确认。')
const empty = computed(() => props.runId ? '未找到本轮匹配的调用记录' : '没有符合条件的调用记录')
const options = computed(() => [...(props.recent ?? []), ...rows.value])
const services = computed(() => {
  const codes = new Set(props.directory?.services.map(item => item.code))
  for (const item of options.value) if (item.serviceCode) codes.add(item.serviceCode)
  return [...codes]
})
const tools = computed(() => {
  const names = new Map(kinds.value.map(item => [String(item.dictValue), item.dictLabel]))
  for (const item of options.value) if (item.remoteTool) names.set(item.remoteTool, item.remoteTool)
  for (const entry of props.directory?.services ?? []) {
    if (!service.value || service.value === entry.code) {
      for (const name of entry.grants) names.set(name, name)
    }
  }
  return names
})
function duration(item: McpCall) {
  return item.elapsedMs == null ? '—' : item.elapsedMs + ' ms'
}
function inspect(item: McpCall) {
  callId.value = item.id
  tracing.value = true
}

// 翻页沿用已经提交的条件，修改筛选但尚未查询时不能混合两页的口径。
let applied: Partial<McpCallQuery> = {}
let request: AbortController | undefined
function search() {
  applied = { serviceCode: service.value?.trim().toUpperCase() || undefined, tool: tool.value?.trim() || undefined,
    resultCode: result.value || undefined, startTime: start.value || undefined, endTime: end.value || undefined }
  page.value = 1
  void load()
}
function reset() {
  service.value = tool.value = result.value = undefined
  range.value = []
  search()
}
async function load() {
  request?.abort()
  clearCurrentRow()
  rows.value = []
  failed.value = false
  loading.value = true
  const current = request = new AbortController()
  try {
    const data = await mcpApi.calls({ ...applied, runId: props.runId, pageNum: page.value, pageSize: size.value }, current.signal)
    if (current.signal.aborted) return
    rows.value = data.list
    total.value = Number(data.total)
  } catch {
    if (!current.signal.aborted) failed.value = true
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
watch([tableRef, toolbarRef], ([table, toolbar]) => {
  if (table && toolbar) table.connect(toolbar)
}, { flush: 'post' })
watch([visible, () => props.runId], () => {
  request?.abort()
  tracing.value = false
  if (visible.value) reset()
}, { immediate: true })
// 切换身份后关闭原租户的历史与诊断，包括从运行详情打开的弹层。
function dismiss() {
  request?.abort()
  tracing.value = false
  rows.value = []
  visible.value = false
}
watch(() => [user.tenantId, user.userInfo?.userId, user.userInfo?.permissions?.join(',')], dismiss, { flush: 'sync' })
onDeactivated(dismiss)
onBeforeUnmount(() => request?.abort())
</script>

<style scoped>
.history { height: 100%; display: flex; flex-direction: column; gap: 12px; }
.filters { display: grid; grid-template-columns: 1fr 1.2fr 1fr 1.7fr auto; align-items: center; gap: 8px; }
.filters :deep(.dates) { width: 100%; min-width: 0; }
.actions, .line { display: flex; align-items: center; }
.line { justify-content: space-between; gap: 10px; }
.note, .line:last-child { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.5; }
.history :deep(.vxe-toolbar) { flex: none; height: auto; padding: 0; background: transparent; }
.viewport { flex: 1; min-height: 180px; overflow: auto; }
article { display: grid; gap: 6px; padding: 12px 0; font-size: 14px; border-bottom: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.failure { color: var(--el-color-danger); }
@media (max-width: 1019px) {
  .filters { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .filters :deep(.dates) { grid-area: 2 / 1 / 3 / -1; }
  .filters > div.dates:not(.el-date-editor) { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; }
  .dates :deep(.el-date-editor) { width: 100%; }
  .actions { justify-content: flex-end; }
  .history :deep(.el-pagination) { justify-content: center; padding: 0; }
}
@media (max-width: 330px) {
  :global(.mcp-day-picker .el-date-picker) { width: calc(100vw - 8px); }
  :global(.mcp-day-picker .el-picker-panel__content) { width: auto; }
}
</style>
