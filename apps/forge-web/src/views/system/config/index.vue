<template>
  <div class="app-container">
    <!-- 搜索栏 -->
    <el-card shadow="never" class="search-card">
      <!-- 桌面端搜索表单 -->
      <el-form v-if="!isMobile" :model="queryParams" inline>
        <el-form-item label="配置名称">
          <el-input v-model="queryParams.configName" placeholder="请输入配置名称" clearable />
        </el-form-item>
        <el-form-item label="配置键">
          <el-input v-model="queryParams.configKey" placeholder="请输入配置键" clearable />
        </el-form-item>
        <el-form-item label="分组">
          <el-select v-model="queryParams.configGroup" placeholder="请选择分组" clearable style="width: 160px">
            <el-option v-for="group in groupOptions" :key="group" :label="group" :value="group" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>

      <!-- 移动端搜索按钮 -->
      <div v-else class="mobile-search-actions">
        <span class="title">系统配置</span>
        <div class="actions">
          <MobileSearchButton :badge-count="activeConditionsCount" @click="searchDrawerVisible = true" />
          <el-button v-permission="'system:config:add'" type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- 移动端搜索抽屉 -->
    <MobileSearchDrawer v-model="searchDrawerVisible" :form-data="queryParams" @search="handleSearchFromDrawer" @reset="handleResetFromDrawer">
      <template #form-items>
        <el-form-item label="配置名称">
          <el-input v-model="queryParams.configName" placeholder="请输入配置名称" clearable />
        </el-form-item>
        <el-form-item label="配置键">
          <el-input v-model="queryParams.configKey" placeholder="请输入配置键" clearable />
        </el-form-item>
        <el-form-item label="分组">
          <el-select v-model="queryParams.configGroup" placeholder="请选择分组" clearable style="width: 100%">
            <el-option v-for="group in groupOptions" :key="group" :label="group" :value="group" />
          </el-select>
        </el-form-item>
      </template>
    </MobileSearchDrawer>

    <!-- 数据表格 -->
    <el-card shadow="never" class="table-card">
      <!-- vxe-toolbar 工具栏（桌面端） -->
      <vxe-toolbar v-if="!isMobile" ref="toolbarRef" custom>
        <template #buttons>
          <el-button v-permission="'system:config:add'" type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
            新增配置
          </el-button>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-repeat" style="margin-right: 10px" @click="handleReset"></vxe-button>
        </template>
      </vxe-toolbar>

      <!-- vxe-table 表格 -->
      <vxe-table
        id="sysConfigTable"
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

        <!-- 移动端省略配置值列，将布尔状态放到名称旁。 -->
        <vxe-column field="configName" title="配置名称" :width="isMobile ? 184 : 150">
          <template #default="{ row }">
            <div v-if="isMobile && isBooleanConfig(row)" class="mobile-boolean-config">
              <span class="config-name">{{ row.configName }}</span>
              <ConfigBooleanValue :value="row.configValue" :show-ai-tip="row.configKey === BUSINESS_AI_ENTRY" />
            </div>
            <template v-else>{{ row.configName }}</template>
          </template>
        </vxe-column>

        <!-- 配置键 -->
        <vxe-column field="configKey" title="配置键" :width="isMobile ? undefined : 220" min-width="78" />

        <vxe-column field="configType" title="配置类型" :width="isMobile ? 80 : 90">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.SYS_CONFIG_TYPE" :value="row.configType" />
          </template>
        </vxe-column>

        <!-- 配置值（桌面端） -->
        <vxe-column v-if="!isMobile" field="configValue" title="配置值" min-width="150">
          <template #default="{ row }">
            <ConfigBooleanValue v-if="isBooleanConfig(row)" :value="row.configValue" :show-ai-tip="row.configKey === BUSINESS_AI_ENTRY" />
            <template v-else>{{ row.configValue }}</template>
          </template>
        </vxe-column>

        <!-- 分组（桌面端） -->
        <vxe-column v-if="!isMobile" field="configGroup" title="分组" width="100" />
        <!-- 备注（桌面端） -->
        <vxe-column v-if="!isMobile" field="remark" title="备注" min-width="120" />

        <!-- 创建时间（桌面端） -->
        <vxe-column v-if="!isMobile" field="createTime" title="创建时间" width="180">
          <template #default="{ row }">
            {{ formatDateTime(row.createTime) }}
          </template>
        </vxe-column>

        <!-- 桌面端操作列 -->
        <vxe-column v-if="!isMobile" title="操作" width="165" fixed="right">
          <template #default="{ row }">
            <template v-if="row.configKey === BUSINESS_AI_ENTRY">
              <el-button v-if="canOpenModelConfig" type="primary" link size="small" @click.stop="openModelConfig">前往模型配置</el-button>
              <el-text v-else type="info" size="small">只读</el-text>
            </template>
            <el-button v-else v-permission="'system:config:edit'" type="primary" link size="small" @click.stop="handleEdit(row)">编辑</el-button>
            <el-button v-permission="'system:config:delete'" type="danger" link size="small" :disabled="row.isSystem === 1 || row.configKey === BUSINESS_AI_ENTRY" @click.stop="handleDelete(row)">删除</el-button>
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

    <!-- 移动端底部操作栏 -->
    <MobileBottomActions
      v-if="isMobile"
      :show="!!selectedRow"
      :item="selectedRow"
      :item-title="selectedRow?.configName"
      @cancel="clearCurrentRow"
    >
      <template #actions="{ item }">
        <template v-if="item.configKey === BUSINESS_AI_ENTRY">
          <el-button v-if="canOpenModelConfig" size="small" type="primary" @click.stop="openModelConfig">前往模型配置</el-button>
          <el-text v-else type="info" size="small">只读</el-text>
        </template>
        <el-button v-else v-permission="'system:config:edit'" size="small" type="primary" @click.stop="handleEdit(item)">编辑</el-button>
        <el-button v-permission="'system:config:delete'" size="small" type="danger" :disabled="item.isSystem === 1 || item.configKey === BUSINESS_AI_ENTRY" @click.stop="handleDelete(item)">删除</el-button>
      </template>
    </MobileBottomActions>

    <ConfigFormDialog v-model="dialogVisible" :row="formRow" @success="refreshConfigs" />
  </div>
</template>

<script setup lang="ts">
import { reactive, ref, computed, onActivated, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { getConfigList, getConfigGroups, deleteConfig } from '@/api/system'
import type { Config } from '@/types/system'
import { formatDateTime } from '@/utils/dateFormat'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import ConfigBooleanValue from './components/ConfigBooleanValue.vue'
import ConfigFormDialog from './components/ConfigFormDialog.vue'
import DictValue from '@/components/DictValue.vue'
import MobileSearchDrawer from '@/components/MobileSearchDrawer.vue'
import MobileSearchButton from '@/components/MobileSearchButton.vue'
import MobileBottomActions from '@/components/MobileBottomActions.vue'

const { isMobile } = useResponsive()
const BUSINESS_AI_ENTRY = 'ai.business.entry.enabled'
const MODEL_CONFIG_PATH = '/ai/model'
const router = useRouter()

// 业务 AI 入口即使缺失类型也按手动开关展示，保留服务端的异常状态。
const isBooleanConfig = (row: Config) => row.configType === 'boolean' || row.configKey === BUSINESS_AI_ENTRY

// 跳转依赖当前账号的模型查询权限和已注册菜单，实际修改权限由模型配置页判断。
const canOpenModelConfig = computed(() => hasPermission('ai:model:query')
  && router.getRoutes().some(route => route.path === MODEL_CONFIG_PATH))

function openModelConfig() {
  closeMobileActions()
  void router.push(MODEL_CONFIG_PATH)
}

// 表格高度自适应
const { tableHeight } = useTableHeight()

// 表格实例
const tableRef = ref<VxeTableInstance | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)
const { selectedRow, handleCurrentChange, clearCurrentRow, closeMobileActions } = useTableCurrentRow<Config>(tableRef, isMobile)

const loading = ref(false)
const tableData = ref<Config[]>([])
const total = ref(0)

// 移动端状态
const searchDrawerVisible = ref(false)

const queryParams = reactive({ configName: '', configKey: '', configGroup: '', pageNum: 1, pageSize: 20 })

// 分组下拉选项
const groupOptions = ref<string[]>([])
const loadGroups = async () => {
  try {
    groupOptions.value = await getConfigGroups()
  } catch {
    // 选项加载失败不阻塞列表查询，axios 拦截器已统一弹错
  }
}

// 序号计算
const pageNumRef = computed(() => queryParams.pageNum)
const pageSizeRef = computed(() => queryParams.pageSize)
const { seqMethod } = useTableSeq({ currentPage: pageNumRef, pageSize: pageSizeRef })

// 计算激活的搜索条件数量
const activeConditionsCount = computed(() => {
  let count = 0
  if (queryParams.configName) count++
  if (queryParams.configKey) count++
  if (queryParams.configGroup) count++
  return count
})

const dialogVisible = ref(false)
const formRow = ref<Config | null>(null)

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
    const res = await getConfigList(queryParams)
    tableData.value = res.list
    total.value = res.total
  } finally {
    loading.value = false
  }
}

const handleQuery = () => { queryParams.pageNum = 1; getList() }
const handleReset = () => { queryParams.configName = ''; queryParams.configKey = ''; queryParams.configGroup = ''; handleQuery() }

// 移动端抽屉搜索
const handleSearchFromDrawer = () => {
  queryParams.pageNum = 1
  getList()
}

// 移动端抽屉重置
const handleResetFromDrawer = () => {
  handleReset()
}

const handleAdd = () => {
  closeMobileActions()
  formRow.value = null
  dialogVisible.value = true
}

const handleEdit = (row: Config) => {
  closeMobileActions()
  formRow.value = row
  dialogVisible.value = true
}

// 新增、编辑或删除配置都可能改变搜索栏中的可选分组。
const refreshConfigs = () => {
  getList()
  loadGroups()
}

const handleDelete = async (row: Config) => {
  try {
    await ElMessageBox.confirm(`确定删除配置 "${row.configName}"?`, '警告', { type: 'warning' })
    await deleteConfig([row.id])
    ElMessage.success('删除成功')
    refreshConfigs()
  } catch (e) {}
}

onMounted(refreshConfigs)

// 菜单开启页面缓存时，从模型配置返回需重读当前页的手动开关。
onActivated(() => {
  if (tableData.value.some(row => row.configKey === BUSINESS_AI_ENTRY)) void getList()
})
</script>

<style scoped lang="scss">
.mobile-boolean-config {
  display: flex;
  align-items: center;
  gap: 4px;

  // 较长的配置名称可省略，状态标签始终完整显示。
  .config-name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
</style>
