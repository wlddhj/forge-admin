<template>
  <div class="app-container">
    <div :class="{ 'aside-tree-layout': !isMobile }">
      <!-- 分类树（桌面端左侧，点击节点过滤） -->
      <el-card v-if="!isMobile" shadow="never" class="aside-tree-card">
        <el-tree
          ref="categoryTreeRef"
          :data="categoryTreeData"
          :props="{ label: 'categoryName', children: 'children' }"
          node-key="id"
          highlight-current
          default-expand-all
          :expand-on-click-node="false"
          @node-click="handleCategoryNodeClick"
        />
      </el-card>

      <div :class="{ 'aside-main': !isMobile }">
    <!-- 搜索栏 -->
    <el-card shadow="never" class="search-card">
      <!-- 桌面端搜索表单 -->
      <el-form v-if="!isMobile" :model="queryParams" inline>
        <el-form-item label="流程名称">
          <el-input v-model="queryParams.name" placeholder="请输入流程名称" clearable />
        </el-form-item>
        <el-form-item label="流程标识">
          <el-input v-model="queryParams.key" placeholder="请输入流程标识" clearable />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.processState" placeholder="请选择" clearable style="width: 120px">
            <el-option label="激活" :value="1" />
            <el-option label="挂起" :value="0" />
            <el-option label="历史" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>

      <!-- 移动端搜索按钮 -->
      <div v-else class="mobile-search-actions">
        <span class="title">流程定义</span>
        <div class="actions">
          <el-button v-if="canFind" type="primary" plain :icon="MagicStick" @click="openFinder">AI 找流程</el-button>
          <MobileSearchButton :badge-count="activeConditionsCount" @click="searchDrawerVisible = true" />
        </div>
      </div>
    </el-card>

    <!-- 移动端搜索抽屉 -->
    <MobileSearchDrawer v-model="searchDrawerVisible" :form-data="queryParams" @search="handleSearchFromDrawer" @reset="handleResetFromDrawer">
      <template #form-items>
        <el-form-item label="流程名称">
          <el-input v-model="queryParams.name" placeholder="请输入流程名称" clearable />
        </el-form-item>
        <el-form-item label="流程标识">
          <el-input v-model="queryParams.key" placeholder="请输入流程标识" clearable />
        </el-form-item>
        <el-form-item label="分类">
          <el-tree-select
            v-model="queryParams.categoryId"
            :data="categoryList"
            :props="{ label: 'categoryName' }"
            node-key="id"
            placeholder="请选择分类"
            clearable
            check-strictly
            filterable
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.processState" placeholder="请选择" clearable style="width: 100%">
            <el-option label="激活" :value="1" />
            <el-option label="挂起" :value="0" />
            <el-option label="历史" :value="2" />
          </el-select>
        </el-form-item>
      </template>
    </MobileSearchDrawer>

    <!-- 数据表格 -->
    <el-card shadow="never" class="table-card">
      <!-- vxe-toolbar 工具栏（桌面端） -->
      <vxe-toolbar v-if="!isMobile" ref="toolbarRef" custom>
        <template #buttons>
          <el-button v-if="canFind" type="primary" plain :icon="MagicStick" @click="openFinder">AI 找流程</el-button>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-repeat" style="margin-right: 10px" @click="handleReset"></vxe-button>
        </template>
      </vxe-toolbar>

      <!-- vxe-table 表格 -->
      <vxe-table
        id="wfProcessDefinitionTable"
        ref="tableRef"
        :custom-config="{mode: 'modal'}"
        :data="tableData"
        :height="tableHeight"
        :loading="loading"
        :seq-config="{seqMethod}"
        :row-config="{ isCurrent: true, isHover: true }"
        :column-config="{ resizable: true }"
        border="none"
        stripe
        show-overflow="tooltip"
        show-header-overflow="tooltip"
        @current-change="handleCurrentChange"
      >
        <!-- 序号列（桌面端） -->
        <vxe-column v-if="!isMobile" type="seq" title="序号" width="60" />

        <!-- 流程名称 -->
        <vxe-column field="name" title="流程名称" min-width="150" />

        <!-- 流程标识 -->
        <vxe-column v-if="!isMobile" field="key" title="流程标识" width="150" />
        <!-- 分类 -->
        <vxe-column v-if="!isMobile" field="categoryName" title="分类" width="120" />
        <!-- 版本（桌面端） -->
        <vxe-column v-if="!isMobile" field="version" title="版本" width="70" align="center" />

        <!-- 状态 -->
        <vxe-column title="状态" width="80" align="center">
          <template #default="{ row }">
            <el-tag :type="row.processState === 1 ? 'success' : 'warning'">
              {{ row.processState === 1 ? '激活' : row.processState === 0 ? '挂起': '历史' }}
            </el-tag>
          </template>
        </vxe-column>

        <!-- 部署人（桌面端） -->
        <vxe-column v-if="!isMobile" field="deployUserName" title="部署人" width="100" />

        <!-- 创建时间（桌面端） -->
        <vxe-column v-if="!isMobile" field="createTime" title="创建时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
        </vxe-column>

        <!-- 桌面端操作列 -->
        <vxe-column v-if="!isMobile" title="操作" :width="businessAi.enabled ? 234 : 165" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.processState === 1"
              v-permission="'workflow:instance:start'"
              type="success" link size="small"
              @click.stop="handleStartProcess(row)"
            >
              发起
            </el-button>
            <el-button
              v-if="canConfigure(row)"
              type="primary" link size="small"
              @click.stop="configure(row)"
            >
              AI 填表
            </el-button>
            <el-button
              v-if="row.processState === 1"
              v-permission="'workflow:process:edit'"
              type="warning" link size="small"
              @click.stop="handleSuspend(row)"
            >
              挂起
            </el-button>
            <el-button
              v-if="row.processState === 0"
              v-permission="'workflow:process:edit'"
              type="success" link size="small"
              @click.stop="handleActivate(row)"
            >
              激活
            </el-button>
            <el-button
              v-permission="'workflow:process:delete'"
              type="danger" link size="small"
              @click.stop="handleDelete(row)"
            >
              删除
            </el-button>
          </template>
        </vxe-column>
      </vxe-table>

      <TablePagination
        v-model:page-num="queryParams.pageNum"
        v-model:page-size="queryParams.pageSize"
        :total="total"
        @change="getList"
      />
    </el-card>
      </div>
    </div>

    <!-- 移动端底部操作栏 -->
    <MobileBottomActions
      v-if="isMobile"
      :show="!!selectedRow"
      :item="selectedRow"
      :item-title="selectedRow?.name"
      @cancel="clearCurrentRow"
    >
      <template #actions="{ item }">
        <el-button
          v-if="item.processState === 1"
          v-permission="'workflow:instance:start'"
          size="small" type="success"
          @click.stop="handleStartProcess(item)"
        >
          发起
        </el-button>
        <el-button
          v-if="canConfigure(item)"
          type="primary" link size="small"
          @click.stop="configure(item)"
        >
          AI 填表
        </el-button>
        <el-button
          v-if="item.processState === 1"
          v-permission="'workflow:process:edit'"
          size="small" type="warning"
          @click.stop="handleSuspend(item)"
        >
          挂起
        </el-button>
        <el-button
          v-if="item.processState === 0"
          v-permission="'workflow:process:edit'"
          size="small" type="success"
          @click.stop="handleActivate(item)"
        >
          激活
        </el-button>
        <el-button
          v-permission="'workflow:process:delete'"
          size="small" type="danger"
          @click.stop="handleDelete(item)"
        >
          删除
        </el-button>
      </template>
    </MobileBottomActions>

    <ProcessFinderDialog v-if="finderVisible" v-model="finderVisible" @success="getList" />
    <ProcessStartDialog v-if="startVisible && target" :key="target.id" v-model="startVisible" :row="target" @success="getList" />
    <FormAssistSettingsDialog v-if="settingsVisible && target" :key="target.id" v-model="settingsVisible" :row="target" @success="getList" />
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, computed, nextTick, onMounted, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { ElMessage, ElMessageBox } from 'element-plus'
import { MagicStick } from '@element-plus/icons-vue'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { processDefinitionApi } from '@/api/workflow/process-definition'
import { hasAllPermissions } from '@/directives/permission'
import ProcessFinderDialog from './components/ProcessFinderDialog.vue'
import ProcessStartDialog from './components/ProcessStartDialog.vue'
import FormAssistSettingsDialog from './components/FormAssistSettingsDialog.vue'
import { categoryApi } from '@/api/workflow/category'
import type { ProcessDefinition, WfCategory } from '@/types/workflow'
import { formatDateTime } from '@/utils/dateFormat'
import { useUserStore } from '@/stores/user'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import MobileSearchDrawer from '@/components/MobileSearchDrawer.vue'
import MobileSearchButton from '@/components/MobileSearchButton.vue'
import MobileBottomActions from '@/components/MobileBottomActions.vue'

const businessAi = useBusinessAiStore()
const { isMobile } = useResponsive()

// 表格高度自适应
const { tableHeight } = useTableHeight()

// 表格实例
const tableRef = ref<VxeTableInstance | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)
const { selectedRow, handleCurrentChange, clearCurrentRow, closeMobileActions } = useTableCurrentRow<ProcessDefinition>(tableRef, isMobile)

const loading = ref(false)
const tableData = ref<ProcessDefinition[]>([])
const total = ref(0)

// 移动端状态
const searchDrawerVisible = ref(false)

// 分类列表
const categoryList = ref<WfCategory[]>([])

// 左侧分类树（「全部」与真实顶级分类同级平铺）
const categoryTreeRef = ref()
const categoryTreeData = computed(() => [
  { id: 0, categoryName: '全部', children: [] },
  ...categoryList.value
])

/** 点击分类树节点过滤：全部(0)清空条件，否则按分类（后端前缀命中子树） */
const handleCategoryNodeClick = (data: { id: number }) => {
  queryParams.categoryId = data.id === 0 ? undefined : data.id
  queryParams.pageNum = 1
  getList()
}

const queryParams = reactive({
  name: '',
  key: '',
  categoryId: undefined as number | undefined,
  processState: undefined as number | undefined,
  suspensionState: undefined as number | undefined,
  pageNum: 1,
  pageSize: 20
})

// 序号计算
const pageNumRef = computed(() => queryParams.pageNum)
const pageSizeRef = computed(() => queryParams.pageSize)
const { seqMethod } = useTableSeq({ currentPage: pageNumRef, pageSize: pageSizeRef })

// 计算激活的搜索条件数量
const activeConditionsCount = computed(() => {
  let count = 0
  if (queryParams.name) count++
  if (queryParams.key) count++
  if (queryParams.categoryId !== undefined) count++
  if (queryParams.suspensionState !== undefined) count++
  return count
})

// 关联工具栏与表格
onMounted(() => {
  if (tableRef.value && toolbarRef.value) {
    tableRef.value.connect(toolbarRef.value)
  }
})

/** 加载分类列表 */
const getCategoryList = async () => {
  try {
    categoryList.value = await categoryApi.listAll()
    // 桌面端树初始高亮「全部」
    nextTick(() => categoryTreeRef.value?.setCurrentKey(0))
  } catch (e) {
    // ignore
  }
}

/** 获取流程定义列表 */
const getList = async () => {
  clearCurrentRow()
  loading.value = true
  try {
    const res = await processDefinitionApi.page(queryParams)
    tableData.value = res.list
    total.value = res.total
  } finally {
    loading.value = false
  }
}

const handleQuery = () => {
  queryParams.pageNum = 1
  getList()
}

const handleReset = () => {
  queryParams.name = ''
  queryParams.key = ''
  queryParams.categoryId = undefined
  queryParams.processState = undefined
  // 桌面端分类树高亮还原到「全部」
  categoryTreeRef.value?.setCurrentKey(0)
  handleQuery()
}

// 移动端抽屉搜索
const handleSearchFromDrawer = () => {
  queryParams.pageNum = 1
  getList()
}

// 移动端抽屉重置
const handleResetFromDrawer = () => {
  handleReset()
}

/** 挂起 */
const handleSuspend = async (row: ProcessDefinition) => {
  closeMobileActions()
  try {
    await ElMessageBox.confirm(`确定挂起流程 "${row.name}"？挂起后该流程将无法发起新实例`, '警告', { type: 'warning' })
    await processDefinitionApi.suspend(row.id)
    ElMessage.success('挂起成功')
    getList()
  } catch (e) {
    // 用户取消
  }
}

/** 激活 */
const handleActivate = async (row: ProcessDefinition) => {
  closeMobileActions()
  try {
    await ElMessageBox.confirm(`确定激活流程 "${row.name}"？`, '提示', { type: 'info' })
    await processDefinitionApi.activate(row.id)
    ElMessage.success('激活成功')
    getList()
  } catch (e) {
    // 用户取消
  }
}

/** 删除 */
const handleDelete = async (row: ProcessDefinition) => {
  closeMobileActions()
  try {
    await ElMessageBox.confirm(`确定删除流程 "${row.name}"？删除后不可恢复`, '警告', { type: 'warning' })
    await processDefinitionApi.delete(row.id)
    ElMessage.success('删除成功')
    getList()
  } catch (e) {
    // 用户取消
  }
}

// 切换账号或操作租户时直接卸载弹窗，避免将旧预览应用在其他身份下。
const user = useUserStore()
const target = ref<ProcessDefinition>()
const startVisible = ref(false)
const settingsVisible = ref(false)
const finderVisible = ref(false)
watch(() => businessAi.enabled, enabled => {
  if (!enabled) settingsVisible.value = false
})
const canFind = computed(() => businessAi.enabled && hasAllPermissions(['workflow:process:list', 'workflow:process:query', 'workflow:instance:start']))
watch([() => user.tenantId, () => user.userInfo?.userId], () => {
  finderVisible.value = startVisible.value = settingsVisible.value = false
  target.value = undefined
})

function openFinder() {
  if (!canFind.value) return
  closeMobileActions()
  finderVisible.value = true
}

function handleStartProcess(row: ProcessDefinition) {
  closeMobileActions()
  target.value = row
  startVisible.value = true
}

// 数组形式的 v-permission 是任一匹配，此处必须同时拥有配置和读取权限。
function canConfigure(row: ProcessDefinition) {
  return businessAi.enabled && row.processState === 1 && row.formType === 10 && !!row.formId &&
    hasAllPermissions(['workflow:process:edit', 'workflow:process:query', 'workflow:form:query'])
}

function configure(row: ProcessDefinition) {
  if (!canConfigure(row)) return
  closeMobileActions()
  target.value = row
  settingsVisible.value = true
}

onMounted(() => {
  getCategoryList()
  getList()
})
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

  .aside-main {
    margin-left: 232px; // 树宽 220 + 间距 12
  }
}

</style>
