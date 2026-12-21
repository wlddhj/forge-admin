<template>
  <div class="app-container automation-page">
    <el-result v-if="ready && !tenantReady" icon="warning" title="请先切换到具体租户" />
    <el-result v-else-if="ready && !canRead" icon="info" title="暂无可管理的任务类型"
      sub-title="请联系管理员核对定时任务或 BOT 巡检的查看权限。" />
    <template v-else-if="ready">
      <el-card shadow="never" class="search-card">
        <div ref="filterBar" class="filter-bar">
          <nav aria-label="计划类型">
            <button type="button" :aria-pressed="!kind" @click="choose()">全部 <span>{{ allCount }}</span></button>
            <button v-for="item in kinds" :key="item.value" type="button"
              :aria-pressed="kind === item.value" @click="choose(item.value)">
              {{ item.label }} <span>{{ counts ? counts[item.value] ?? 0 : '—' }}</span>
            </button>
          </nav>
          <MobileSearchButton v-if="isMobile" :badge-count="filterCount" @click="filtering = true" />
          <el-form v-else :model="filters" inline @submit.prevent="search">
            <el-form-item>
              <el-input v-model="filters.keyword" maxlength="100" clearable placeholder="搜索任务或岗位名称"
                aria-label="计划名称" @clear="search" />
            </el-form-item>
            <el-form-item>
              <el-select v-model="filters.state" clearable placeholder="调度状态" aria-label="调度状态" @change="search">
                <el-option v-for="item in states" :key="item.dictValue" :value="item.dictValue" :label="item.dictLabel" />
              </el-select>
            </el-form-item>
            <el-form-item>
              <el-button native-type="submit" type="primary">搜索</el-button>
              <el-button @click="reset">重置</el-button>
            </el-form-item>
          </el-form>
        </div>
      </el-card>
      <MobileSearchDrawer v-if="isMobile" v-model="filtering" :form-data="filters" @search="search" @reset="reset">
        <template #form-items>
          <el-form-item label="名称"><el-input v-model="filters.keyword" maxlength="100" clearable /></el-form-item>
          <el-form-item label="调度状态">
            <el-select v-model="filters.state" clearable placeholder="全部状态">
              <el-option v-for="item in states" :key="item.dictValue" :value="item.dictValue" :label="item.dictLabel" />
            </el-select>
          </el-form-item>
        </template>
      </MobileSearchDrawer>
      <el-card shadow="never" class="table-card">
        <vxe-toolbar ref="toolbarRef" custom>
          <template #buttons>
            <PlanMenu :key="context" :mobile="isMobile" :can-create="canCreate" :read-bots="readBots" :can-report="canReport"
              @create="pick(false)" @templates="pick(true)" @identity="identities = true" @reports="reports = true" />
          </template>
          <template #tools>
            <vxe-button circle icon="vxe-icon-refresh" style="margin-right: 10px" @click="getList" />
          </template>
        </vxe-toolbar>
        <vxe-table id="aiAutomationTable" :key="layout" ref="tableRef" :data="rows" :loading="loading" :height="tableHeight"
          :custom-config="{ mode: 'modal' }" :row-config="{ keyField: 'key', isCurrent: true, isHover: true }"
          :column-config="{ resizable: true }" border="none" stripe :show-overflow="false"
          :scroll-x="{ enabled: false }" :scroll-y="{ enabled: false }"
          show-header-overflow="tooltip" @current-change="handleCurrentChange">
          <vxe-column v-if="!compact" type="seq" title="序号" width="54" :seq-method="seqMethod" />
          <vxe-column field="name" :title="summary ? '自动化任务' : '任务名称'" min-width="170">
            <template #default="{ row }">
              <PlanName :row="row" :summary="summary" :mobile="isMobile" :type-label="compact ? typeLabel(row.kind) : undefined"
                @history="history(row)" />
            </template>
          </vxe-column>
          <template v-if="!isMobile">
            <vxe-column v-if="!compact" field="kind" title="类型" width="98">
              <template #default="{ row }"><dict-value :dict-type="DICT_TYPE.AI_AUTOMATION_KIND" :value="row.kind" /></template>
            </vxe-column>
            <vxe-column v-if="!summary" field="state" title="调度状态" width="88">
              <template #default="{ row }"><dict-value :dict-type="DICT_TYPE.AI_BOT_STATE" :value="row.state" /></template>
            </vxe-column>
            <vxe-column title="执行身份" min-width="130">
              <template #default="{ row }">
                {{ !row.bot ? '租户任务' : row.bot.identityId ? '服务身份 #' + row.bot.identityId + ' · v' + row.bot.identityRevision : '本人权限' }}
                <div v-if="row.bot" class="sub">负责人 {{ row.bot.ownerName }}</div>
              </template>
            </vxe-column>
            <vxe-column v-if="!summary" title="执行计划" min-width="157">
              <template #default="{ row }">
                <template v-if="row.bot">
                  {{ row.bot.firstTime }} 起 · 每 {{ row.bot.intervalHours }} 小时
                  <div class="sub">{{ row.bot.quietStart ? '静默 ' + row.bot.quietStart + '–' + row.bot.quietEnd : '上海时间' }}</div>
                </template>
                <template v-else><code>{{ row.job.cronExpression }}</code><div class="sub">Quartz Cron</div></template>
              </template>
            </vxe-column>
            <vxe-column title="运行概况" min-width="166">
              <template #default="{ row }">
                <template v-if="row.bot">
                  <span :class="{ exhausted: row.bot.occupied >= row.bot.dailyLimit }">
                    今日占用 {{ row.bot.occupied }} / {{ row.bot.dailyLimit }} 次
                  </span>
                  <div v-if="row.bot.nextFireTime" class="sub">下次 {{ formatDateTime(row.bot.nextFireTime) }}</div>
                </template>
                <el-button v-else-if="row.job.lastRunId && row.job.lastRunReadable" type="primary" link
                  @click.stop="runDrawer?.open(row.job.lastRunId)">
                  最近运行 #{{ row.job.lastRunId }}
                </el-button>
                <span v-else class="sub">{{ row.job.lastRunId ? '最近运行 #' + row.job.lastRunId : '暂无运行' }}</span>
              </template>
            </vxe-column>
            <vxe-column title="操作" fixed="right" :width="canReport ? 264 : 224">
              <template #default="{ row }"><PlanActions :row="row" :busy="busy" @act="act(row, $event)" /></template>
            </vxe-column>
          </template>
          <template #empty>
            <el-empty :image-size="70" :description="failed ? '加载失败，请检查权限或网络' : filtered ? '没有符合条件的计划' : '暂无自动化任务'">
              <el-button v-if="failed" @click="getList">重新加载</el-button>
              <el-button v-else-if="filtered" @click="reset">清除筛选</el-button>
              <el-button v-else-if="canCreate" type="primary" @click="pick(false)">新建任务</el-button>
            </el-empty>
          </template>
        </vxe-table>
        <TablePagination v-model:page-num="pageNum" v-model:page-size="pageSize" :total="total" @change="getList" />
      </el-card>
      <MobileBottomActions v-if="isMobile" :show="!!selectedRow" :item="selectedRow" :item-title="selectedRow?.name" @cancel="clearCurrentRow">
        <template #actions="{ item }"><PlanActions v-if="item" :row="item" :busy="busy" mobile @act="act(item, $event)" /></template>
      </MobileBottomActions>
      <!-- 切换身份时销毁全部子组件，包括异步回填中的指令表单、岗位授权与结果正文。 -->
      <div v-if="active" :key="context">
        <AutomationCreateDialog v-model="choosing" :templates-only="templatesOnly" :can-create-job="editJobs"
          :can-view-bots="readBots" @job="newJob" @bot="newBot" />
        <AgentJobForm v-if="editJobs" ref="jobForm" @success="saved" />
        <BotFormDialog v-if="editBots" v-model="editingBot" :row="editRow" :preset="preset" @success="saved" />
        <BotIdentityDrawer v-if="identities && readBots && canBindIdentity()" v-model="identities" />
        <BotReportDrawer v-if="reports && canReport" v-model="reports" />
        <BotReportDialog v-if="ruleRow && configuring" v-model="configuring" :row="ruleRow" @success="getList" />
        <ExecutionHistoryDrawer v-model="viewing" :row="historyRow" @success="getList" />
        <RunDetailDrawer ref="runDrawer" />
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { useElementSize } from '@vueuse/core'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { automationApi, type AutomationKind, type AutomationPage, type AutomationRow, type JobSummary } from '@/api/ai/automationCenter'
import type { BotJob } from '@/api/ai/bot'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import MobileSearchButton from '@/components/MobileSearchButton.vue'
import MobileSearchDrawer from '@/components/MobileSearchDrawer.vue'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { formatDateTime } from '@/utils/dateFormat'
import AgentJobForm from '../agent/job/components/AgentJobForm.vue'
import RunDetailDrawer from '../agent/run/components/RunDetailDrawer.vue'
import BotFormDialog, { type BotTemplatePreset } from '../bot/components/BotFormDialog.vue'
import BotIdentityDrawer from '../bot/components/BotIdentityDrawer.vue'
import BotReportDialog from '../bot/components/BotReportDialog.vue'
import BotReportDrawer from '../bot/components/BotReportDrawer.vue'
import { canBindIdentity } from '../bot/templateAccess'
import ExecutionHistoryDrawer from '../components/ExecutionHistoryDrawer.vue'
import AutomationCreateDialog from './components/AutomationCreateDialog.vue'
import PlanName, { type PlanRow } from './components/PlanName.vue'
import PlanMenu from './components/PlanMenu.vue'
import PlanActions, { type PlanAction } from './components/PlanActions.vue'
import { submitPlan } from './planCommands'

defineOptions({ name: 'AiAutomationCenter' })
const user = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const { isMobile } = useResponsive()
const { tableHeight } = useTableHeight()
// 依据内容区宽度合并列，展开侧栏时固定操作列也不会挡住运行概况。
const filterBar = ref<HTMLElement>()
const { width } = useElementSize(filterBar)
const compact = computed(() => isMobile.value || width.value < 1140)
const summary = computed(() => isMobile.value || width.value < 990)
// vxe-table 会把后挂载的列追加到末尾。仅在展示列集合变化时重建表格，保持列序稳定。
const layout = computed(() => isMobile.value ? 'mobile' : summary.value ? 'summary' : compact.value ? 'compact' : 'full')
const ready = ref(false)
const active = ref(true)
const tenantReady = computed(() => !enabled.value || !!user.tenantId)
const readJobs = computed(() => hasPermission('ai:agent:job:list') && hasPermission('ai:agent:query'))
const readBots = computed(() => hasPermission('ai:bot:query'))
const canRead = computed(() => hasPermission('ai:automation:query') && (readJobs.value || readBots.value))
const editJobs = computed(() => readJobs.value && hasPermission('ai:agent:job:config'))
const editBots = computed(() => readBots.value && hasPermission('ai:bot:edit'))
const canCreate = computed(() => editJobs.value || editBots.value)
const canReport = computed(() => readBots.value && (hasPermission('ai:bot:report') || hasPermission('ai:bot:receive')))
const { dictData: types, getDictLabel: typeLabel } = useDict(DICT_TYPE.AI_AUTOMATION_KIND)
const { dictData: states } = useDict(DICT_TYPE.AI_BOT_STATE)
const kinds = computed(() => types.value.flatMap(item => {
  const value = item.dictValue
  if (value === 'BOT' ? readBots.value : (value === 'AGENT' || value === 'TEAM') && readJobs.value) {
    return [{ value: value as AutomationKind, label: item.dictLabel }]
  }
  return []
}))
const kind = ref<AutomationKind>()
const filtering = ref(false)
const filters = reactive({ keyword: '', state: '' as BotJob['state'] | '' })
const applied = ref({ ...filters })
const filterCount = computed(() => Object.values(applied.value).filter(Boolean).length)
const filtered = computed(() => !!kind.value || !!filterCount.value)
const pageNum = ref(1)
const pageSize = ref(20)
const total = ref(0)
const { seqMethod } = useTableSeq({ currentPage: pageNum, pageSize })
const counts = ref<AutomationPage['counts']>()
const allCount = computed(() => counts.value ? Object.values(counts.value).reduce<number>((n, v) => n + Number(v), 0) : '—')
const rows = ref<PlanRow[]>([])
const loading = ref(false)
const failed = ref(false)
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const { selectedRow, handleCurrentChange, clearCurrentRow, closeMobileActions } = useTableCurrentRow<PlanRow>(tableRef, isMobile)
const choosing = ref(false)
const templatesOnly = ref(false)
const jobForm = ref<InstanceType<typeof AgentJobForm>>()
const runDrawer = ref<InstanceType<typeof RunDetailDrawer>>()
const editingBot = ref(false)
const editRow = ref<BotJob>()
const preset = ref<BotTemplatePreset>()
const identities = ref(false)
const reports = ref(false)
const configuring = ref(false)
const ruleRow = ref<BotJob>()
const viewing = ref(false)
const historyRow = ref<BotJob | JobSummary>()
const busy = ref(false)
const context = ref(0)
let session = new AbortController()
let pending: AbortController | undefined

function choose(value?: AutomationKind) {
  kind.value = value
  pageNum.value = 1
  void getList()
}
function search() {
  applied.value = { keyword: filters.keyword.trim(), state: filters.state || '' }
  choose(kind.value)
}
function reset() {
  filters.keyword = filters.state = ''
  kind.value = undefined
  search()
}

// 分类数量与当前页来自同一响应。刷新时仅更新同来源、同编号的历史上下文，避免把旧的岗位版本用于重试。
async function getList(): Promise<void> {
  pending?.abort()
  clearCurrentRow()
  if (!ready.value || !active.value || !tenantReady.value || !canRead.value) return
  const request = new AbortController()
  pending = request
  failed.value = false
  loading.value = true
  try {
    const page = await automationApi.list({ kind: kind.value, keyword: applied.value.keyword || undefined,
      state: applied.value.state || undefined, pageNum: pageNum.value, pageSize: pageSize.value }, request.signal)
    if (request.signal.aborted) return
    const last = Math.max(1, Math.ceil(Number(page.total) / pageSize.value))
    if (pageNum.value > last) {
      pageNum.value = last
      return getList()
    }
    counts.value = page.counts
    total.value = Number(page.total)
    rows.value = page.list.map(row => ({
      ...row, key: row.kind + '-' + (row.bot ?? row.job).id, name: row.bot ? row.bot.botName : row.job.jobName,
      state: row.bot ? row.bot.state : row.job.status === 1 ? 'ACTIVE' : 'PAUSED'
    }))
    const previous = historyRow.value
    if (viewing.value && previous) {
      const same = rows.value.find(row => String(row.bot ? row.bot.id : row.job.id) === String(previous.id)
        && !!row.bot === ('botName' in previous))
      if (same) historyRow.value = same.bot ?? same.job
    }
  } catch {
    if (request.signal.aborted) return
    rows.value = []
    total.value = 0
    counts.value = undefined
    failed.value = true
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

function pick(onlyTemplates: boolean) {
  templatesOnly.value = onlyTemplates
  choosing.value = true
}
function newJob(target: 'agent' | 'team') {
  jobForm.value?.open('create', undefined, target)
}
function newBot(selected: BotTemplatePreset) {
  preset.value = selected
  editRow.value = undefined
  editingBot.value = true
}
function saved() {
  if (active.value) reset()
}
function history(row: AutomationRow) {
  closeMobileActions()
  historyRow.value = row.bot ?? row.job
  viewing.value = true
}

async function act(row: PlanRow, action: PlanAction) {
  if (busy.value || !active.value) return
  closeMobileActions()
  if (action === 'history') return history(row)
  if (action === 'rule') {
    if (row.bot) { ruleRow.value = row.bot; configuring.value = true }
    return
  }
  const { signal } = session
  busy.value = true
  try {
    if (action === 'edit') {
      if (row.bot) {
        preset.value = undefined
        editRow.value = row.bot
        editingBot.value = true
      } else {
        const settings = await automationApi.settings(row.job.id, signal)
        if (!signal.aborted) jobForm.value?.open('update', settings)
      }
      return
    }
    if (!await submitPlan(row, action, signal) || signal.aborted) return
    if (action === 'run') history(row)
    await getList()
  } catch {
    // 服务端拒绝过期版本或撤权时，刷新行和操作入口，不自动重放。
    if (!signal.aborted) await getList()
  } finally {
    if (!signal.aborted) busy.value = false
  }
}

// 离开、撤权、切换账号或租户时，立即释放列表、弹窗和在途确认，避免缓存页保留跨身份数据。
function clear() {
  session.abort()
  session = new AbortController()
  pending?.abort()
  context.value++
  clearCurrentRow()
  rows.value = []
  total.value = 0
  counts.value = undefined
  historyRow.value = editRow.value = ruleRow.value = preset.value = undefined
  choosing.value = filtering.value = viewing.value = editingBot.value = configuring.value = false
  reports.value = identities.value = loading.value = busy.value = failed.value = false
}
watch([() => user.tenantId, () => user.userInfo?.userId, () => user.userInfo?.permissions?.join(',')], () => {
  clear()
  reset()
}, { flush: 'sync' })
watch([tableRef, toolbarRef], ([table, toolbar]) => {
  if (table && toolbar) table.connect(toolbar)
}, { flush: 'post' })
onMounted(async () => {
  await loadIfNeeded()
  ready.value = true
  void getList()
})
onActivated(() => {
  if (!active.value) { active.value = true; void getList() }
})
function leave() {
  active.value = false
  clear()
}
onDeactivated(leave)
onBeforeUnmount(leave)
</script>

<style scoped lang="scss">
.filter-bar, nav { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.filter-bar { justify-content: space-between; }
nav { gap: 5px; }
nav button {
  border: 0; background: transparent; cursor: pointer; font: inherit; color: var(--el-text-color-regular);
  padding: 7px 11px; border-radius: 5px; font-size: 14px;
}
nav button:hover { background: var(--el-fill-color-light); }
nav button[aria-pressed=true] { color: var(--el-color-primary); background: var(--el-color-primary-light-9); font-weight: 600; }
nav span { font-size: 12px; margin-left: 4px; font-variant-numeric: tabular-nums; }
.filter-bar .el-form-item { margin: 0 0 0 8px; }
.filter-bar .el-input { width: 200px; }
.filter-bar .el-select { width: 130px; }
.sub { color: var(--el-text-color-secondary); font-size: 12px; line-height: 18px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.automation-page :deep(.vxe-body--column) { padding-block: 8px; }
.exhausted { color: var(--el-color-warning); }
.automation-page :deep(.vxe-toolbar) { height: auto; min-height: 48px; }
.automation-page :deep(.mobile-bottom-actions .actions .el-button) { flex: 1; min-width: 0; margin: 0; padding: 6px 4px; }
@media (max-width: 768px) {
  nav { flex: 1; flex-wrap: nowrap; overflow-x: auto; gap: 2px; }
  nav button { white-space: nowrap; padding: 7px 5px; font-size: 13px; }
}
@media (max-width: 380px) {
  nav { display: grid; grid-template-columns: repeat(2, 1fr); }
}
</style>
