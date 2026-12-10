<template>
  <div class="app-container">
    <!-- 搜索栏 -->
    <el-card shadow="never" class="search-card">
      <!-- 桌面端搜索表单 -->
      <el-form v-if="!isMobile" :model="queryParams" inline>
        <el-form-item label="部门名称">
          <el-input v-model="queryParams.deptName" placeholder="请输入部门名称" clearable />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.status" placeholder="请选择状态" clearable style="width: 120px">
            <el-option
              v-for="item in statusOptions"
              :key="item.dictValue"
              :label="item.dictLabel"
              :value="Number(item.dictValue)"
            />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery">
            <el-icon><Search /></el-icon>
            搜索
          </el-button>
          <el-button @click="handleReset">
            <el-icon><Refresh /></el-icon>
            重置
          </el-button>
        </el-form-item>
      </el-form>

      <!-- 移动端搜索按钮 -->
      <div v-else class="mobile-search-actions">
        <span class="title">部门列表</span>
        <div class="actions">
          <MobileSearchButton :badge-count="activeConditionsCount" @click="searchDrawerVisible = true" />
          <el-button v-if="canImport" @click="importVisible = true">导入</el-button>
          <el-button type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- 移动端搜索抽屉 -->
    <MobileSearchDrawer v-model="searchDrawerVisible" :form-data="queryParams" @search="handleSearchFromDrawer" @reset="handleResetFromDrawer">
      <template #form-items>
        <el-form-item label="部门名称">
          <el-input v-model="queryParams.deptName" placeholder="请输入部门名称" clearable />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.status" placeholder="请选择状态" clearable style="width: 100%">
            <el-option
              v-for="item in statusOptions"
              :key="item.dictValue"
              :label="item.dictLabel"
              :value="Number(item.dictValue)"
            />
          </el-select>
        </el-form-item>
      </template>
    </MobileSearchDrawer>

    <!-- 数据表格 -->
    <el-card shadow="never" class="table-card">
      <!-- vxe-toolbar 工具栏（桌面端） -->
      <vxe-toolbar v-if="!isMobile" ref="toolbarRef" custom>
        <template #buttons>
          <el-button type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
            新增部门
          </el-button>
          <el-button v-if="canImport" @click="importVisible = true">
            <el-icon><Upload /></el-icon>
            导入部门
          </el-button>
          <el-button @click="handleToggleExpand">
            <el-icon><component :is="allExpanded ? 'Fold' : 'Expand'" /></el-icon>
            {{ allExpanded ? '全部折叠' : '全部展开' }}
          </el-button>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-repeat" style="margin-right: 10px" @click="handleReset"></vxe-button>
        </template>
      </vxe-toolbar>

      <!-- vxe-table 表格 -->
      <vxe-table
        id="sysDeptTable"
        ref="tableRef"
        :custom-config="{mode: 'modal'}"
        :data="tableData"
        :loading="loading"
        :height="tableHeight"
        :row-config="{ isCurrent: true, isHover: true, keyField: 'id' }"
        :tree-config="{ expandAll: !isMobile, indent: 20,transform: true, rowField: 'id', parentField: 'parentId'}"
        :column-config="{ resizable: true }"
        show-overflow="tooltip"
        show-header-overflow="tooltip"
        @current-change="handleCurrentChange"
      >
        <!-- 部门名称 -->
        <vxe-column field="deptName" title="部门名称" width="200" tree-node />

        <!-- 负责人（桌面端） -->
        <vxe-column v-if="!isMobile" field="leader" title="负责人" width="150">
          <template #default="{ row }">
            {{ row.leaderName || row.leaderUsername || row.leader || '—' }}
          </template>
        </vxe-column>

        <!-- 联系电话（桌面端） -->
        <vxe-column v-if="!isMobile" field="phone" title="联系电话" width="150" />

        <!-- 邮箱（桌面端） -->
        <vxe-column v-if="!isMobile" field="email" title="邮箱" min-width="200" />

        <!-- 排序（桌面端） -->
        <vxe-column v-if="!isMobile" field="sortOrder" title="排序" width="80" />

        <!-- 状态 -->
        <vxe-column title="状态" width="80">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="row.status" />
          </template>
        </vxe-column>

        <!-- 创建时间（桌面端） -->
        <vxe-column v-if="!isMobile" field="createTime" title="创建时间" width="180">
          <template #default="{ row }">
            {{ formatDateTime(row.createTime) }}
          </template>
        </vxe-column>

        <!-- 桌面端操作列 -->
        <vxe-column v-if="!isMobile" title="操作" width="200" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" link size="small" @click.stop="handleEdit(row)">编辑</el-button>
            <el-button type="primary" link size="small" @click.stop="handleAddChild(row)">新增</el-button>
            <el-button type="danger" link size="small" @click.stop="handleDelete(row)">删除</el-button>
          </template>
        </vxe-column>
      </vxe-table>
    </el-card>

    <!-- 移动端底部操作栏 -->
    <MobileBottomActions
      :show="!!selectedRow"
      :item="selectedRow"
      :item-title="selectedRow?.deptName"
      @cancel="cancelSelection"
    >
      <template #actions="{ item }">
        <el-button size="small" type="primary" @click.stop="handleEdit(item)">编辑</el-button>
        <el-button size="small" type="primary" @click.stop="handleAddChild(item)">新增子部门</el-button>
        <el-button size="small" type="danger" @click.stop="handleDelete(item)">删除</el-button>
      </template>
    </MobileBottomActions>

    <DeptFormDialog v-model="formVisible" :row="editingRow" :parent-id="parentId" @success="getList" />
    <DeptImportDialog v-model="importVisible" @success="getList" />
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, computed, onMounted, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { Plus, Search, Refresh, Upload } from '@element-plus/icons-vue'
import { getDeptList, deleteDept } from '@/api/system'
import type { DeptTree } from '@/types/system'
import { formatDateTime } from '@/utils/dateFormat'
import { useResponsive } from '@/composables/useResponsive'
import { useTableHeight } from '@/composables/useTableHeight'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import MobileSearchDrawer from '@/components/MobileSearchDrawer.vue'
import MobileSearchButton from '@/components/MobileSearchButton.vue'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import DictValue from '@/components/DictValue.vue'
import { hasPermission } from '@/directives/permission'
import DeptFormDialog from './components/DeptFormDialog.vue'
import DeptImportDialog from './components/DeptImportDialog.vue'

const { isMobile } = useResponsive()
const { dictData: statusOptions } = useDict(DICT_TYPE.SYS_NORMAL_DISABLE)

// 表格高度自适应（树形表格无分页）
const { tableHeight } = useTableHeight({ hasPagination: false })

// 表格实例
const tableRef = ref<VxeTableInstance | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)

const loading = ref(false)
const tableData = ref<DeptTree[]>([])
const allExpanded = ref(true)

// 移动端状态
const searchDrawerVisible = ref(false)
const selectedRow = ref<DeptTree | null>(null)

const queryParams = reactive({
  deptName: '',
  status: undefined as number | undefined
})

// 计算激活的搜索条件数量
const activeConditionsCount = computed(() => {
  let count = 0
  if (queryParams.deptName) count++
  if (queryParams.status !== undefined) count++
  return count
})

const formVisible = ref(false)
const editingRow = ref<DeptTree>()
const parentId = ref<number>()
const importVisible = ref(false)
const canImport = computed(() => hasPermission('system:dept:import'))

// 关联工具栏与表格
onMounted(() => {
  if (tableRef.value && toolbarRef.value) {
    tableRef.value.connect(toolbarRef.value)
  }
})

const getList = async () => {
  loading.value = true
  try {
    const res = await getDeptList(queryParams)
    tableData.value = res
    allExpanded.value = !isMobile.value
    nextTick(() => {
      if (!isMobile.value && tableRef.value) {
        tableRef.value.setAllTreeExpand(true)
      }
    })
  } finally {
    loading.value = false
  }
}

const handleToggleExpand = () => {
  allExpanded.value = !allExpanded.value
  if (tableRef.value) {
    if (allExpanded.value) {
      tableRef.value.setAllTreeExpand(true)
    } else {
      tableRef.value.clearTreeExpand()
    }
  }
}

const handleQuery = () => getList()
const handleReset = () => {
  queryParams.deptName = ''
  queryParams.status = undefined
  getList()
}

// 移动端抽屉搜索
const handleSearchFromDrawer = () => {
  getList()
}

// 移动端抽屉重置
const handleResetFromDrawer = () => {
  handleReset()
}

const handleAdd = () => {
  editingRow.value = undefined
  parentId.value = undefined
  formVisible.value = true
}

const handleAddChild = (row: DeptTree) => {
  cancelSelection()
  editingRow.value = undefined
  parentId.value = row.id
  formVisible.value = true
}

const handleEdit = (row: DeptTree) => {
  cancelSelection()
  editingRow.value = row
  parentId.value = undefined
  formVisible.value = true
}

const handleDelete = async (row: DeptTree) => {
  if (row.children && row.children.length > 0) {
    ElMessage.warning('该部门存在子部门，无法删除')
    return
  }
  try {
    await ElMessageBox.confirm(`确定要删除部门 "${row.deptName}" 吗？`, '警告', { type: 'warning' })
    await deleteDept(row.id!)
    ElMessage.success('删除成功')
    cancelSelection()
    getList()
  } catch (error) {
    if (error !== 'cancel') ElMessage.error('删除失败')
  }
}

// 当前行变化（移动端选中）
const handleCurrentChange = ({ row }: { row: DeptTree | null }) => {
  if (isMobile.value) {
    selectedRow.value = row
  }
}

// 取消选择
const cancelSelection = () => {
  selectedRow.value = null
  if (tableRef.value) {
    tableRef.value.clearCurrentRow()
  }
}

onMounted(() => {
  getList()
})
</script>
