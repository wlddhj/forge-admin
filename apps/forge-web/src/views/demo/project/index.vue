<template>
  <div class="app-container">
    <!-- 搜索栏 -->
    <el-card shadow="never" class="search-card">
      <el-form :model="queryParams" inline>
        <el-form-item label="项目名称">
          <el-input v-model="queryParams.projectName" placeholder="请输入项目名称" clearable />
        </el-form-item>
        <el-form-item label="审批状态">
          <el-select v-model="queryParams.approveStatus" placeholder="请选择" clearable style="width: 140px">
            <el-option v-for="item in statusOptions" :key="item.dictValue" :label="item.dictLabel" :value="item.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="canFilterPending">
          <el-checkbox v-model="queryParams.pendingForMe" @change="handleQuery">待我审批</el-checkbox>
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
          <el-button v-permission="'demo:project:add'" type="primary" @click="dialogVisible = true">
            <el-icon><Plus /></el-icon>提交立项
          </el-button>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-repeat" @click="handleReset" />
        </template>
      </vxe-toolbar>

      <vxe-table
        id="projectTable"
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
        <vxe-column type="seq" title="序号" width="60" align="center" />
        <vxe-column field="projectName" title="项目名称" min-width="180">
          <template #default="{ row }">
            <el-button v-if="canViewDetail" link type="primary" @click.stop="openDetail(row)">
              {{ row.projectName }}
            </el-button>
            <span v-else>{{ row.projectName }}</span>
          </template>
        </vxe-column>
        <vxe-column field="processNo" title="审批编号" width="208">
          <template #default="{ row }">
            <WorkflowApprovalLink :row="row" permission="demo:project:query" @open="approvalRef?.open($event)" />
          </template>
        </vxe-column>
        <vxe-column field="totalAmount" title="项目金额" width="130" align="right">
          <template #default="{ row }">{{ formatCny(row.totalAmount) }}</template>
        </vxe-column>
        <vxe-column field="projectDate" title="立项日期" width="120">
          <template #default="{ row }">{{ formatDate(row.projectDate) }}</template>
        </vxe-column>
        <vxe-column field="bidOpeningTime" title="开标时间" width="180">
          <template #default="{ row }">{{ formatDateTime(row.bidOpeningTime, true) }}</template>
        </vxe-column>
        <vxe-column field="bidderCount" title="参标单位数" width="110" align="right">
          <template #default="{ row }">{{ row.bidderCount ?? '-' }}</template>
        </vxe-column>
        <vxe-column field="bizUser" title="责任人" width="110" />
        <vxe-column field="deptName" title="责任部门" width="120" />
        <vxe-column field="approveStatus" title="审批状态" width="100" align="center">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.DEMO_PROJECT_STATUS" :value="row.approveStatus" />
          </template>
        </vxe-column>
        <vxe-column field="currentNodeName" title="当前节点" min-width="175">
          <template #default="{ row }">
            <el-tag v-if="row.pendingForMe" type="warning" size="small">待我审批</el-tag>
            {{ row.currentNodeName || '-' }}
          </template>
        </vxe-column>
        <vxe-column title="提交时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
        </vxe-column>
        <vxe-column title="审批完成时间" width="170">
          <template #default="{ row }">{{ row.approveTime ? formatDateTime(row.approveTime) : '-' }}</template>
        </vxe-column>
        <vxe-column title="操作" width="80" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.cancelable"
              v-permission="'demo:project:edit'"
              type="danger" link size="small" @click.stop="handleCancel(row)"
            >
              撤销
            </el-button>
          </template>
        </vxe-column>
      </vxe-table>

      <TablePagination v-model:page-num="queryParams.pageNum"
        v-model:page-size="queryParams.pageSize" :total="total"
        @change="getList" />
    </el-card>

    <ProjectDetailDrawer v-model="detailVisible" :project-id="detailId" />
    <ProjectFormDialog v-model="dialogVisible" @success="handleQuery" />
    <WorkflowApprovalEntry ref="approvalRef" biz-type="project" @success="getList" @refresh="getList" />
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { useTableHeight } from '@/composables/useTableHeight'
import TablePagination from '@/components/TablePagination.vue'
import { useTableSeq } from '@/composables/useTableSeq'
import { formatDate, formatDateTime } from '@/utils/dateFormat'
import { formatCny } from '@/utils/amountFormat'
import WorkflowApprovalEntry from '@/views/workflow/components/WorkflowApprovalEntry.vue'
import WorkflowApprovalLink from '@/views/workflow/components/WorkflowApprovalLink.vue'
import ProjectDetailDrawer from './components/ProjectDetailDrawer.vue'
import ProjectFormDialog from './components/ProjectFormDialog.vue'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'
import { hasAllPermissions, hasPermission } from '@/directives/permission'
import { projectApi } from '@/api/demo/project'
import type { ProjectItem } from '@/types/project'

defineOptions({ name: 'ProjectApproval' })

const approvalRef = ref<InstanceType<typeof WorkflowApprovalEntry>>()
const { dictData: statusOptions } = useDict(DICT_TYPE.DEMO_PROJECT_STATUS)
const canFilterPending = computed(() => hasAllPermissions([
  'demo:project:query', 'workflow:instance:query', 'workflow:task:query', 'workflow:task:complete'
]))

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
  getList()
})

// ========== 列表 ==========
const loading = ref(false)
const tableData = ref<ProjectItem[]>([])
const total = ref(0)
const queryParams = reactive({
  pageNum: 1,
  pageSize: 20,
  projectName: undefined as string | undefined,
  approveStatus: undefined as string | undefined,
  pendingForMe: false
})

// 防止回写后的补查与手动筛选乱序返回覆盖最新一页。
let listRequest = 0
const getList = async () => {
  const request = ++listRequest
  loading.value = true
  try {
    const data = await projectApi.page(queryParams)
    if (request !== listRequest) return
    tableData.value = data.list
    total.value = data.total
  } finally {
    if (request === listRequest) loading.value = false
  }
}

const handleQuery = () => {
  queryParams.pageNum = 1
  getList()
}

const handleReset = () => {
  queryParams.projectName = undefined
  queryParams.approveStatus = undefined
  queryParams.pendingForMe = false
  handleQuery()
}

// 项目名称打开业务详情，审批编号仍走原有的工作流入口。
const canViewDetail = computed(() => hasPermission('demo:project:query'))
const detailVisible = ref(false)
const detailId = ref('')
function openDetail(row: ProjectItem) {
  detailId.value = row.id
  detailVisible.value = true
}

// ========== 提交立项 ==========
const dialogVisible = ref(false)

const handleCancel = async (row: ProjectItem) => {
  await ElMessageBox.confirm(`确定撤销「${row.projectName}」的审批流程？`, '提示', { type: 'warning' })
  await projectApi.cancel(row.id)
  ElMessage.success('撤销已提交，状态将随流程事件更新')
  getList()
}
</script>
