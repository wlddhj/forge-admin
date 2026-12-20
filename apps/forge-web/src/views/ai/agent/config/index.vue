<template>
  <div class="app-container">
    <el-card shadow="never" class="table-card">
      <vxe-toolbar ref="toolbarRef" custom>
        <template #buttons>
          <AgentCreationEntry v-if="tenantConfigReady" :tenant-enabled="tenantEnabled" @success="getList" />
          <el-button v-if="!isMobile" type="info" @click="getList">
            <el-icon><Refresh /></el-icon>
            刷新
          </el-button>
          <el-button v-permission="'ai:agent:query'" @click="toolDirectory?.open()">工具目录</el-button>
          <el-button v-permission="'ai:agent:data-clean'" type="danger" @click="handleCleanData">
            <el-icon><Delete /></el-icon>
            清理运行数据
          </el-button>
        </template>
        <template #tools>
          <vxe-button v-if="isMobile" circle icon="vxe-icon-refresh" aria-label="刷新" @click="getList" />
        </template>
      </vxe-toolbar>

      <!-- spec-guard-disable-r4: Agent 运行参数配置为小数据量全量加载,无需分页 -->
      <vxe-table id="agentConfigTable" ref="tableRef" :data="tableData" :height="tableHeight" :loading="loading"
        :row-config="{ isHover: true, isCurrent: true }" stripe show-overflow="tooltip" @current-change="handleCurrentChange">
        <vxe-column type="seq" title="序号" width="60" />
        <vxe-column field="agentName" title="Agent 名称" min-width="160" />
        <vxe-column v-if="!isMobile" title="能力与工具" :width="canUseAccess ? 262 : 150">
          <template #default="{ row }">
            <el-button v-if="row.graphKey === 'conversational-assistant'" v-permission="'ai:agent:query'"
              type="primary" link size="small" @click.stop="openCapabilities(row)">
              查看能力
            </el-button>
            <el-button v-permission="'ai:agent:query'" type="primary" link size="small"
              @click.stop="toolDirectory?.open(row.id)">
              工具
            </el-button>
            <el-button v-if="canBindKnowledge(row)" type="primary" link size="small"
              @click.stop="openAccess(row, 'knowledge')">
知识库
</el-button>
            <el-button v-if="canBindTools" type="primary" link size="small"
              @click.stop="openAccess(row, 'tools')">
白名单
</el-button>
          </template>
        </vxe-column>
        <vxe-column field="agentCode" title="编码" min-width="170" />
        <vxe-column field="graphKey" title="编排图" width="170" />
        <vxe-column field="description" title="描述" min-width="220" />
        <vxe-column field="maxSteps" title="步数上限" width="90" />
        <vxe-column title="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '启用' : '禁用' }}</el-tag>
          </template>
        </vxe-column>
        <vxe-column v-if="!isMobile && canBindTenant" title="当前租户" width="106" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.graphKey === 'conversational-assistant'" link type="primary" size="small"
              @click.stop="openSkills(row, true)">
              租户技能
            </el-button>
          </template>
        </vxe-column>
        <!-- 多租户部署下，共享配置由平台管理员维护。 -->
        <vxe-column v-if="!isMobile && canEditGlobalConfig" title="全局操作" width="186" fixed="right">
          <template #default="{ row }">
            <el-button v-permission="'ai:agent:config'" type="primary" link size="small" @click.stop="handleEdit(row)">编辑</el-button>
            <el-button v-if="row.graphKey === 'conversational-assistant'" v-permission="'ai:agent:config'"
              type="primary" link size="small" @click.stop="openSkills(row)">
              {{ row.skillCount ? `技能 (${row.skillCount})` : '技能' }}
            </el-button>
            <el-button v-permission="'ai:agent:config'" :type="row.status === 1 ? 'danger' : 'success'" link size="small" @click.stop="handleToggle(row)">
              {{ row.status === 1 ? '禁用' : '启用' }}
            </el-button>
          </template>
        </vxe-column>
      </vxe-table>
    </el-card>

    <!-- 窄屏用选中行操作，避免固定列遮住 Agent 名称与能力入口。 -->
    <MobileBottomActions v-if="isMobile" :show="!!selectedRow" :item="selectedRow" :item-title="selectedRow?.agentName"
        @cancel="clearCurrentRow">
      <template #actions="{ item }">
        <el-button v-if="item.graphKey === 'conversational-assistant'" v-permission="'ai:agent:query'"
          size="small" type="primary" @click="openCapabilities(item)">
          查看能力
        </el-button>
        <el-button v-permission="'ai:agent:query'" size="small" @click="toolDirectory?.open(item.id)">工具</el-button>
        <el-button v-if="canBindKnowledge(item)" size="small" @click="openAccess(item, 'knowledge')">知识库</el-button>
        <el-button v-if="canBindTools" size="small" @click="openAccess(item, 'tools')">白名单</el-button>
        <el-button v-if="canBindTenant && item.graphKey === 'conversational-assistant'"
          size="small" @click="openSkills(item, true)">
          租户技能
        </el-button>
        <template v-if="canEditGlobalConfig && hasPermission('ai:agent:config')">
          <el-button size="small" @click="handleEdit(item)">编辑</el-button>
          <el-button v-if="item.graphKey === 'conversational-assistant'"
            size="small" @click="openSkills(item)">
            全局技能
          </el-button>
          <el-button size="small" :type="item.status === 1 ? 'danger' : 'success'" @click="handleToggle(item)">
            {{ item.status === 1 ? '禁用' : '启用' }}
          </el-button>
        </template>
      </template>
    </MobileBottomActions>
    <AgentConfigForm ref="formRef" @success="getList" />
    <AgentSkillDrawer v-model="skillVisible" :row="skillRow" :team-id="tenantSkills ? 0 : undefined" @success="getList" />
    <AgentCapabilityDrawer v-model="capabilityVisible" :row="capabilityRow" />
    <AgentAccessDrawer v-model="accessVisible" :row="accessRow" :mode="accessMode" />
    <AgentToolDirectory ref="toolDirectory" />
  </div>
</template>

<script setup lang="ts">
import { computed, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { getAgentConfigs, agentApi } from '@/api/ai/agent'
import type { AgentConfig } from '@/api/ai/agent'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { hasPermission } from '@/directives/permission'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { useUserStore } from '@/stores/user'
import { isPlatformAdmin } from '@/utils/adminIdentity'
import AgentAccessDrawer from './components/AgentAccessDrawer.vue'
import AgentCapabilityDrawer from './components/AgentCapabilityDrawer.vue'
import AgentCreationEntry from './components/AgentCreationEntry.vue'
import AgentConfigForm from './components/AgentConfigForm.vue'
import AgentSkillDrawer from './components/AgentSkillDrawer.vue'
import AgentToolDirectory from './components/AgentToolDirectory.vue'

defineOptions({ name: 'AiAgentConfig' })

const userStore = useUserStore()
const { enabled: tenantEnabled, loadIfNeeded: loadTenantConfig } = useTenantConfig()
const tenantConfigReady = ref(false)
const canEditGlobalConfig = computed(() => tenantConfigReady.value &&
  (!tenantEnabled.value || isPlatformAdmin(userStore.userInfo)))

const { tableHeight } = useTableHeight({ hasPagination: false })
const tableRef = ref<VxeTableInstance | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)
const formRef = ref<InstanceType<typeof AgentConfigForm>>()
const capabilityVisible = ref(false)
const capabilityRow = ref<AgentConfig>()
const openCapabilities = (row: AgentConfig) => {
  capabilityRow.value = row
  capabilityVisible.value = true
}
// 平台未选租户时不展示授权入口。两个按钮分别检查权限，业务 Agent 不允许绑定个人文档。
const hasScope = computed(() => tenantConfigReady.value && (!tenantEnabled.value || !!userStore.tenantId)
  && hasPermission('ai:agent:query'))
const canBindTools = computed(() => hasScope.value && hasPermission('ai:agent:tools'))
const canUseKnowledge = computed(() => hasScope.value && hasPermission('ai:agent:knowledge')
  && hasPermission('ai:document:query'))
const canBindKnowledge = (row: AgentConfig) => canUseKnowledge.value && row.executionMode === 'LEGACY'
const canUseAccess = computed(() => canBindTools.value || canUseKnowledge.value)
const accessVisible = ref(false)
const accessRow = ref<AgentConfig>()
const accessMode = ref<'tools' | 'knowledge'>('knowledge')
const openAccess = (row: AgentConfig, mode: 'tools' | 'knowledge') => {
  accessRow.value = row
  accessMode.value = mode
  accessVisible.value = true
}
const tenantSkills = ref(false)
const canBindTenant = computed(() => tenantConfigReady.value && (!tenantEnabled.value || !!userStore.tenantId) &&
  hasPermission('ai:tenant-skill:query') && hasPermission('ai:tenant-skill:bind'))
const skillVisible = ref(false)
const skillRow = ref<AgentConfig>()
const toolDirectory = ref<InstanceType<typeof AgentToolDirectory>>()
const loading = ref(false)
const tableData = ref<AgentConfig[]>([])

onMounted(() => {
  tableRef.value?.connect(toolbarRef.value!)
  getList()
  void loadTenantConfig().then(() => { tenantConfigReady.value = true })
})

const { isMobile } = useResponsive()
const { selectedRow, handleCurrentChange, clearCurrentRow } = useTableCurrentRow<AgentConfig>(tableRef, isMobile)
const getList = async () => {
  clearCurrentRow()
  loading.value = true
  try {
    tableData.value = await getAgentConfigs()
  } finally {
    loading.value = false
  }
}

const handleEdit = (row: AgentConfig) => formRef.value?.open(row)

const openSkills = (row: AgentConfig, tenant = false) => {
  tenantSkills.value = tenant
  skillRow.value = row
  skillVisible.value = true
}

const handleToggle = async (row: AgentConfig) => {
  await agentApi.updateConfig(row.id, { status: row.status === 1 ? 0 : 1 })
  ElMessage.success(row.status === 1 ? '已禁用' : '已启用')
  getList()
}

const handleCleanData = async () => {
  await ElMessageBox.confirm(
    '将按参数配置的保留期物理删除超期的运行记录/步骤/待办/检查点/对话会话/对话消息（进行中与待审批数据保护，不删除），操作不可恢复，确定执行？',
    '清理运行数据',
    { type: 'warning', confirmButtonText: '执行清理', cancelButtonText: '取消' }
  )
  const result = await agentApi.cleanData()
  ElMessage.success(
    `清理完成：运行 ${result.runDeleted} 条、步骤 ${result.stepDeleted} 条、待办 ${result.todoDeleted} 条、检查点 ${result.checkpointDeleted} 条、后台任务 ${result.taskDeleted} 条、任务事件 ${result.taskEventDeleted} 条、会话 ${result.conversationDeleted} 条、消息 ${result.messageDeleted} 条（${result.durationMs}ms）`
  )
}
</script>

<style scoped>
:deep(.mobile-bottom-actions .actions) { flex-wrap: wrap; }
:deep(.mobile-bottom-actions .actions .el-button) { flex: 1 0 23%; margin: 0; }
</style>
