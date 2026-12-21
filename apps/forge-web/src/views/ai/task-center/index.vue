<template>
  <div class="app-container task-center">
    <el-result v-if="ready && !allowed" icon="warning" title="请先切换到具体租户" />
    <template v-else>
      <el-card shadow="never" class="search-card">
        <nav aria-label="任务视图" class="views">
          <button v-for="item in views" :key="item.id" type="button" :aria-pressed="view === item.id"
            @click="switchView(item.id)">
            {{ item.label }} <span>{{ badge(item.id) }}</span>
          </button>
        </nav>
        <el-form class="filters" :model="filters" inline @submit.prevent="search">
          <el-form-item>
            <el-select v-model="filters.source" clearable placeholder="全部来源" aria-label="任务来源">
              <el-option v-for="item in sources" :key="item.dictValue" :value="item.dictValue" :label="item.dictLabel" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-select v-model="filters.state" clearable placeholder="全部状态" aria-label="任务状态">
              <el-option v-for="item in states" :key="item.dictValue" :value="item.dictValue" :label="item.dictLabel" />
            </el-select>
          </el-form-item>
          <el-form-item class="dates">
            <el-date-picker v-model="filters.startDate" type="date" placeholder="提交开始日期" value-format="YYYY-MM-DD" />
            <span class="sep">至</span>
            <el-date-picker v-model="filters.endDate" type="date" placeholder="提交结束日期" value-format="YYYY-MM-DD" />
          </el-form-item>
          <el-form-item>
            <el-button type="primary" native-type="submit">搜索</el-button>
            <el-button @click="reset">重置</el-button>
          </el-form-item>
        </el-form>
      </el-card>
      <el-card shadow="never" class="table-card">
        <vxe-toolbar ref="toolbarRef" :custom="!isMobile">
          <template #buttons><span class="hint">{{ hint }}</span></template>
          <template #tools>
            <vxe-button circle icon="vxe-icon-refresh" title="刷新任务" style="margin-right: 8px" @click="getList" />
          </template>
        </vxe-toolbar>
        <vxe-table id="aiTaskCenterTable" ref="tableRef" :data="rows" :loading="loading" :height="tableHeight"
          :custom-config="{ mode: 'modal' }" :row-config="{ keyField: 'key', isCurrent: true, isHover: true }"
          :column-config="{ resizable: true }" border="none" stripe :show-overflow="false"
          :scroll-x="{ enabled: false }" :scroll-y="{ enabled: false }"
          show-header-overflow="tooltip" @current-change="handleCurrentChange">
          <template v-if="!isMobile">
            <vxe-column type="seq" title="序号" width="54" :seq-method="seqMethod" />
            <vxe-column field="title" title="任务名称" min-width="208">
              <template #default="{ row }">
                <div class="title" :title="row.title">{{ row.title }}</div>
                <div class="meta">{{ sourceLabel(row.source) }} #{{ row.recordId }}</div>
              </template>
            </vxe-column>
            <vxe-column field="source" title="执行身份" width="100">
              <template #default="{ row }">{{ actor(row.source) }}</template>
            </vxe-column>
            <vxe-column field="state" title="状态" width="114">
              <template #default="{ row }"><dict-value :dict-type="DICT_TYPE.AI_TASK_STATE" :value="row.state" /></template>
            </vxe-column>
            <vxe-column field="stage" title="当前阶段与进度" min-width="224">
              <template #default="{ row }"><TaskStage :row="row" /></template>
            </vxe-column>
            <vxe-column field="createdAt" title="提交时间" width="172">
              <template #default="{ row }">{{ formatDateTime(row.createdAt, true) }}</template>
            </vxe-column>
            <vxe-column field="finishedAt" title="耗时" width="100">
              <template #default="{ row }">{{ elapsed(row, asOf) }}</template>
            </vxe-column>
          </template>
          <vxe-column :title="isMobile ? '任务与进度' : '详情与结果'" :fixed="isMobile ? undefined : 'right'"
            :width="isMobile ? undefined : 206" :show-overflow="false">
            <template #default="{ row }">
              <div v-if="isMobile" class="mobile-row">
                <div class="mobile-head">
                  <strong>{{ row.title }}</strong>
                  <dict-value :dict-type="DICT_TYPE.AI_TASK_STATE" :value="row.state" />
                </div>
                <div class="meta">{{ sourceLabel(row.source) }} #{{ row.recordId }} · {{ actor(row.source) }}</div>
                <TaskStage :row="row" />
                <div class="meta">{{ formatDateTime(row.createdAt, true) }} 提交 · {{ elapsed(row, asOf) }}</div>
              </div>
              <div class="entry">
                <el-button link type="primary" @click.stop="openDetail(row)">详情</el-button>
                <TaskActions :row="row" @draft="openDraft" @run="openRun" />
              </div>
            </template>
          </vxe-column>
          <template #empty>
            <el-empty :image-size="70" :description="emptyText">
              <el-button v-if="failed" @click="getList">重新加载</el-button>
              <el-button v-else-if="filtered" @click="reset">清除筛选</el-button>
            </el-empty>
          </template>
        </vxe-table>
        <TablePagination v-model:page-num="pageNum" v-model:page-size="pageSize" :total="total" @change="getList" />
      </el-card>
      <TaskDetailDrawer v-if="selected && showing" v-model="showing" :row="selected"
        @change="getList" @revoked="clearLinkedViews" @draft="openDraft" @run="openRun" />
      <BotDraftDialog v-if="draft && viewing" v-model="viewing" :row="draft" />
      <RunDetailDrawer v-if="active" :key="context" ref="drawer" />
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useRoute } from 'vue-router'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { taskCenterApi, type TaskCenterPage, type TaskCenterQuery, type TaskRow, type TaskView } from '@/api/ai/taskCenter'
import type { ScheduleId } from '@/api/ai/schedule'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { DICT_TYPE } from '@/constants/dict'
import { useUserStore } from '@/stores/user'
import { formatDateTime } from '@/utils/dateFormat'
import RunDetailDrawer from '../agent/run/components/RunDetailDrawer.vue'
import TaskActions from './components/TaskActions.vue'
import TaskDetailDrawer from './components/TaskDetailDrawer.vue'
import TaskStage from './components/TaskStage.vue'
import BotDraftDialog from './components/BotDraftDialog.vue'
import { actor, elapsed, views } from './presentation'

defineOptions({ name: 'AiTaskCenter' })
const user = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const ready = ref(false)
const allowed = computed(() => !enabled.value || !!user.tenantId)
const { isMobile } = useResponsive()
const { dictData: sources, getDictLabel: sourceLabel } = useDict(DICT_TYPE.AI_TASK_SOURCE)
const { dictData: states } = useDict(DICT_TYPE.AI_TASK_STATE)
const { tableHeight } = useTableHeight()
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const { handleCurrentChange, clearCurrentRow } = useTableCurrentRow<TaskRow>(tableRef, isMobile)
// 自动化中心只可预选定时执行视图，记录范围和详情权限仍由任务中心判定。
const route = useRoute()
const scheduledEntry = computed(() => route.path === '/ai/task-center' && route.query.view === 'SCHEDULED')
const view = ref<TaskView>(scheduledEntry.value ? 'SCHEDULED' : 'MINE')
const pageNum = ref(1)
const pageSize = ref(20)
const { seqMethod } = useTableSeq({ currentPage: pageNum, pageSize })
const filters = reactive({ source: '', state: '', startDate: '', endDate: '' })
const applied = ref<Partial<TaskCenterQuery>>({})
const rows = ref<(TaskRow & { key: string })[]>([])
const counts = ref<TaskCenterPage['counts']>()
const total = ref(0)
const asOf = ref(Date.now())
const loading = ref(false)
const failed = ref(false)
const active = ref(true)
const drawer = ref<InstanceType<typeof RunDetailDrawer>>()
const selected = ref<TaskRow>()
const showing = ref(false)
const draft = ref<TaskRow>()
const viewing = ref(false)
const context = ref(0)
const hint = computed(() => views.find(item => item.id === view.value)?.hint)
const filtered = computed(() => Object.values(applied.value).some(Boolean))
const emptyText = computed(() => failed.value ? '任务加载失败，请检查网络和访问权限'
  : filtered.value ? '当前视图没有符合条件的记录' : view.value === 'PENDING' ? '暂无需要你审批的待办' : '暂无可见记录')
let pending: AbortController | undefined

function badge(id: TaskView) {
  return counts.value?.[id.toLowerCase() as keyof TaskCenterPage['counts']] ?? '—'
}

function openDetail(row: TaskRow) {
  selected.value = row
  showing.value = true
}
function openDraft(row: TaskRow) {
  draft.value = row
  viewing.value = true
}
function openRun(id: ScheduleId) {
  void drawer.value?.open(id)
}

// 视图、翻页和身份切换可能连续发起查询。每次仅接受最后一次请求的列表和统计。
async function getList(): Promise<void> {
  pending?.abort()
  clearCurrentRow()
  if (!active.value || !ready.value || !allowed.value) return
  const request = new AbortController()
  pending = request
  failed.value = false
  loading.value = true
  try {
    const data = await taskCenterApi.list({
      ...applied.value, view: view.value, pageNum: pageNum.value, pageSize: pageSize.value
    }, request.signal)
    if (request.signal.aborted) return
    const last = Math.max(1, Math.ceil(Number(data.total) / pageSize.value))
    if (pageNum.value > last) {
      pageNum.value = last
      return getList()
    }
    // 编号仅在来源内部唯一，调度重试同样有独立的执行编号。
    rows.value = data.records.map(row => ({ ...row, key: [user.tenantId, row.source, row.recordId].join(':') }))
    total.value = Number(data.total)
    counts.value = data.counts
    asOf.value = Date.now()
  } catch {
    if (!request.signal.aborted) {
      rows.value = []
      counts.value = undefined
      total.value = 0
      failed.value = true
    }
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

function switchView(id: TaskView) {
  view.value = id
  pageNum.value = 1
  void getList()
}
function search() {
  const { source, state, startDate, endDate } = filters
  if (startDate && endDate && startDate > endDate) {
    ElMessage.warning('开始日期不能晚于结束日期')
    return
  }
  applied.value = { source: source || undefined, state: state || undefined,
    startDate: startDate || undefined, endDate: endDate || undefined }
  switchView(view.value)
}
function reset() {
  Object.assign(filters, { source: '', state: '', startDate: '', endDate: '' })
  search()
}

// 清理缓存页和已打开的正文，避免上个身份的内容在新租户请求返回之前短暂可见。
function clearLinkedViews() {
  context.value++
  viewing.value = false
  draft.value = undefined
}
function clear() {
  pending?.abort()
  clearLinkedViews()
  showing.value = false
  selected.value = undefined
  rows.value = []
  total.value = 0
  counts.value = undefined
  loading.value = false
  failed.value = false
}
watch([() => user.tenantId, () => user.userInfo?.userId, () => user.userInfo?.permissions], () => {
  clear()
  view.value = 'MINE'
  reset()
}, { flush: 'sync' })
watch(scheduledEntry, scheduled => {
  if (scheduled) {
    view.value = 'SCHEDULED'
    reset()
  }
})
watch([tableRef, toolbarRef], ([table, toolbar]) => {
  if (table && toolbar) table.connect(toolbar)
}, { flush: 'post' })
onMounted(async () => {
  await loadIfNeeded()
  ready.value = true
  await nextTick()
  void getList()
})
onActivated(() => {
  if (active.value) return
  active.value = true
  void getList()
})
function leave() {
  active.value = false
  clear()
}
onBeforeUnmount(leave)
onDeactivated(leave)
</script>

<style scoped lang="scss">
.views {
  display: flex;
  gap: 22px;
  flex-wrap: wrap;
  border-bottom: 1px solid var(--el-border-color-lighter);
  button {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    gap: 6px;
    padding: 3px 0 12px;
    border: none;
    border-bottom: 2px solid transparent;
    background: none;
    font: inherit;
    font-size: 14px;
    color: var(--el-text-color-regular);
    cursor: pointer;
    &[aria-pressed=true], &:hover { color: var(--el-color-primary); }
    &[aria-pressed=true] { border-color: currentColor; font-weight: 600; }
    span { border-radius: 6px; background: var(--el-fill-color); font-size: 12px; padding: 1px 6px; }
  }
}
.filters {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 12px;
  :deep(.el-form-item) { margin: 0; }
  :deep(.el-select) { width: 150px; }
  :deep(.el-date-editor.el-input) { width: 162px; }
  .sep { margin: 0 6px; color: var(--el-text-color-secondary); }
}
.title { padding-top: 4px; font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hint, .meta { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.65; }
.title + .meta { padding-bottom: 4px; }
.entry { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 10px; }
.entry > .el-button { font-size: 13px; }
.mobile-row {
  overflow-wrap: anywhere;
  white-space: normal;
  margin: 6px 0;
  .mobile-head { display: flex; justify-content: space-between; align-items: start; gap: 8px; }
}
@media (max-width: 768px) {
  .views {
    display: grid;
    grid-template-columns: 1fr 1fr 1.24fr;
    gap: 6px 4px;
    button { font-size: 13px; padding: 5px 0; gap: 4px; }
  }
  .filters {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    :deep(.el-select) { width: 100%; }
    .dates { grid-column: 1 / -1; }
    :deep(.el-date-editor.el-input) { flex: 1; width: 0; }
  }
  .hint { display: block; max-width: calc(100vw - 118px); white-space: normal; }
}
</style>
