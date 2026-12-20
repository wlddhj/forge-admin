<template>
  <section ref="panel" class="mcp-calls" aria-label="最近调用">
    <vxe-toolbar ref="toolbarRef" :custom="!compact && !!calls.length">
      <template #buttons>
        <div class="bar">
          <div class="heading">
            <el-icon :size="17" aria-hidden="true"><Clock /></el-icon>
            <strong>最近调用</strong>
            <span v-if="calls.length" aria-live="polite" class="total">
              {{ service || result ? '匹配 ' + rows.length + ' / ' + calls.length : '本租户最近 ' + calls.length }} 条
            </span>
            <el-popover trigger="click" placement="bottom-start" :width="280" title="调用限制">
              <template #reference>
                <el-button text circle :icon="QuestionFilled" aria-label="查看调用限制" />
              </template>
              本租户的测试与查询共享每 60 秒 {{ profile.perMinute }} 次额度。各服务单独设置超时。
              普通服务响应合计最多 {{ profile.maxBytes / 1024 }} KiB，{{ mcpResponseLimits }}。
            </el-popover>
          </div>
          <div class="filters">
            <el-select v-if="services.size > 1" v-model="service" clearable placeholder="全部服务" aria-label="筛选调用服务">
              <el-option v-for="[key, name] in services" :key="key" :value="key" :label="name" :title="key" />
            </el-select>
            <el-select v-if="results.size > 1" v-model="result" clearable placeholder="全部结果" aria-label="筛选调用结果">
              <el-option v-for="[key, count] in results" :key="key" :value="key" :label="resultName(key)" :disabled="!count">
                <span>{{ resultName(key) }}</span><span class="option-count">{{ count }}</span>
              </el-option>
            </el-select>
            <el-button plain type="primary" @click="history = true">全部记录</el-button>
          </div>
        </div>
      </template>
    </vxe-toolbar>

    <el-empty v-if="!calls.length" description="暂无真实调用记录" :image-size="64" />
    <!-- 窄屏保留时间、工具和完整的超时说明，避免在手机上横向滚动。 -->
    <template v-else-if="compact">
      <ul v-if="rows.length" class="records">
        <li v-for="call in rows" :key="call.index">
          <div class="pair">
            <strong :title="call.serviceCode || undefined">{{ call.serviceName }}</strong>
            <DictValue :dict-type="DICT_TYPE.AI_MCP_RESULT" :value="call.resultCode" />
          </div>
          <div class="method" :title="call.toolCode">
            {{ toolName(call.toolCode) }}<span v-if="call.botIdentityId"> #{{ call.botIdentityId }}</span> <code v-if="call.remoteTool">{{ call.remoteTool }}</code>
          </div>
          <p v-if="call.timeoutDetail" class="timeout">{{ call.timeoutDetail }}</p>
          <div class="pair meta">
            <time>{{ formatDateTime(call.createTime, true) }}</time>
            <span>{{ call.duration }}</span>
            <el-button v-if="call.id" type="primary" link @click="inspect(call.id)">诊断</el-button>
          </div>
        </li>
      </ul>
      <el-empty v-else description="没有符合筛选条件的调用" :image-size="52" />
    </template>
    <!-- spec-guard-disable-r4 接口仅提供最近 20 次调用，按原顺序就地筛选，不做分页。
         结果列需按超时说明自然增高，仅对单行列启用溢出提示。 -->
    <vxe-table v-else id="aiMcpCallTable" ref="tableRef" :data="rows" :height="tableHeight"
      :custom-config="{ mode: 'modal' }" :row-config="{ isCurrent: true, isHover: true }"
      :column-config="{ resizable: true }" border="none" stripe size="small"
      :scroll-x="{ enabled: false }" :scroll-y="{ enabled: false }"
      :show-overflow="false" show-header-overflow="tooltip" empty-text="没有符合筛选条件的调用"
      @current-change="handleCurrentChange">
      <vxe-column type="seq" title="序号" width="58" align="center" :seq-method="seqMethod" />
      <vxe-column field="createTime" title="调用时间" width="174" show-overflow="tooltip">
        <template #default="{ row }"><time>{{ formatDateTime(row.createTime, true) }}</time></template>
      </vxe-column>
      <vxe-column field="serviceCode" title="服务" min-width="126" show-overflow="tooltip">
        <template #default="{ row }">
          <span :title="row.serviceCode || undefined">{{ row.serviceName }}</span>
          <code v-if="row.serviceCode && row.serviceName !== row.serviceCode" class="service-code">{{ row.serviceCode }}</code>
        </template>
      </vxe-column>
      <vxe-column field="toolCode" title="调用类型" width="134" show-overflow="tooltip">
        <template #default="{ row }"><span :title="row.toolCode">{{ toolName(row.toolCode) }}</span><span v-if="row.botIdentityId"> #{{ row.botIdentityId }}</span></template>
      </vxe-column>
      <vxe-column v-if="hasRemoteTool" field="remoteTool" title="远端工具" min-width="130" show-overflow="tooltip">
        <template #default="{ row }">
          <template v-if="row.remoteTool">
            <span v-if="row.remoteTitle" class="tool-title">{{ row.remoteTitle }}</span>
            <code>{{ row.remoteTool }}</code>
          </template>
          <span v-else class="meta">—</span>
        </template>
      </vxe-column>
      <vxe-column field="resultCode" title="调用结果" min-width="132">
        <template #default="{ row }">
          <div class="result">
            <DictValue :dict-type="DICT_TYPE.AI_MCP_RESULT" :value="row.resultCode" />
            <span v-if="row.timeoutDetail" class="timeout">{{ row.timeoutDetail }}</span>
          </div>
        </template>
      </vxe-column>
      <vxe-column field="elapsedMs" title="耗时" width="176" align="right">
        <template #header>
          <el-tooltip content="横条以本批记录中最长的耗时为基准，筛选不改变比例。" placement="top">
            <span class="duration-title">耗时 <el-icon><InfoFilled /></el-icon></span>
          </el-tooltip>
        </template>
        <template #default="{ row }">
          <span class="duration">
            <span v-if="row.elapsedMs != null" class="track" aria-hidden="true">
              <span :style="{ width: row.elapsedMs / longest * 100 + '%' }" />
            </span>
            <span>{{ row.duration }}</span>
          </span>
        </template>
      </vxe-column>
      <vxe-column v-if="calls.some(row => row.id)" title="操作" width="68" align="center" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.id" type="primary" link @click.stop="inspect(row.id)">诊断</el-button>
        </template>
      </vxe-column>
    </vxe-table>
    <McpHistoryDrawer v-if="history" v-model="history" :directory="directory" :recent="profile.calls" @run="openRun" />
    <McpTraceDrawer v-if="tracing && callId" v-model="tracing" :call-id="callId" @run="openRun" />
    <RunDetailDrawer v-if="runMounted" ref="runDrawer" />
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { Clock, InfoFilled, QuestionFilled } from '@element-plus/icons-vue'
import { useElementSize } from '@vueuse/core'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import type { McpDirectory, McpProfile } from '@/api/ai/mcp'
import DictValue from '@/components/DictValue.vue'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import RunDetailDrawer from '@/views/ai/agent/run/components/RunDetailDrawer.vue'
import { mcpResponseLimits } from '../adapters'
import McpHistoryDrawer from './McpHistoryDrawer.vue'
import McpTraceDrawer from './McpTraceDrawer.vue'

/** 仅展示父页当前租户的调用快照。目录用于补充显示名称，历史服务已删除时仍展示原编码。 */
const props = defineProps<{ profile: McpProfile; directory?: McpDirectory }>()
const { getDictLabel: toolName } = useDict(DICT_TYPE.AI_MCP_TOOL)
const { getDictLabel: resultName } = useDict(DICT_TYPE.AI_MCP_RESULT)
const history = ref(false)
const tracing = ref(false)
const callId = ref<string>()
const runMounted = ref(false)
const runDrawer = ref<InstanceType<typeof RunDetailDrawer>>()
function inspect(id: string) {
  callId.value = id
  tracing.value = true
}
// 只有服务端确认可见时才会收到运行编号。原运行抽屉按编号再查一次，绝不使用审计摘要代替运行授权。
async function openRun(id: string) {
  runMounted.value = true
  await nextTick()
  await runDrawer.value?.open(id)
}

const service = ref<string>()
const result = ref<string>()
const panel = ref<HTMLElement>()
const { width } = useElementSize(panel)
const { isMobile } = useResponsive()
// 侧栏展开或分屏时用面板实际宽度判断，放不下所有列时改为分行展示。
const compact = computed(() => isMobile.value || (width.value > 0 && width.value < 940))
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const { tableHeight } = useTableHeight({ hasPagination: false, tableSelector: '.mcp-calls .vxe-table' })
const { seqMethod } = useTableSeq({ currentPage: ref(1), pageSize: ref(20) })
const { clearCurrentRow, handleCurrentChange } = useTableCurrentRow(tableRef, compact)

// 以调用时的服务编码区分同名服务。耗时为毫秒，待确认记录尚无耗时，0 毫秒是有效值。
const calls = computed(() => {
  const directory = new Map(props.directory?.services.map(item => [item.code, item]))
  return props.profile.calls.map((call, index) => {
    const serviceKey = call.serviceCode || '未登记服务'
    const current = directory.get(serviceKey)
    const tool = current?.tools.find(item => item.name === call.remoteTool && !item.reason)
    return {
      ...call, index, serviceKey, serviceName: current?.name || serviceKey,
      remoteTitle: tool && tool.name !== tool.title ? tool.title : undefined,
      duration: call.elapsedMs == null ? '—' : call.elapsedMs + ' ms'
    }
  })
})
const services = computed(() => {
  const names = new Map(calls.value.map(call => [call.serviceKey, call.serviceName]))
  const labels = [...names.values()]
  for (const [key, name] of names) {
    if (labels.indexOf(name) !== labels.lastIndexOf(name)) names.set(key, name + ' · ' + key)
  }
  return names
})
const serviceCalls = computed(() => calls.value.filter(call => !service.value || call.serviceKey === service.value))
// 数量随服务联动。保留零次的选项，切换服务后仍能看见并清除之前选中的结果。
const results = computed(() => {
  const counts = new Map<string, number>(calls.value.map(call => [call.resultCode, 0]))
  for (const { resultCode } of serviceCalls.value) counts.set(resultCode, (counts.get(resultCode) || 0) + 1)
  return counts
})
const hasRemoteTool = computed(() => calls.value.some(call => call.remoteTool))
const longest = computed(() => Math.max(1, ...calls.value.map(call => call.elapsedMs ?? 0)))
const rows = computed(() => serviceCalls.value.filter(call => !result.value || call.resultCode === result.value))

watch(rows, clearCurrentRow)
watch([tableRef, toolbarRef], ([table, toolbar]) => {
  if (table && toolbar) table.connect(toolbar)
}, { flush: 'post' })
</script>

<style scoped>
.mcp-calls {
  padding: 12px 18px 16px;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-light);
  border-radius: 8px;
  container-type: inline-size;
}
.mcp-calls :deep(.vxe-toolbar) { padding: 0 0 12px; height: auto; background: transparent; }
.mcp-calls :deep(.vxe-buttons--wrapper) { min-width: 0; }
.mcp-calls :deep(.vxe-tools--operate:not(:empty)) { margin-left: 10px; }
.bar, .heading, .filters, .pair, .method, .result, .duration-title, .duration { display: flex; align-items: center; }
.bar, .pair { justify-content: space-between; gap: 12px; }
.bar { width: 100%; }
.heading, .filters, .method { gap: 10px; }
.heading { font-size: 14px; color: var(--el-text-color-primary); }
.heading > .el-icon { color: var(--el-color-primary); }
.heading .el-button { color: var(--el-text-color-secondary); margin-left: -8px; }
.total, .meta, .option-count { color: var(--el-text-color-secondary); font-size: 13px; }
.filters .el-select { width: 154px; }
.option-count { float: right; margin-left: 16px; }
.mcp-calls :deep(.vxe-table) {
  --vxe-ui-table-header-background-color: var(--el-fill-color-light);
  --vxe-ui-table-row-hover-background-color: var(--el-color-primary-light-9);
  --vxe-ui-table-row-hover-striped-background-color: var(--el-color-primary-light-9);
  --vxe-ui-table-row-current-background-color: var(--el-color-primary-light-8);
  --vxe-ui-table-row-hover-current-background-color: var(--el-color-primary-light-8);
  border-radius: 6px;
  overflow: hidden;
}
code { color: var(--el-text-color-regular); font-size: 13px; }
.service-code { margin-left: 10px; color: var(--el-text-color-secondary); font-size: 12px; }
.tool-title { margin-right: 10px; }
time, .duration, .meta { font-variant-numeric: tabular-nums; }
time { color: var(--el-text-color-regular); }
.result { gap: 3px 6px; flex-wrap: wrap; }
.timeout { font-size: 12px; line-height: 1.5; color: var(--el-text-color-regular); overflow-wrap: anywhere; }
.duration-title, .duration { justify-content: flex-end; gap: 5px; }
.duration-title .el-icon { color: var(--el-text-color-secondary); }
.track { width: 72px; height: 5px; border-radius: 4px; background: var(--el-fill-color-dark); }
.track > span { display: block; height: 100%; background: var(--el-color-primary-light-3); border-radius: inherit; }
.duration > span:last-child { min-width: 74px; }
.records { list-style: none; }
.records li { display: grid; gap: 5px; padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.records li:last-child { padding-bottom: 0; }
.pair :deep(.dict-value-container) { flex-shrink: 0; }
.method { flex-wrap: wrap; font-size: 13px; color: var(--el-text-color-regular); }
@container (max-width: 1310px) {
  .service-code, .tool-title { display: none; }
}
@container (max-width: 680px) {
  .bar { flex-direction: column; align-items: stretch; gap: 6px; }
  .filters .el-select { flex: 1; min-width: 0; }
  .filters { flex-wrap: wrap; }
  .filters .el-button { padding-inline: 8px; }
}
@media (max-width: 640px) {
  .mcp-calls { padding: 8px 12px 12px; }
}
</style>
