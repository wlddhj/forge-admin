<template>
  <div class="app-container evaluation">
    <el-result v-if="ready && !allowed" icon="warning" title="请先切换到具体租户" />
    <el-card v-else class="table-card" shadow="never">
      <vxe-toolbar ref="toolbarRef" :custom="!isMobile">
        <template #buttons>
          <div class="tabs">
            <el-radio-group v-if="canReport" :model-value="tab" @change="switchTab">
              <el-radio-button value="sets">评测集</el-radio-button>
              <el-radio-button value="batches">评测报告</el-radio-button>
            </el-radio-group>
            <el-select v-if="reports" v-model="pilotState" clearable placeholder="发布状态" aria-label="发布状态"
              :style="{ width: isMobile ? '104px' : '140px' }" @change="filterReports">
              <el-option v-for="state in states" :key="state.dictValue" :value="state.dictValue" :label="state.dictLabel" />
            </el-select>
            <el-button v-if="!reports && hasPermission('ai:evaluation:edit')" type="primary" @click="edit()">新建评测集</el-button>
          </div>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-refresh" title="刷新" style="margin-right: 8px" @click="getList()" />
        </template>
      </vxe-toolbar>
      <vxe-table id="aiEvaluationTable" :key="tab" ref="tableRef"
        :data="rows" :loading="loading" :height="tableHeight" :custom-config="{ mode: 'modal' }"
        :row-config="{ keyField: 'id', isCurrent: true, isHover: true }" :column-config="{ resizable: true }"
        border="none" stripe :show-overflow="false" :scroll-x="{ enabled: false }" :scroll-y="{ enabled: false }"
        show-header-overflow="tooltip" @current-change="handleCurrentChange">
        <template v-if="!isMobile">
          <vxe-column type="seq" title="序号" width="56" :seq-method="seqMethod" />
          <vxe-column field="name" title="评测集 / 版本" min-width="190">
            <template #default="{ row }">
              <strong>{{ row.name }}</strong> <span class="version">v{{ row.revision }}</span>
              <div v-if="reports" class="meta">批次 #{{ row.id }} · 任务 #{{ row.taskId }}</div>
            </template>
          </vxe-column>
          <vxe-column field="scenario" title="场景" width="144">
            <template #default="{ row }">{{ row.scenarioName || row.scenario }}</template>
          </vxe-column>
          <vxe-column v-if="!reports" field="sampleCount" title="样本数" width="90" />
          <vxe-column v-if="!reports" field="fingerprint" title="版本指纹" min-width="134">
            <template #default="{ row }"><code :title="row.fingerprint">{{ row.fingerprint.slice(0, 12) }}</code></template>
          </vxe-column>
          <template v-if="reports">
            <vxe-column field="factor" title="对照因素" width="108">
              <template #default="{ row }"><dict-value :dict-type="DICT_TYPE.AI_EVALUATION_FACTOR" :value="row.factor" /></template>
            </vxe-column>
            <vxe-column field="state" title="执行进度" min-width="152">
              <template #default="{ row }">
                <span v-if="row.state === 'ARCHIVED'">任务已归档</span>
                <template v-else>
                  <dict-value :dict-type="DICT_TYPE.AI_TASK_STATE" :value="row.state" />
                  <span class="meta"> {{ row.completed }} / {{ row.sampleCount * 2 }} 次</span>
                </template>
              </template>
            </vxe-column>
            <vxe-column field="pilotState" title="发布状态" width="102">
              <template #default="{ row }"><dict-value :dict-type="DICT_TYPE.AI_EVALUATION_PILOT" :value="row.pilotState" /></template>
            </vxe-column>
          </template>
          <vxe-column field="createdAt" title="创建时间" width="178">
            <template #default="{ row }">{{ formatDateTime(row.createdAt, true) }}</template>
          </vxe-column>
        </template>
        <vxe-column :title="isMobile ? (reports ? '报告与进度' : '评测集与版本') : '操作'"
          :fixed="isMobile ? undefined : 'right'" :width="isMobile ? undefined : reports ? 100 : 164">
          <template #default="{ row }">
            <template v-if="isMobile">
              <div><strong>{{ row.name }}</strong> <span class="version">v{{ row.revision }}</span></div>
              <div class="meta">{{ row.sampleCount }} 个样本 · {{ formatDateTime(row.createdAt, true) }}</div>
              <div v-if="reports" class="tabs">
                #{{ row.id }}
                <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_FACTOR" :value="row.factor" />
                <span v-if="row.state === 'ARCHIVED'">任务已归档</span>
                <template v-else>
                  <dict-value :dict-type="DICT_TYPE.AI_TASK_STATE" :value="row.state" />
                  {{ row.completed }}/{{ row.sampleCount * 2 }}
                </template>
                <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_PILOT" :value="row.pilotState" />
              </div>
              <span v-else class="meta">{{ row.scenarioName || row.scenario }}</span>
            </template>
            <el-button v-if="reports" type="primary" link @click.stop="open(row.id)">查看报告</el-button>
            <template v-else>
              <el-button v-if="canRun()" link type="primary" @click.stop="run(row)">发起评测</el-button>
              <el-button v-if="hasPermission('ai:evaluation:edit')" link type="primary" @click.stop="edit(row)">修订</el-button>
            </template>
          </template>
        </vxe-column>
        <template #empty>
          <el-empty :image-size="76" :description="failed ? '加载失败，请刷新重试' : reports ? '暂无符合条件的评测报告' : '暂无评测集，可从流程巡检或合同评审示例开始'" />
        </template>
      </vxe-table>
      <TablePagination v-model:page-num="pageNum" v-model:page-size="pageSize" :total="total" @change="getList()" />
    </el-card>
    <DatasetDialog v-if="editing" v-model="editing" :row="selected" @success="switchTab('sets')" />
    <RunDialog v-if="running && selected" v-model="running" :row="selected" @success="submitted" />
    <ReportDrawer v-if="showing && canReport" :id="batchId" :key="batchId" v-model="showing"
      @success="getList" @rerun="submitted" />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { evaluationApi, type Batch, type SetRow, type Ticket } from '@/api/ai/evaluation'
import { agentTaskApi } from '@/api/ai/agentTask'
import { useTaskResult } from '@/composables/useTaskResult'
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
import { active, canRun } from './evaluation'
import DatasetDialog from './components/DatasetDialog.vue'
import RunDialog from './components/RunDialog.vue'
import ReportDrawer from './components/ReportDrawer.vue'

defineOptions({ name: 'AiEvaluation' })
const user = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const allowed = computed(() => !enabled.value || !!user.tenantId)
const ready = ref(false)
const { isMobile } = useResponsive()
const { tableHeight } = useTableHeight()
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const { handleCurrentChange, clearCurrentRow } = useTableCurrentRow<SetRow | Batch>(tableRef, isMobile)
const pageNum = ref(1)
const pageSize = ref(20)
const { seqMethod } = useTableSeq({ currentPage: pageNum, pageSize })
const total = ref(0)
const rows = ref<(SetRow | Batch)[]>([])
const tab = ref<'sets' | 'batches'>('sets')
const reports = computed(() => tab.value === 'batches')
const pilotState = ref<string>()
const { dictData: states } = useDict(DICT_TYPE.AI_EVALUATION_PILOT)
const canReport = computed(() => hasPermission('ai:evaluation:report'))
const loading = ref(false)
const failed = ref(false)
const selected = ref<SetRow>()
const batchId = ref('')
const showing = ref(false)
const editing = ref(false)
const running = ref(false)
let visible = true
let pending: AbortController | undefined
let timer: ReturnType<typeof setTimeout> | undefined

/** 仅在报告列表有进行中的评测时刷新，打开抽屉后由抽屉独立刷新。 */
async function getList(background = false) {
  clearTimeout(timer)
  pending?.abort()
  if (!allowed.value || !ready.value || !visible) return
  const request = new AbortController()
  pending = request
  loading.value = !background
  try {
    const page = reports.value
      ? await evaluationApi.batches(pageNum.value, pageSize.value, request.signal, pilotState.value)
      : await evaluationApi.sets(pageNum.value, pageSize.value, request.signal)
    if (request.signal.aborted) return
    rows.value = page.records
    total.value = Number(page.total)
    failed.value = false
    if (!background) clearCurrentRow()
    if (!showing.value && reports.value && (page.records as Batch[]).some(active)) {
      timer = setTimeout(() => void getList(true), 4000)
    }
  } catch {
    if (!request.signal.aborted) {
      rows.value = []
      total.value = 0
      failed.value = true
    }
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

function filterReports() {
  pageNum.value = 1
  void getList()
}

function switchTab(value: unknown) {
  pilotState.value = undefined
  tab.value = value === 'batches' && canReport.value ? 'batches' : 'sets'
  pageNum.value = 1
  rows.value = []
  total.value = 0
  void getList()
}
function edit(row?: SetRow) {
  selected.value = row
  editing.value = true
}
function run(row: SetRow) {
  selected.value = row
  running.value = true
}
function open(id: string) {
  clearTimeout(timer)
  batchId.value = id
  showing.value = true
}
function submitted(ticket: Ticket) {
  if (!canReport.value) return
  open(ticket.batchId)
  switchTab('batches')
}

// 从任务中心进入时，先核实任务类型及归属，再按报告权限读取批次。
const { result } = useTaskResult('ai-evaluation', (task, signal) => agentTaskApi.result<Ticket>(task.id, signal))
watch(result, value => { if (value && visible) submitted(value.data) })
watch(showing, value => { if (!value && visible && reports.value) void getList() })
watch([tableRef, toolbarRef], ([table, toolbar]) => {
  if (table && toolbar) table.connect(toolbar)
}, { flush: 'post' })

function clear() {
  pending?.abort()
  clearTimeout(timer)
  showing.value = editing.value = running.value = loading.value = false
  selected.value = undefined
  rows.value = []
  total.value = 0
}
watch([() => user.tenantId, () => user.userInfo?.userId, () => user.userInfo?.permissions], () => {
  clear()
  switchTab('sets')
}, { flush: 'sync' })
onMounted(async () => {
  await loadIfNeeded()
  ready.value = true
  await nextTick()
  void getList()
})
onActivated(() => {
  if (visible) return
  visible = true
  void getList()
})
function leave() {
  visible = false
  clear()
}
onBeforeUnmount(leave)
onDeactivated(leave)
</script>

<style scoped>
.tabs { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.meta { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.8; }
.version { color: var(--el-text-color-secondary); margin-left: 4px; }
strong { overflow-wrap: anywhere; }
</style>
