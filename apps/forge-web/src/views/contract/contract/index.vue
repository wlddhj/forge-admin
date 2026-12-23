<template>
  <div class="app-container">
    <div class="aside-tree-layout">
    <!-- 左侧分类树（点击筛选，选父含子孙） -->
    <CategoryAsideTree v-if="showCategories" v-model="queryParams.categoryId" @select="handleQuery" />

    <div class="aside-main" :class="{ 'with-categories': showCategories }">
    <!-- 搜索栏 -->
    <el-card shadow="never" class="search-card">
      <el-form :model="queryParams" inline>
        <el-form-item label="合同标题">
          <el-input v-model="queryParams.title" placeholder="请输入合同标题" clearable />
        </el-form-item>
        <el-form-item label="合同编号">
          <el-input v-model="queryParams.contractNo" placeholder="如 CT-LD-20261116-0001" clearable />
        </el-form-item>
        <el-form-item v-if="!reviewMode" label="状态">
          <el-select v-model="queryParams.status" placeholder="请选择" clearable style="width: 120px">
            <el-option
              v-for="item in statusOptions"
              :key="item.dictValue"
              :label="item.dictLabel"
              :value="Number(item.dictValue)"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery"><el-icon><Search /></el-icon>搜索</el-button>
          <el-button @click="handleReset"><el-icon><Refresh /></el-icon>重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 数据表格 -->
    <el-card shadow="never" class="table-card">
      <vxe-toolbar ref="toolbarRef" custom>
        <template #buttons>
          <template v-if="reviewMode">
            <strong>选择待评审草稿</strong>
            <el-button type="primary" link @click="exitReview">返回合同列表</el-button>
          </template>
          <el-button v-else-if="hasPermission('contract:contract:create')" type="primary" @click="openForm(null)">
            <el-icon><Plus /></el-icon>新建合同
          </el-button>
          <el-button v-if="businessAi.enabled && !reviewMode" @click="router.push('/my/agent-todos')">我的 Agent 待办</el-button>
          <el-button v-if="!reviewMode && hasPermission('contract:contract:export')" @click="handleExport">
            <el-icon><Download /></el-icon>导出清单
          </el-button>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-repeat" @click="handleReset" />
        </template>
      </vxe-toolbar>

      <vxe-table
        id="contractTable"
        ref="tableRef"
        :custom-config="{ mode: 'modal' }"
        :data="tableData"
        :height="tableHeight"
        :loading="loading"
        :seq-config="{ seqMethod }"
        :row-config="{ isCurrent: true, isHover: true }"
        :column-config="{ resizable: true }"
        border="none"
        stripe
        show-overflow="tooltip"
        show-header-overflow="tooltip"
      >
        <vxe-column v-if="!(reviewMode && isMobile)" type="seq" title="序号" width="60" align="center" />
        <vxe-column v-if="!(reviewMode && isMobile)" field="contractNo" title="合同编号" width="200">
          <template #default="{ row }">{{ row.contractNo || '-' }}</template>
        </vxe-column>
        <vxe-column v-if="!reviewMode" field="processNo" title="审批编号" width="208">
          <template #default="{ row }">
            <WorkflowApprovalLink :row="row" permission="contract:contract:list" @open="approvalRef?.open($event)" />
          </template>
        </vxe-column>
        <vxe-column field="title" title="合同标题" min-width="180" />
        <vxe-column title="分类" width="110" align="center">
          <template #default="{ row }">{{ row.categoryName || '-' }}</template>
        </vxe-column>
        <vxe-column title="模板" width="150">
          <template #default="{ row }">
            {{ row.templateName ? `${row.templateName}·v${row.templateVersionNo}` : '-' }}
          </template>
        </vxe-column>
        <vxe-column field="remark" title="备注" min-width="140">
          <template #default="{ row }">{{ row.remark || '-' }}</template>
        </vxe-column>
        <vxe-column title="状态" width="90" align="center">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.CONTRACT_STATUS" :value="row.status" />
          </template>
        </vxe-column>
        <vxe-column title="创建时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
        </vxe-column>
        <vxe-column title="操作" :width="reviewMode ? 130 : businessAi.enabled ? 340 : 250" fixed="right">
          <template #default="{ row }">
            <!-- 可切换的操作列由 Vue 管理节点，避免权限指令移除节点后无法更新缓存表格。 -->
            <el-button v-if="hasPermission('contract:contract:list')" type="primary" link size="small"
              @click.stop="openDetail(row)">
              详情
            </el-button>
            <el-button v-if="businessAi.enabled && reviewMode && row.status === 0 && hasPermission('contract:contract:review')"
              type="primary" link size="small" @click.stop="review(row)">
              AI 评审
            </el-button>
            <template v-if="!reviewMode">
              <el-button v-if="isEditableStatus(row.status) && hasPermission('contract:contract:update')"
                type="primary" link size="small" @click.stop="openForm(row)">
                {{ row.status === 0 ? '编辑' : '重新编辑' }}
              </el-button>
              <el-button v-if="businessAi.enabled && row.status === 0 && hasPermission('contract:contract:update')"
                type="primary" link size="small" @click.stop="proposeTitle(row)">
                AI 标题建议
              </el-button>
              <el-button v-if="isEditableStatus(row.status) && hasPermission('contract:contract:submit')"
                type="success" link size="small" @click.stop="submit(row)">
                提交审批
              </el-button>
              <el-button v-if="hasPermission('contract:contract:print')"
                type="warning" link size="small" @click.stop="printRow(row)">
                打印
              </el-button>
              <el-button v-if="row.status === 0 && hasPermission('contract:contract:delete')"
                type="danger" link size="small" @click.stop="remove(row)">
                删除
              </el-button>
            </template>
          </template>
        </vxe-column>
      </vxe-table>

      <TablePagination v-model:page-num="queryParams.pageNum"
        v-model:page-size="queryParams.pageSize" :total="total"
        @change="getList" />
    </el-card>

    <!-- 新建/编辑草稿 -->
    <ContractForm v-model="formVisible" :contract="editing" @success="getList" />
    <!-- 详情抽屉 -->
    <ContractReviewReportDialog v-if="taskReport" v-model="reportVisible" :view="taskReport.data"
      :contract-title="taskReport.task.title" :task-id="taskReport.task.id" :created-at="taskReport.task.createTime"
      from-center @closed="taskReport = undefined" />
    <ContractTitleDialog v-if="businessAi.enabled && titleVisible && titleTarget" v-model="titleVisible"
      :contract-id="titleTarget.id" />
    <ContractReviewDialog v-if="businessAi.enabled && reviewVisible && reviewRow" v-model="reviewVisible"
      :contract-id="reviewRow.id" :contract-title="reviewRow.title" :draft="reviewRow.status === 0" />
    <ContractDetail ref="detailRef" v-model="detailVisible" :contract-id="detailId"
      @updated="getList" @approval="approvalRef?.open($event)" />
    <WorkflowApprovalEntry ref="approvalRef" biz-type="contract" @success="refreshApproval" @refresh="refreshApproval" />
    <!-- 列表行直接打印 -->
    <PrintDialog v-model="printVisible" :contract-id="printId" />
    </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { watch, computed, onDeactivated, onMounted, reactive, ref } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { useRouter } from 'vue-router'
import { useApplicationEntry } from '@/composables/useApplicationEntry'
import { useTaskResult } from '@/composables/useTaskResult'
import ContractReviewReportDialog from './components/ContractReviewReportDialog.vue'
import { hasPermission } from '@/directives/permission'
import { useResponsive } from '@/composables/useResponsive'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { formatDateTime } from '@/utils/dateFormat'
import CategoryAsideTree from '@/views/contract/components/CategoryAsideTree.vue'
import TablePagination from '@/components/TablePagination.vue'
import { contractApi } from '@/api/contract/contract'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'
import { isEditableStatus, type ContractItem } from '@/types/contract'
import ContractForm from './components/ContractForm.vue'
import WorkflowApprovalLink from '@/views/workflow/components/WorkflowApprovalLink.vue'
import WorkflowApprovalEntry from '@/views/workflow/components/WorkflowApprovalEntry.vue'
import ContractDetail from './components/ContractDetail.vue'
import ContractTitleDialog from './components/ContractTitleDialog.vue'
import ContractReviewDialog from './components/ContractReviewDialog.vue'
import PrintDialog from './components/PrintDialog.vue'

const businessAi = useBusinessAiStore()
defineOptions({ name: 'ContractContract' })

const router = useRouter()
const { isMobile } = useResponsive()
// 单独挂载标题输入，开关失效时只撤下此弹窗，不影响其他确认框。
const titleTarget = ref<ContractItem>()
const titleVisible = ref(false)

function proposeTitle(row: ContractItem) {
  if (!businessAi.enabled) return
  titleTarget.value = row
  titleVisible.value = true
}

const { dictData: statusOptions } = useDict(DICT_TYPE.CONTRACT_STATUS)

const { tableHeight } = useTableHeight()
const tableRef = ref<VxeTableInstance | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)

const pageNumRef = computed(() => queryParams.pageNum)
const pageSizeRef = computed(() => queryParams.pageSize)
const { seqMethod } = useTableSeq({ currentPage: pageNumRef, pageSize: pageSizeRef })

onMounted(() => {
  if (tableRef.value && toolbarRef.value) {
    tableRef.value.connect(toolbarRef.value)
  }
  if (!fromApplication.value) getList()
})

// ========== 列表 ==========
const loading = ref(false)
const tableData = ref<ContractItem[]>([])
const total = ref(0)
const queryParams = reactive({
  pageNum: 1,
  pageSize: 20,
  title: undefined as string | undefined,
  contractNo: undefined as string | undefined,
  categoryId: undefined as string | undefined,
  status: undefined as number | undefined
})

// 防止回写后的补查与手动筛选乱序返回覆盖最新一页。
let listRequest = 0
const getList = async () => {
  const request = ++listRequest
  loading.value = true
  try {
    const data = await contractApi.page(queryParams)
    if (request !== listRequest) return
    tableData.value = data.list
    total.value = data.total
  } finally {
    if (request === listRequest) loading.value = false
  }
}

const approvalRef = ref<InstanceType<typeof WorkflowApprovalEntry>>()
const detailRef = ref<InstanceType<typeof ContractDetail>>()

// 合同列表和详情使用同一个审批入口。仅在详情仍打开时同步刷新单据。
function refreshApproval() {
  void getList()
  if (detailVisible.value) void detailRef.value?.loadDetail()
}

const handleQuery = () => {
  queryParams.pageNum = 1
  getList()
}

const handleReset = () => {
  queryParams.title = undefined
  queryParams.contractNo = undefined
  queryParams.status = reviewMode.value ? 0 : undefined
  handleQuery()
}

// ========== 表单 / 详情 / 打印 ==========
const formVisible = ref(false)
const editing = ref<ContractItem | null>(null)
const detailVisible = ref(false)
const detailId = ref('')
const printVisible = ref(false)
const printId = ref('')

const openForm = (row: ContractItem | null) => {
  editing.value = row
  formVisible.value = true
}

// 合同编号取自已复核的业务范围，原报告接口另行检查合同、任务和最新正文版本。
const { result: taskReport, visible: reportVisible } = useTaskResult('contract-review', (task, signal) =>
  contractApi.reviewReport(task.scope.slice('contract:'.length), task.id, signal))
const reviewMode = ref(false)
let originalQuery: typeof queryParams | undefined
watch(() => businessAi.enabled, enabled => {
  if (enabled) return
  titleVisible.value = false
  reviewVisible.value = false
  reviewRow.value = undefined
  if (reviewMode.value) exitReview()
})
// 分类树另需查询权限。手机选择合同草稿时优先展示标题和评审操作，不留左树占位。
const showCategories = computed(() => hasPermission('contract:category:list') && !(reviewMode.value && isMobile.value))
const reviewVisible = ref(false)
const reviewRow = ref<ContractItem>()

// 离开缓存页面时清除跨页面挂载的评审弹窗和已选对象。
onDeactivated(() => {
  titleVisible.value = false
  reviewVisible.value = false
  reviewRow.value = undefined
})

// 评审入口只展示草稿，用户选择合同后再打开现有评审记录，是否提交仍由本人确认。
const fromApplication = useApplicationEntry('/contract/contract', async (_, current) => {
  if (!businessAi.enabled || !hasPermission('contract:contract:review')) {
    await getList()
    return false
  }
  if (!reviewMode.value) originalQuery = { ...queryParams }
  reviewMode.value = true
  Object.assign(queryParams, { status: 0, pageNum: 1, categoryId: undefined, contractNo: undefined, title: undefined })
  await getList()
  return current() && reviewMode.value
}, undefined, () => { if (!loading.value && !tableData.value.length) void getList() })

function exitReview() {
  reviewMode.value = false
  Object.assign(queryParams, originalQuery)
  originalQuery = undefined
  void getList()
}

function review(row: ContractItem) {
  reviewRow.value = row
  reviewVisible.value = true
}

const openDetail = (row: ContractItem) => {
  detailId.value = row.id
  detailVisible.value = true
}

const printRow = (row: ContractItem) => {
  printId.value = row.id
  printVisible.value = true
}

// ========== 提交 / 删除 / 导出 ==========
const submit = async (row: ContractItem) => {
  await ElMessageBox.confirm(
    `确定提交「${row.title}」进入审批流程？提交前请确认变量已填写完整`,
    '提示',
    { type: 'warning' }
  )
  await contractApi.submit(row.id)
  ElMessage.success('已提交审批')
  getList()
}

const remove = async (row: ContractItem) => {
  await ElMessageBox.confirm(`确定删除草稿「${row.title}」？`, '提示', { type: 'warning' })
  await contractApi.remove(row.id)
  ElMessage.success('已删除')
  getList()
}

const handleExport = async () => {
  const blob = await contractApi.export({
    title: queryParams.title,
    contractNo: queryParams.contractNo,
    categoryId: queryParams.categoryId,
    status: queryParams.status
  })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `合同清单_${new Date().toISOString().slice(0, 10)}.xlsx`
  a.click()
  URL.revokeObjectURL(url)
}
</script>

<style scoped lang="scss">
// 左树右表布局（本页覆盖全局 .aside-tree-* 样式）：树卡片绝对定位拉伸至布局高度，
// 布局高度完全由右侧主列（表格）决定，树不参与容器高度计算——
// 否则左树高于主列时 useTableHeight 的实测校正被树钉住（delta 恒定），表格高度失准。
// 树底部随主列（表格卡）底部对齐，节点超出时树体内滚动（全局样式已配 height:100% + overflow:auto）
.aside-tree-layout {
  position: relative;

  .aside-tree-card {
    position: absolute;
    top: 0;
    bottom: 0;
    left: 0;
  }

  .aside-main.with-categories {
    margin-left: 232px; // 树宽 220 + 间距 12
  }
}
</style>
