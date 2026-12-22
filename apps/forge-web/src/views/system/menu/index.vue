<template>
  <div class="app-container">
    <!-- 搜索栏 -->
    <el-card shadow="never" class="search-card">
      <!-- 桌面端搜索表单 -->
      <el-form v-if="!isMobile" :model="queryParams" inline>
        <el-form-item label="菜单名称">
          <el-input v-model="queryParams.menuName" placeholder="请输入菜单名称" clearable />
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
        <span class="title">菜单列表</span>
        <div class="actions">
          <MobileSearchButton :badge-count="activeConditionsCount" @click="searchDrawerVisible = true" />
          <el-button v-permission="'system:menu:add'" type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- 移动端搜索抽屉 -->
    <MobileSearchDrawer v-model="searchDrawerVisible" :form-data="queryParams" @search="handleQuery" @reset="handleReset">
      <template #form-items>
        <el-form-item label="菜单名称">
          <el-input v-model="queryParams.menuName" placeholder="请输入菜单名称" clearable />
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
          <el-button v-permission="'system:menu:add'" type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
            新增菜单
          </el-button>
          <el-button @click="handleToggleExpand">
            <el-icon><component :is="allExpanded ? 'Fold' : 'Expand'" /></el-icon>
            {{ allExpanded ? '全部折叠' : '全部展开' }}
          </el-button>
          <el-button @click="handleToggleButtons">
            <el-icon><component :is="buttonsExpanded ? 'Hide' : 'View'" /></el-icon>
            {{ buttonsExpanded ? '折叠按钮' : '展开按钮' }}
          </el-button>
          <el-button v-permission="'system:menu:edit'" @click="handleRefreshCache">
            <el-icon><Refresh /></el-icon>
            刷新缓存
          </el-button>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-repeat" style="margin-right: 10px" @click="handleReset"></vxe-button>
        </template>
      </vxe-toolbar>

      <!-- vxe-table 表格 -->
      <vxe-table
        id="sysMenuTable"
        ref="tableRef"
        :custom-config="{mode: 'modal'}"
        :data="tableData"
        :loading="loading"
        :height="tableHeight"
        :row-config="{ isCurrent: true, isHover: true, keyField: 'id' }"
        :tree-config="{ expandAll: false, indent: 20,transform: true, rowField: 'id', parentField: 'parentId'}"
        :column-config="{ resizable: true }"
        show-overflow="tooltip"
        show-header-overflow="tooltip"
        @current-change="handleCurrentChange"
      >
        <vxe-column title="序号" type="seq" align="left" width="70" />
        <!-- 菜单名称 -->
        <vxe-column field="menuName" title="菜单名称" width="200" tree-node />

        <!-- 图标（桌面端） -->
        <vxe-column v-if="!isMobile" field="icon" title="图标" width="80" align="center">
          <template #default="{ row }">
            <IconPreview v-if="row.icon" :icon="row.icon" :size="16" />
          </template>
        </vxe-column>

        <!-- 类型 -->
        <vxe-column field="menuType" title="类型" width="80">
          <template #default="{ row }">
            <el-tag :type="(getMenuTypeColor(row.menuType) as any)" size="small">
              {{ getMenuTypeText(row.menuType) }}
            </el-tag>
          </template>
        </vxe-column>

        <!-- 路由路径（桌面端） -->
        <vxe-column v-if="!isMobile" field="routePath" title="路由路径" min-width="180" />

        <!-- 展示实际打开方式，目录和权限按钮无独立页面。 -->
        <vxe-column v-if="!isMobile" field="isNewWindow" title="新窗口打开" width="110" align="center">
          <template #default="{ row }">
            <dict-value
              v-if="row.menuType === 1 || (row.menuType === 0 && isExternalPath(row.routePath))"
              :dict-type="DICT_TYPE.SYS_YES_NO"
              :value="isExternalPath(row.routePath) ? 1 : row.isNewWindow ?? 0"
            />
            <span v-else>-</span>
          </template>
        </vxe-column>

        <!-- 组件路径（桌面端） -->
        <vxe-column v-if="!isMobile" field="componentPath" title="组件路径" min-width="180" />

        <!-- 权限标识（桌面端） -->
        <vxe-column v-if="!isMobile" field="permission" title="权限标识" width="150" />

        <!-- 归属插件（桌面端） -->
        <vxe-column v-if="!isMobile" field="pluginCode" title="归属插件" width="110">
          <template #default="{ row }">
            <el-tag v-if="row.pluginCode" size="small" type="warning">{{ row.pluginCode }}</el-tag>
            <span v-else>-</span>
          </template>
        </vxe-column>

        <!-- 插件菜单键（桌面端） -->
        <vxe-column v-if="!isMobile" field="pluginMenuKey" title="插件菜单键" min-width="140">
          <template #default="{ row }">
            {{ row.pluginMenuKey || '-' }}
          </template>
        </vxe-column>

        <!-- 排序（桌面端） -->
        <vxe-column v-if="!isMobile" field="sortOrder" title="排序" width="80" />

        <!-- 状态 -->
        <vxe-column title="状态" width="80">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="row.status" />
          </template>
        </vxe-column>

        <!-- 桌面端操作列 -->
        <vxe-column v-if="!isMobile" title="操作" width="160" fixed="right">
          <template #default="{ row }">
            <el-button v-permission="'system:menu:edit'" type="primary" link size="small" @click.stop="handleEdit(row)">编辑</el-button>
            <el-button v-permission="'system:menu:add'" type="primary" link size="small" @click.stop="handleAddChild(row)">新增</el-button>
            <el-button v-permission="'system:menu:delete'" type="danger" link size="small" @click.stop="handleDelete(row)">删除</el-button>
          </template>
        </vxe-column>
      </vxe-table>
    </el-card>

    <!-- 移动端底部操作栏 -->
    <MobileBottomActions
      v-if="isMobile"
      :show="!!selectedRow"
      :item="selectedRow"
      :item-title="selectedRow?.menuName"
      @cancel="clearCurrentRow"
    >
      <template #actions="{ item }">
        <el-button v-permission="'system:menu:edit'" size="small" type="primary" @click.stop="handleEdit(item)">编辑</el-button>
        <el-button v-permission="'system:menu:add'" size="small" @click.stop="handleAddChild(item)">新增子菜单</el-button>
        <el-button v-permission="'system:menu:delete'" size="small" type="danger" @click.stop="handleDelete(item)">删除</el-button>
      </template>
    </MobileBottomActions>

    <MenuFormDialog v-model="dialogVisible" :row="formRow" :parent-id="formParentId" @success="refreshMenus" />
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, computed, onMounted, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { getMenuList, deleteMenu, refreshMenuCache } from '@/api/system'
import { Refresh } from '@element-plus/icons-vue'
import type { MenuTree } from '@/types/system'
import { useUserStore } from '@/stores/user'
import { isExternalPath } from '@/utils/navigationMenu'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import MobileSearchDrawer from '@/components/MobileSearchDrawer.vue'
import MobileSearchButton from '@/components/MobileSearchButton.vue'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import DictValue from '@/components/DictValue.vue'
import MenuFormDialog from './components/MenuFormDialog.vue'
import IconPreview from '@/components/IconPreview.vue'

const userStore = useUserStore()
const { isMobile } = useResponsive()
const { dictData: statusOptions } = useDict(DICT_TYPE.SYS_NORMAL_DISABLE)

// 表格高度自适应（树形表格无分页）
const { tableHeight } = useTableHeight({ hasPagination: false })

// 表格实例
const tableRef = ref<VxeTableInstance | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)
const { selectedRow, handleCurrentChange, clearCurrentRow, closeMobileActions } = useTableCurrentRow<MenuTree>(tableRef, isMobile)

const loading = ref(false)
const tableData = ref<MenuTree[]>([])
const allExpanded = ref(true)
const buttonsExpanded = ref(false)

// 移动端状态
const searchDrawerVisible = ref(false)

const queryParams = reactive({
  menuName: '',
  status: undefined as number | undefined
})

// 计算激活的搜索条件数量
const activeConditionsCount = computed(() => {
  let count = 0
  if (queryParams.menuName) count++
  if (queryParams.status !== undefined) count++
  return count
})

const dialogVisible = ref(false)
const formRow = ref<MenuTree | null>(null)
const formParentId = ref<number>()

// 关联工具栏与表格
onMounted(() => {
  if (tableRef.value && toolbarRef.value) {
    tableRef.value.connect(toolbarRef.value)
  }
})

const getList = async () => {
  clearCurrentRow()
  loading.value = true
  try {
    const res = await getMenuList(queryParams)
    tableData.value = res
    await nextTick()
    // 默认只展开目录，含权限按钮的行保持折叠。
    for (const item of tableData.value) {
      if (item.menuType !== 2 && !buttonParentIds.value.has(item.id)) {
        tableRef.value?.setTreeExpand(item, true)
      }
    }
  } finally {
    loading.value = false
  }
}

const buttonParentIds = computed(() => new Set(
  tableData.value.filter(item => item.menuType === 2).map(item => item.parentId)
))

// 保存后重新拉取经过角色、套餐和插件过滤的用户菜单，使当前会话立即使用新的打开方式。
const refreshMenus = () => {
  getList()
  userStore.getMenusAction().catch(error => console.error('刷新用户菜单失败', error))
}

const handleToggleExpand = () => {
  allExpanded.value = !allExpanded.value
  if (tableRef.value) {
    if (allExpanded.value) {
      tableRef.value.setAllTreeExpand(true)
      buttonsExpanded.value = true
    } else {
      tableRef.value.clearTreeExpand()
      buttonsExpanded.value = false
    }
  }
}

const handleToggleButtons = () => {
  buttonsExpanded.value = !buttonsExpanded.value
  if (!tableRef.value) return

  for (const item of tableData.value) {
    if (buttonParentIds.value.has(item.id)) {
      tableRef.value.setTreeExpand(item, buttonsExpanded.value)
    }
  }
}

const handleQuery = () => getList()
const handleReset = () => {
  queryParams.menuName = ''
  queryParams.status = undefined
  getList()
}

const handleAdd = () => {
  formRow.value = null
  formParentId.value = undefined
  dialogVisible.value = true
}

const handleAddChild = (row: MenuTree) => {
  closeMobileActions()
  formRow.value = null
  formParentId.value = row.id
  dialogVisible.value = true
}

const handleEdit = (row: MenuTree) => {
  closeMobileActions()
  formRow.value = row
  formParentId.value = undefined
  dialogVisible.value = true
}

const handleRefreshCache = async () => {
  try {
    await ElMessageBox.confirm('确定要清空菜单缓存吗？清空后下次查询自动重建。', '提示', { type: 'warning' })
    await refreshMenuCache()
    ElMessage.success('菜单缓存已刷新')
  } catch (error) {
    if (error !== 'cancel') ElMessage.error('刷新菜单缓存失败')
  }
}

const handleDelete = async (row: MenuTree) => {
  if (row.children && row.children.length > 0) {
    ElMessage.warning('该菜单存在子菜单，无法删除')
    return
  }
  try {
    await ElMessageBox.confirm(`确定要删除菜单 "${row.menuName}" 吗？`, '警告', { type: 'warning' })
    await deleteMenu(row.id!)
    ElMessage.success('删除成功')
    refreshMenus()
  } catch (error) {
    if (error !== 'cancel') ElMessage.error('删除失败')
  }
}

const getMenuTypeColor = (type: number) => {
  const map: Record<number, string> = { 0: 'primary', 1: 'success', 2: 'warning' }
  return map[type] || 'info'
}

const getMenuTypeText = (type: number) => {
  const map: Record<number, string> = { 0: '目录', 1: '菜单', 2: '按钮' }
  return map[type] || '未知'
}

onMounted(getList)
</script>
