<template>
  <div class="app-container bot-page">
    <el-result v-if="ready && !allowed" icon="warning" title="请先切换到具体租户" />
    <template v-else-if="ready">
      <el-card shadow="never" class="search-card">
        <el-form :model="query" inline @submit.prevent="search">
          <el-form-item label="岗位名称">
            <el-input v-model="query.keyword" clearable maxlength="80" placeholder="按名称搜索" @clear="search" />
          </el-form-item>
          <el-form-item label="调度状态">
            <el-select v-model="query.state" clearable placeholder="全部状态" style="width: 145px" @clear="resetState">
              <el-option v-for="item in dictData" :key="item.dictValue" :value="item.dictValue" :label="item.dictLabel" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" native-type="submit">搜索</el-button>
            <el-button @click="reset">重置</el-button>
          </el-form-item>
        </el-form>
      </el-card>
      <el-card shadow="never" class="table-card">
        <vxe-toolbar ref="toolbarRef" custom>
          <template #buttons>
            <el-button v-permission="'ai:bot:edit'" type="primary" :icon="Plus" @click="edit()">新建巡检岗位</el-button>
            <el-button v-if="canManageIdentity" @click="showIdentities = true">服务身份</el-button>
            <el-button v-if="canViewReports" @click="showReports = true">汇报记录</el-button>
            <router-link v-if="hasPermission('ai:bot:approve')" class="todos" to="/my/agent-todos">我的待办</router-link>
            <span v-if="!isMobile" class="hint">上海时间 · 巡检结果默认仅本人可见，汇报投递前须审批</span>
          </template>
          <template #tools>
            <vxe-button circle icon="vxe-icon-refresh" style="margin-right: 10px" @click="getList" />
          </template>
        </vxe-toolbar>
        <vxe-table id="aiBotTable" ref="tableRef" :data="rows" :loading="loading" :height="tableHeight"
          :custom-config="{ mode: 'modal' }" :row-config="{ isCurrent: true, isHover: true }"
          :column-config="{ resizable: true }" border="none" stripe show-overflow="tooltip" show-header-overflow="tooltip"
          @current-change="handleCurrentChange">
          <vxe-column type="seq" title="序号" width="52" :seq-method="seqMethod" />
          <vxe-column field="botName" title="岗位名称" min-width="145">
            <template #default="{ row }">
              <el-button link type="primary" @click.stop="history(row)">{{ row.botName }}</el-button>
            </template>
          </vxe-column>
          <vxe-column field="state" title="调度状态" width="88">
            <template #default="{ row }"><dict-value :dict-type="DICT_TYPE.AI_BOT_STATE" :value="row.state" /></template>
          </vxe-column>
          <vxe-column field="templateName" title="岗位模板" min-width="142">
            <template #default="{ row }">
              {{ row.templateName }}
              <div v-if="row.identityId" class="identity">身份 #{{ row.identityId }} · v{{ row.identityRevision }}</div>
            </template>
          </vxe-column>
          <vxe-column field="ownerName" title="负责人" min-width="88" />
          <vxe-column field="intervalHours" title="执行周期" width="104">
            <template #default="{ row }">每 {{ row.intervalHours }} 小时</template>
          </vxe-column>
          <vxe-column field="quietStart" title="静默时段" width="116">
            <template #default="{ row }">{{ row.quietStart ? row.quietStart + ' – ' + row.quietEnd : '不限' }}</template>
          </vxe-column>
          <vxe-column field="occupied" title="今日占用 / 额度" width="124">
            <template #default="{ row }">
              <span :class="{ exhausted: row.occupied >= row.dailyLimit }">
                {{ row.occupied }} / {{ row.dailyLimit }} 次
              </span>
            </template>
          </vxe-column>
          <vxe-column field="nextFireTime" title="下一窗口" width="148">
            <template #default="{ row }">{{ row.nextFireTime ? formatDateTime(row.nextFireTime) : '—' }}</template>
          </vxe-column>
          <vxe-column v-if="!isMobile" title="操作" :width="hasPermission('ai:bot:report') ? 315 : 238" fixed="right">
            <template #default="{ row }">
              <BotActions :row="row" :busy="busy" @history="history(row)" @trial="execute(row, true)"
                @toggle="execute(row, false)" @edit="edit(row)" @rule="openRule(row)" />
            </template>
          </vxe-column>
          <template #empty>
            <el-empty :image-size="72" :description="query.keyword || query.state ? '没有匹配的岗位' : '还没有巡检岗位'" />
          </template>
        </vxe-table>
        <TablePagination v-model:page-num="query.pageNum" v-model:page-size="query.pageSize" :total="total" @change="getList" />
      </el-card>
      <MobileBottomActions v-if="isMobile" :show="!!selectedRow" :item="selectedRow" :item-title="selectedRow?.botName"
        @cancel="clearCurrentRow">
        <template #actions="{ item }">
          <BotActions :row="item" mobile :busy="busy" @history="history(item)" @trial="execute(item, true)"
            @toggle="execute(item, false)" @edit="edit(item)" @rule="openRule(item)" />
        </template>
      </MobileBottomActions>
      <BotReportDialog v-if="ruleRow && configuring" v-model="configuring" :row="ruleRow" @success="getList" />
      <BotIdentityDrawer v-if="showIdentities && canManageIdentity" v-model="showIdentities" />
      <BotReportDrawer v-if="showReports && canViewReports" v-model="showReports" />
      <BotFormDialog v-model="editing" :row="editRow" :preset="templatePreset" @success="reset" />
      <ExecutionHistoryDrawer v-model="viewing" :row="historyRow" @success="getList" />
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { botApi, type BotJob } from '@/api/ai/bot'
import { useApplicationEntry } from '@/composables/useApplicationEntry'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { useUserStore } from '@/stores/user'
import { formatDateTime } from '@/utils/dateFormat'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import { hasPermission } from '@/directives/permission'
import BotIdentityDrawer from './components/BotIdentityDrawer.vue'
import { canBindIdentity } from './templateAccess'
import BotReportDrawer from './components/BotReportDrawer.vue'
import BotReportDialog from './components/BotReportDialog.vue'
import BotActions from './components/BotActions.vue'
import BotFormDialog, { type BotTemplatePreset } from './components/BotFormDialog.vue'
import ExecutionHistoryDrawer from '../components/ExecutionHistoryDrawer.vue'

defineOptions({ name: 'AiBot' })
const store = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const ready = ref(false)
const allowed = computed(() => !enabled.value || !!store.tenantId)
const { isMobile } = useResponsive()
const { dictData } = useDict(DICT_TYPE.AI_BOT_STATE)
const query = reactive({ keyword: '', state: '', pageNum: 1, pageSize: 20 })
const { tableHeight } = useTableHeight()
const { seqMethod } = useTableSeq({ currentPage: computed(() => query.pageNum), pageSize: computed(() => query.pageSize) })
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const loading = ref(false)
const busy = ref(false)
const total = ref(0)
const rows = ref<BotJob[]>([])
const { selectedRow, handleCurrentChange, clearCurrentRow, closeMobileActions } = useTableCurrentRow<BotJob>(tableRef, isMobile)
const editRow = ref<BotJob>()
const templatePreset = ref<BotTemplatePreset>()
const historyRow = ref<BotJob>()
const editing = ref(false)
const viewing = ref(false)
const ruleRow = ref<BotJob>()
const showReports = ref(false)
const showIdentities = ref(false)
// 同时要求岗位身份管理和租户 MCP 授权权限，避免把个人岗位编辑权当作服务授权。
const canManageIdentity = computed(canBindIdentity)
const configuring = ref(false)
const canViewReports = computed(() => hasPermission('ai:bot:report') || hasPermission('ai:bot:receive'))
let requestId = 0

async function getList() {
  if (!allowed.value || !ready.value) return
  const token = ++requestId
  clearCurrentRow()
  loading.value = true
  try {
    const data = await botApi.list({ ...query })
    if (token !== requestId) return
    rows.value = data.list
    total.value = Number(data.total)
    // 运行期间可能因身份撤销而自动暂停，重试时要带最新读取的配置版本。
    const latest = rows.value.find(row => row.id === historyRow.value?.id)
    if (latest) historyRow.value = latest
  } finally {
    if (token === requestId) loading.value = false
  }
}

function search() {
  query.pageNum = 1
  void getList()
}

function resetState() {
  query.state = ''
  search()
}

function reset() {
  query.keyword = ''
  resetState()
}

function edit(row?: BotJob, preset?: BotTemplatePreset) {
  closeMobileActions()
  templatePreset.value = preset
  editRow.value = row
  editing.value = true
}

function openRule(row: BotJob) {
  closeMobileActions()
  ruleRow.value = row
  configuring.value = true
}

// 同一页面切换操作租户时不能复用原岗位、人选、历史或迟到的列表响应。
watch([() => store.tenantId, () => store.userInfo?.userId], () => {
  requestId++
  templatePreset.value = undefined
  editing.value = viewing.value = configuring.value = showReports.value = showIdentities.value = false
  rows.value = []
  total.value = 0
  clearCurrentRow()
  if (ready.value) reset()
})

function history(row: BotJob) {
  closeMobileActions()
  historyRow.value = row
  viewing.value = true
}

// 确认前区分两类巡检的查询范围、用量和结果可见性，暂停时仅取消周期尝试。
function executionPrompt(row: BotJob, trial: boolean, enable: boolean) {
  const { serviceIdentity, reportable } = row.capabilities ?? {}
  if (!trial && !enable) {
    return '暂停后停止定时执行，同时取消进行中的周期巡检。手动试跑不受影响。'
      + (reportable ? '尚未投递的周期汇报也将失效。' : '已计入的调用和模型用量仍会保留。')
  }
  const schedule = '从下一个 ' + row.firstTime + ' 开始，每 ' + row.intervalHours + ' 小时执行一次。每日最多 ' + row.dailyLimit + ' 次。'
  if (serviceIdentity) {
    return (trial ? '本次将' : schedule + '每轮将') + '使用服务身份 #' + row.identityId + ' 的 v' + row.identityRevision
      + ' 授权，每项工具查询一条，分别计入 MCP 额度。全部成功后调用模型并计入岗位额度，可能产生费用。结果仅本人可见。'
  }
  return trial
    ? '将按本人当前权限执行「' + row.templateName + '」，调用模型并占用 1 次额度，可能产生费用。同一分钟重复触发不会重复执行。'
    : schedule + '可能产生模型费用。' + (reportable ? '已配置的汇报规则会在成功后自动提审。' : '结果仅本人可见。')
}

async function execute(row: BotJob, trial: boolean) {
  if (busy.value) return
  busy.value = true
  const enable = row.state === 'PAUSED'
  const title = trial ? '手动试跑' : enable ? '启用周期巡检' : '暂停周期巡检'
  const tenant = store.tenantId
  const user = store.userInfo?.userId
  const current = () => tenant === store.tenantId && user === store.userInfo?.userId
  const prompt = executionPrompt(row, trial, enable)
  try {
    const confirmed = await ElMessageBox.confirm(prompt, title, { confirmButtonText: title, cancelButtonText: '取消' })
      .then(() => true, () => false)
    if (!confirmed || !current()) return
    if (trial) {
      await botApi.trial(row)
      if (!current()) return
      history(row)
    } else {
      await botApi.toggle(row, enable)
      if (!current()) return
      ElMessage.success(enable ? '周期巡检已启用' : '周期巡检已暂停')
    }
    await getList()
  } catch {
    if (current()) await getList()
  } finally {
    busy.value = false
  }
}

// 浏览器后退时隐藏应用中心打开的模板。缓存页面再次进入「我的巡检岗位」不能残留新建弹窗。
onDeactivated(() => {
  showIdentities.value = false
  if (templatePreset.value) {
    editing.value = false
    templatePreset.value = undefined
  }
})

// 目录只提供入口，模板必须在原岗位接口中仍可选。禁止自动保存、试跑或启用调度。
const fromApplication = useApplicationEntry('/ai/bot', async (key, current) => {
  await loadIfNeeded()
  if (!current() || !allowed.value || editing.value) return false
  await nextTick()
  if (!ready.value || !current()) return false
  query.keyword = query.state = ''
  query.pageNum = 1
  await getList()
  if (!current()) return false
  if (key === 'bot:mine') return true
  if (!hasPermission('ai:bot:edit')) return false
  const templates = await botApi.templates()
  const selected = templates.find(t => 'template:' + t.code === key)
  if (!current() || !selected || editing.value) return false
  edit(undefined, { code: selected.code, templates })
  return true
})

onMounted(async () => {
  await loadIfNeeded()
  ready.value = true
  await nextTick()
  if (tableRef.value && toolbarRef.value) tableRef.value.connect(toolbarRef.value)
  if (!fromApplication.value) await getList()
})
</script>

<style scoped>
.todos { color: var(--el-color-primary); font-size: 14px; margin-left: 12px; text-decoration: none; }
.identity { color: var(--el-text-color-secondary); font-size: 12px; line-height: 16px; }
.hint { margin-left: 14px; color: var(--el-text-color-secondary); font-size: 13px; }
.exhausted { color: var(--el-color-warning); font-weight: 600; }
/* 手机底栏保留取消和五个岗位动作。 */
@media (max-width: 560px) {
  .bot-page :deep(.vxe-toolbar) { height: auto; }
  .bot-page :deep(.vxe-buttons--wrapper) { flex-wrap: wrap; row-gap: 4px; }
  .bot-page :deep(.vxe-buttons--wrapper .el-button) { margin-left: 0; margin-right: 6px; padding: 8px; }
  .todos { margin-left: 0; }
}
.bot-page :deep(.mobile-bottom-actions .actions .el-button) { flex: 1; min-width: 0; margin: 0; padding: 6px 4px; }
</style>
