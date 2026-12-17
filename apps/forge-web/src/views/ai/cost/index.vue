<template>
  <div class="app-container cost">
    <el-result v-if="ready && !tenantReady && !canPlatform" icon="warning" title="请先切换到具体租户" />
    <template v-else-if="ready">
      <el-card class="search-card" shadow="never">
        <div class="controls">
          <el-radio-group :model-value="tab" :size="isMobile ? 'small' : 'default'" @change="switchTab">
            <el-radio-button v-if="tenantReady" value="mine">我的账单</el-radio-button>
            <el-radio-button v-if="tenantReady && canTenant" value="tenant">租户账单</el-radio-button>
            <el-radio-button v-if="tenantReady && canTenant" value="board">本月预算</el-radio-button>
            <el-radio-button v-if="canPlatform" value="platform">平台汇总</el-radio-button>
          </el-radio-group>
          <div v-if="tab !== 'board'" class="month">
            <el-date-picker v-model="month" type="month" value-format="YYYY-MM-01" format="YYYY 年 MM 月"
              aria-label="账期" :clearable="false" style="width: 160px" @change="search" />
          </div>
          <el-button v-if="bills && isMobile" @click="expanded = !expanded">{{ expanded ? '收起' : '筛选' }}</el-button>
          <span v-if="tab === 'board'" class="muted">按上海时间每月 1 日重置用量。总预算和模型预算同时生效，已结算和预留均占用额度。</span>
        </div>
        <el-form v-if="bills && (!isMobile || expanded)" class="controls filters" @submit.prevent="search">
          <el-select v-model="source" clearable placeholder="调用来源" aria-label="调用来源" @change="search">
            <el-option v-for="s in sources" :key="s.dictValue" :label="s.dictLabel" :value="s.dictValue" />
          </el-select>
          <el-select v-model="state" clearable placeholder="记账状态" aria-label="记账状态" @change="search">
            <el-option v-for="s in states" :key="s.dictValue" :label="s.dictLabel" :value="s.dictValue" />
          </el-select>
          <el-select v-model="usage" clearable placeholder="用量来源" aria-label="用量来源" @change="search">
            <el-option v-for="s in usages" :key="s.dictValue" :label="s.dictLabel" :value="s.dictValue" />
          </el-select>
          <el-input v-model.trim="keyword" class="keyword" clearable maxlength="160" :placeholder="placeholder" @clear="search">
            <template #prepend>
              <el-select v-model="dimension" aria-label="筛选维度" @change="keyword = ''">
                <el-option v-for="(name, key) in dimensions" :key="key" :value="key" :label="name" />
                <el-option v-if="tab === 'tenant'" value="userId" label="执行人" />
              </el-select>
            </template>
          </el-input>
          <el-checkbox v-model="onlyUnpriced" @change="search">仅待计价</el-checkbox>
          <el-button type="primary" native-type="submit">查询</el-button>
          <el-button @click="reset">重置</el-button>
        </el-form>
      </el-card>

      <el-card class="table-card" shadow="never">
        <el-alert v-if="tab === 'board' && warnings.length" type="warning" :closable="false" show-icon
          :title="warnings.map(r => r.modelName).join('、') + ' 已达到预算提醒阈值'" />
        <vxe-toolbar ref="toolbarRef" :custom="!isMobile">
          <template #buttons>
            <div v-if="bills && summary" class="metrics">
              <span>实际调用 <b>{{ summary.actualCalls }}</b></span>
              <span>已结算 <b>{{ money(summary.spent) }}</b></span>
              <span>预留 <b>{{ money(summary.held) }}</b></span>
              <span>待核对 <b :class="{ warn: Number(summary.pending) }">{{ summary.pending }} 笔</b></span>
              <span>待计价 <b :class="{ warn: Number(summary.unpriced) }">{{ summary.unpriced }} 笔</b></span>
              <span>实际输入 / 输出 <b>{{ summary.inputTokens }} / {{ summary.outputTokens }}</b></span>
              <span class="muted">估算 {{ summary.estimated }} 笔 · 缺失 {{ summary.missing }} 笔</span>
            </div>
            <span v-else-if="tab === 'board'" class="muted">预留按完整输入窗口和最大输出计算。未定价的模型请在模型配置中补齐单价。</span>
            <span v-else-if="tab === 'platform'" class="muted">按租户汇总 · 只统计实际 Token，未知费用单列</span>
          </template>
          <template #tools>
            <vxe-button circle icon="vxe-icon-refresh" title="刷新" style="margin-right: 8px" @click="load()" />
          </template>
        </vxe-toolbar>
        <vxe-table id="aiCostTable" :key="tab" ref="tableRef" :height="tableHeight"
          :data="rows" :loading="loading" :custom-config="{ mode: 'modal' }"
          :row-config="{ keyField: keyField, isCurrent: true, isHover: true }" :column-config="{ resizable: true }"
          border="none" stripe :show-overflow="false" :scroll-x="{ enabled: false }" :scroll-y="{ enabled: false }"
          show-header-overflow="tooltip" @current-change="handleCurrentChange">
          <vxe-column v-if="bills && !isMobile" type="seq" title="序号" width="56" :seq-method="seqMethod" />
          <template v-if="bills">
            <vxe-column field="modelName" title="模型 / 发起时间" min-width="178">
              <template #default="{ row }">
                <strong>{{ row.modelName }}</strong> <span class="muted">#{{ row.modelId }}</span>
                <div class="muted">{{ formatDateTime(row.createTime, true) }}</div>
                <div v-if="isMobile" class="compact">
                  <dict-value :dict-type="DICT_TYPE.AI_COST_SOURCE" :value="row.source" />
                  <dict-value :dict-type="DICT_TYPE.AI_COST_STATE" :value="row.state" />
                  <span>{{ unpriced(row) ? '待计价' : money(row.amount) }}</span>
                </div>
              </template>
            </vxe-column>
            <template v-if="!isMobile">
              <vxe-column field="source" title="来源 / 执行人" min-width="116">
                <template #default="{ row }">
                  <dict-value :dict-type="DICT_TYPE.AI_COST_SOURCE" :value="row.source" />
                  <div class="muted">{{ row.userId === '0' ? '系统任务' : '用户 #' + row.userId }}</div>
                </template>
              </vxe-column>
              <vxe-column field="runId" title="关联记录" min-width="165">
                <template #default="{ row }">
                  {{ context(row) }}
                  <div v-if="row.skillRefs" class="muted">{{ row.skillRefs.split('|').filter(Boolean).join(' · ') }}</div>
                </template>
              </vxe-column>
              <vxe-column field="usageType" title="输入 / 输出 Token" width="148">
                <template #default="{ row }">
                  {{ row.inputTokens ?? '—' }} / {{ row.outputTokens ?? '—' }}
                  <div><dict-value :dict-type="DICT_TYPE.AI_COST_USAGE" :value="row.usageType" /></div>
                </template>
              </vxe-column>
              <vxe-column field="amount" title="费用（元）" min-width="136" align="right">
                <template #default="{ row }">
                  <strong v-if="unpriced(row)" class="warn">待计价</strong>
                  <template v-else>{{ money(row.amount) }}</template>
                  <div v-if="row.reserved && ['RESERVED', 'SENT', 'PENDING'].includes(row.state)" class="muted">预留 {{ money(row.reserved) }}</div>
                </template>
              </vxe-column>
              <vxe-column field="state" title="记账状态" width="105" align="center">
                <template #default="{ row }"><dict-value :dict-type="DICT_TYPE.AI_COST_STATE" :value="row.state" /></template>
              </vxe-column>
            </template>
            <vxe-column title="操作" width="84" :fixed="isMobile ? undefined : 'right'" align="center">
              <template #default="{ row }">
                <el-button type="primary" link @click.stop="inspect(row)">{{ canResolve && row.state === 'PENDING' ? '核对' : '详情' }}</el-button>
              </template>
            </vxe-column>
          </template>
          <template v-else-if="tab === 'board'">
            <vxe-column field="modelName" title="预算范围" min-width="150">
              <template #default="{ row }">
                <strong>{{ row.modelName }}</strong>
                <div v-if="row.modelId !== '0'" class="muted">#{{ row.modelId }} · {{ priced(row) ? '已定价' : '待定价' }}</div>
                <div v-if="isMobile" class="muted">已结算 {{ money(row.spent) }} · 预留 {{ money(row.reserved) }}</div>
              </template>
            </vxe-column>
            <vxe-column field="amount" title="预算占用" min-width="164">
              <template #default="{ row }">
                <template v-if="row.amount">
                  <div :class="{ warn: row.warning }">{{ percent(row) }}% / {{ money(row.amount) }}</div>
                  <el-progress :percentage="Math.min(100, percent(row))" :status="row.warning ? 'warning' : undefined" :show-text="false" />
                  <span class="muted">{{ row.hard ? '硬限额' : '仅提醒' }} · {{ row.warningPercent }}% 提醒</span>
                </template>
                <span v-else class="muted">仅计量</span>
                <div v-if="row.uncovered" class="warn">{{ row.uncovered }} 笔无法估价</div>
                <div v-if="isMobile" class="compact">
                  <el-button v-if="row.pendingCount" type="primary" link @click="pendingBills(row)">待核对 {{ row.pendingCount }} 笔</el-button>
                  <el-button v-if="canBudget" type="primary" link @click="edit(row)">设置</el-button>
                </div>
              </template>
            </vxe-column>
            <template v-if="!isMobile">
              <vxe-column field="spent" title="已结算" min-width="125" align="right">
                <template #default="{ row }">{{ money(row.spent) }}</template>
              </vxe-column>
              <vxe-column field="reserved" title="预留" min-width="125" align="right">
                <template #default="{ row }">{{ money(row.reserved) }}</template>
              </vxe-column>
              <vxe-column field="pendingCount" title="待核对" width="100" align="center">
                <template #default="{ row }">
                  <el-button v-if="row.pendingCount" type="primary" link @click="pendingBills(row)">{{ row.pendingCount }} 笔</el-button>
                  <span v-else>0 笔</span>
                </template>
              </vxe-column>
              <vxe-column v-if="canBudget" title="操作" width="94" fixed="right" align="center">
                <template #default="{ row }"><el-button type="primary" link @click.stop="edit(row)">设置预算</el-button></template>
              </vxe-column>
            </template>
          </template>
          <template v-else>
            <vxe-column field="tenantId" title="租户 / 实际调用" min-width="145">
              <template #default="{ row }">
                <strong>租户 #{{ row.tenantId }}</strong> · {{ row.actualCalls }} 次
                <div v-if="isMobile" class="muted">待核对 {{ row.pending }} · 待计价 {{ row.unpriced }}</div>
              </template>
            </vxe-column>
            <vxe-column field="spent" title="已结算 / 预留" min-width="152">
              <template #default="{ row }">{{ money(row.spent) }} / {{ money(row.held) }}</template>
            </vxe-column>
            <template v-if="!isMobile">
              <vxe-column field="inputTokens" title="实际输入 / 输出 Token" min-width="178">
                <template #default="{ row }">{{ row.inputTokens }} / {{ row.outputTokens }}</template>
              </vxe-column>
              <vxe-column field="pending" title="待核对" width="96" />
              <vxe-column field="unpriced" title="待计价" width="96" />
              <vxe-column field="estimated" title="估算" width="86" />
              <vxe-column field="missing" title="缺失" width="86" />
            </template>
          </template>
          <template #empty>
            <el-empty :image-size="72" :description="failed ? '加载失败，请刷新重试' : '暂无匹配记录，账单从启用成本治理后开始记录'" />
          </template>
        </vxe-table>
        <TablePagination v-if="bills" v-model:page-num="pageNum" v-model:page-size="pageSize" :total="Number(summary?.total ?? 0)" @change="load()" />
        <div v-if="tab === 'platform'" class="controls pages">
          <el-button :disabled="!cursors.length || loading" @click="platformPage(false)">上一页</el-button>
          <el-button :disabled="rows.length !== 100 || loading" @click="platformPage(true)">下一页</el-button>
        </div>
      </el-card>
    </template>
    <CallDrawer v-if="showing && selected" v-model="showing" :row="selected" :manage="canResolve" @success="load()" />
    <BudgetDialog v-if="editing && policy" v-model="editing" :row="policy" @success="load()" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { costApi, type BudgetRow, type CostCall, type CostFilter, type CostSummary, type CostTab, type Dimension } from '@/api/ai/cost'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { isPlatformAdmin } from '@/utils/adminIdentity'
import { formatDateTime } from '@/utils/dateFormat'
import { currentMonth, money, percent, priced, unpriced, validDimension } from './cost'
import BudgetDialog from './components/BudgetDialog.vue'
import CallDrawer from './components/CallDrawer.vue'

defineOptions({ name: 'AiCost' })
type Row = CostCall | CostSummary | BudgetRow
const user = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const ready = ref(false)
const tenantReady = computed(() => !enabled.value || !!user.tenantId)
const canTenant = computed(() => hasPermission('ai:cost:tenant'))
const canPlatform = computed(() => isPlatformAdmin(user.userInfo) && hasPermission('ai:cost:platform'))
const canBudget = computed(() => canTenant.value && hasPermission('ai:cost:budget'))
const canResolve = computed(() => tab.value === 'tenant' && canTenant.value && hasPermission('ai:cost:resolve'))
const { isMobile } = useResponsive()
const { tableHeight, updateHeight } = useTableHeight()
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const { handleCurrentChange, clearCurrentRow } = useTableCurrentRow<Row>(tableRef, isMobile)
const { dictData: sources } = useDict(DICT_TYPE.AI_COST_SOURCE)
const { dictData: states } = useDict(DICT_TYPE.AI_COST_STATE)
const { dictData: usages } = useDict(DICT_TYPE.AI_COST_USAGE)
const tab = ref<CostTab>('mine')
const bills = computed(() => tab.value === 'mine' || tab.value === 'tenant')
const keyField = computed(() => bills.value ? 'id' : tab.value === 'board' ? 'modelId' : 'tenantId')
const rows = ref<Row[]>([])
const summary = ref<CostSummary>()
const warnings = computed(() => (rows.value as BudgetRow[]).filter(r => r.warning))
const pageNum = ref(1)
const pageSize = ref(20)
const { seqMethod } = useTableSeq({ currentPage: pageNum, pageSize })
const cursors = ref<string[]>([])
const month = ref(currentMonth())
const source = ref<string>()
const state = ref<string>()
const usage = ref<string>()
const onlyUnpriced = ref(false)
const dimension = ref<Dimension>('modelId')
const dimensions = { modelId: '模型', agentId: 'Agent', botId: 'BOT', jobId: '定时任务', taskId: '任务', runId: '运行', batchId: '评测批次', skill: '技能版本' }
const keyword = ref('')
const placeholder = computed(() => dimension.value === 'skill' ? '完整版本引用' : dimension.value === 'userId' ? '编号，系统填 0' : '请输入编号')
const expanded = ref(false)
const loading = ref(false)
const failed = ref(false)
const editing = ref(false)
const showing = ref(false)
const selected = ref<CostCall>()
const policy = ref<BudgetRow>()
let active = true
let pending: AbortController | undefined

function context(row: CostCall) {
  return [['Agent', row.agentId], ['团队', row.teamId], ['BOT', row.botId], ['定时任务', row.jobId],
    ['运行', row.runId], ['任务', row.taskId], ['评测', row.batchId]]
    .filter(([, id]) => id).map(([label, id]) => label + ' #' + id).join(' · ') || '—'
}

/** 切换账期、身份或范围时丢弃迟到结果，始终用同一响应更新账单和合计。 */
async function load() {
  if (!ready.value || !active) return
  if (tab.value === 'platform' ? !canPlatform.value : !tenantReady.value) return
  if (bills.value && !validDimension(dimension.value, keyword.value)) {
    ElMessage.warning(dimension.value === 'skill' ? '请填写单个技能的完整版本引用' : '请输入有效的数字编号')
    return
  }
  pending?.abort()
  const controller = new AbortController()
  pending = controller
  const signal = controller.signal
  loading.value = true
  failed.value = false
  clearCurrentRow()
  try {
    if (tab.value === 'platform') {
      const result = await costApi.platform(month.value, cursors.value[cursors.value.length - 1] ?? '0', signal)
      if (!signal.aborted) rows.value = result
    } else if (tab.value === 'board') {
      const result = await costApi.board(signal)
      if (!signal.aborted) rows.value = result
    } else {
      const query: CostFilter = {
        month: month.value, pageNum: pageNum.value, pageSize: pageSize.value, source: source.value || undefined,
        state: state.value || undefined, usageType: usage.value || undefined, unpriced: onlyUnpriced.value || undefined
      }
      if (keyword.value) query[dimension.value] = keyword.value
      const result = await costApi.bills(tab.value, query, signal)
      if (signal.aborted) return
      rows.value = result.records
      summary.value = result.summary
    }
  } catch {
    if (!signal.aborted) {
      rows.value = []
      summary.value = undefined
      failed.value = true
    }
  } finally {
    if (!signal.aborted) {
      loading.value = false
      void nextTick(updateHeight)
    }
  }
}

function search() {
  cursors.value = []
  pageNum.value = 1
  void load()
}

function resetFilters() {
  dimension.value = 'modelId'
  source.value = state.value = usage.value = undefined
  keyword.value = ''
  onlyUnpriced.value = false
}

function reset() {
  resetFilters()
  month.value = currentMonth()
  search()
}

function clear() {
  pending?.abort()
  editing.value = showing.value = loading.value = false
  selected.value = policy.value = undefined
  rows.value = []
  summary.value = undefined
}

function switchTab(value: string | number | boolean | undefined) {
  if (!value) return
  clear()
  tab.value = value as CostTab
  resetFilters()
  search()
}

function inspect(row: CostCall) {
  selected.value = row
  showing.value = true
}

function edit(row: BudgetRow) {
  policy.value = row
  editing.value = true
}

/** 预算看板仅统计本月，点击时同步切换账期、租户范围与模型条件。 */
function pendingBills(row: BudgetRow) {
  clear()
  resetFilters()
  tab.value = 'tenant'
  month.value = currentMonth()
  state.value = 'PENDING'
  if (row.modelId !== '0') keyword.value = row.modelId
  search()
}

function platformPage(next: boolean) {
  if (next) cursors.value.push((rows.value[rows.value.length - 1] as CostSummary).tenantId)
  else cursors.value.pop()
  void load()
}

watch([tableRef, toolbarRef], ([table, toolbar]) => {
  if (table && toolbar) {
    table.connect(toolbar)
    void nextTick(updateHeight)
  }
}, { flush: 'post' })

function init() {
  month.value = currentMonth()
  switchTab(tenantReady.value ? 'mine' : 'platform')
}
watch([() => user.tenantId, () => user.userInfo?.userId, () => user.userInfo?.permissions], init, { flush: 'sync' })
onMounted(async () => {
  await loadIfNeeded()
  ready.value = true
  init()
})
onActivated(() => {
  if (active) return
  active = true
  void load()
})
function leave() {
  active = false
  clear()
}
onDeactivated(leave)
onBeforeUnmount(leave)
</script>

<style scoped>
.controls, .metrics, .compact { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.controls :deep(.el-button + .el-button) { margin-left: 0; }
.filters { margin-top: 10px; }
.filters > .el-select { width: 124px; }
.keyword { width: 285px; }
.keyword :deep(.el-select) { width: 110px; }
.metrics { font-size: 13px; gap: 6px 18px; }
.metrics span { white-space: nowrap; }
.muted { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.7; overflow-wrap: anywhere; }
.warn { color: var(--el-color-warning-dark-2); }
.compact { margin-top: 4px; }
.pages { justify-content: flex-end; margin-top: 12px; }
.cost :deep(.vxe-toolbar) { height: auto; min-height: 48px; }
.cost :deep(.vxe-buttons--wrapper) { min-width: 0; }
@media (max-width: 768px) {
  .filters > .el-select { width: calc(50% - 4px); }
  .keyword { width: 100%; }
  .metrics { font-size: 12px; gap: 3px 12px; }
}
</style>
