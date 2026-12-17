<template>
  <div class="app-container">
    <el-card shadow="never" class="search-card">
      <el-form :model="queryParams" inline @submit.prevent>
        <el-form-item label="任务名称">
          <el-input v-model="queryParams.jobName" placeholder="请输入任务名称" clearable style="width: 180px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.status" placeholder="全部状态" clearable style="width: 140px">
            <el-option label="启用" :value="1" />
            <el-option label="停止" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never" class="table-card">
      <vxe-toolbar ref="toolbarRef" custom>
        <template #buttons>
          <el-button v-permission="'ai:agent:job:config'" type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
            新增任务
          </el-button>
          <span v-if="!isMobile" class="job-note">通用 Agent 或团队 · 按租户执行 · 不读取个人文档</span>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-refresh" style="margin-right: 10px" @click="getList" />
        </template>
      </vxe-toolbar>

      <vxe-table id="agentJobTable" ref="tableRef" :data="tableData" :height="tableHeight" :loading="loading"
        :row-config="{ isHover: true }" stripe show-overflow="tooltip">
        <vxe-column type="seq" title="序号" width="60" :seq-method="seqMethod" />
        <vxe-column field="jobName" title="任务名称" min-width="145">
          <template #default="{ row }">
            <el-button type="primary" link @click.stop="history(row)">{{ row.jobName }}</el-button>
          </template>
        </vxe-column>
        <vxe-column field="agentCode" title="执行目标" min-width="145">
          <template #default="{ row }">{{ row.teamCode ? '团队 · ' + row.teamCode : row.agentCode }}</template>
        </vxe-column>
        <vxe-column field="cronExpression" title="Cron 表达式" width="138" />
        <vxe-column field="inputTemplate" title="输入模板" min-width="148" />
        <vxe-column title="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '启用' : '停止' }}</el-tag>
          </template>
        </vxe-column>
        <vxe-column field="lastRunId" title="最近运行" width="110">
          <template #default="{ row }">
            <el-button v-if="row.lastRunId && row.lastRunReadable" type="primary" link size="small"
              @click.stop="runDrawer?.open(row.lastRunId)">
              #{{ row.lastRunId }} 结果
            </el-button>
            <span v-else-if="row.lastRunId" title="仅可查看执行摘要">#{{ row.lastRunId }}</span>
            <span v-else>-</span>
          </template>
        </vxe-column>
        <vxe-column field="updateTime" title="更新时间" width="170">
          <template #default="{ row }">{{ formatDateTime(row.updateTime) }}</template>
        </vxe-column>
        <vxe-column title="操作" width="246" :fixed="isMobile ? null : 'right'">
          <template #default="{ row }">
            <el-button type="primary" link size="small" @click.stop="history(row)">记录</el-button>
            <el-button v-permission="'ai:agent:job:config'" type="primary" link size="small" @click.stop="handleEdit(row)">编辑</el-button>
            <el-button v-permission="'ai:agent:job:run'" type="success" link size="small" :loading="runningId === row.id" @click.stop="handleRun(row)">执行</el-button>
            <el-button v-permission="'ai:agent:job:config'" :type="row.status === 1 ? 'warning' : 'success'" link size="small" @click.stop="handleToggle(row)">
              {{ row.status === 1 ? '停止' : '启用' }}
            </el-button>
            <el-button v-permission="'ai:agent:job:config'" type="danger" link size="small" @click.stop="handleDelete(row)">删除</el-button>
          </template>
        </vxe-column>
      </vxe-table>
      <TablePagination v-model:page-num="queryParams.pageNum" v-model:page-size="queryParams.pageSize"
        :total="total" @change="getList" />
    </el-card>

    <ExecutionHistoryDrawer v-model="viewing" :row="historyRow" @success="getList" />
    <RunDetailDrawer ref="runDrawer" />
    <AgentJobForm ref="formRef" @success="getList" />
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { agentJobApi } from '@/api/ai/agent'
import type { AgentJob } from '@/api/ai/agent'
import { formatDateTime } from '@/utils/dateFormat'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { useResponsive } from '@/composables/useResponsive'
import ExecutionHistoryDrawer from '../../components/ExecutionHistoryDrawer.vue'
import RunDetailDrawer from '../run/components/RunDetailDrawer.vue'
import AgentJobForm from './components/AgentJobForm.vue'

defineOptions({ name: 'AiAgentJob' })

const { tableHeight } = useTableHeight()
const { seqMethod } = useTableSeq({
  currentPage: computed(() => queryParams.pageNum),
  pageSize: computed(() => queryParams.pageSize)
})

const tableRef = ref<VxeTableInstance | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)
const formRef = ref<InstanceType<typeof AgentJobForm>>()
const loading = ref(false)
const runningId = ref<AgentJob['id']>()
const { isMobile } = useResponsive()
const historyRow = ref<AgentJob>()
const runDrawer = ref<InstanceType<typeof RunDetailDrawer>>()
const viewing = ref(false)
let generation = 0
const tableData = ref<AgentJob[]>([])
const total = ref(0)
const queryParams = reactive({ jobName: '', status: undefined as number | undefined, pageNum: 1, pageSize: 10 })

onMounted(() => {
  tableRef.value?.connect(toolbarRef.value!)
  getList()
})

const getList = async () => {
  const current = ++generation
  loading.value = true
  try {
    const result = await agentJobApi.page({
      jobName: queryParams.jobName || undefined,
      status: queryParams.status,
      pageNum: queryParams.pageNum,
      pageSize: queryParams.pageSize
    }).then(r => r.data)
    if (generation !== current) return
    tableData.value = result.records
    total.value = Number(result.total)
  } finally {
    if (generation === current) loading.value = false
  }
}

const handleQuery = () => { queryParams.pageNum = 1; getList() }
const handleReset = () => { queryParams.jobName = ''; queryParams.status = undefined; handleQuery() }

const handleAdd = () => formRef.value?.open('create')
const handleEdit = (row: AgentJob) => formRef.value?.open('update', row)

function history(row: AgentJob) {
  historyRow.value = row
  viewing.value = true
}

// 管理端提交到公共队列，直接进入执行记录。旧客户端仍可同步调用 runOnce。
async function handleRun(row: AgentJob) {
  if (runningId.value != null) return
  runningId.value = row.id
  try {
    const confirmed = await ElMessageBox.confirm(
      '将按当前租户执行任务「' + row.jobName + '」，不使用个人身份。模型调用可能产生费用。',
      '提交执行', { confirmButtonText: '提交执行', cancelButtonText: '取消' }
    ).then(() => true, () => false)
    if (!confirmed) return
    await agentJobApi.submit(row.id)
    history(row)
    await getList()
  } catch {
    // 请求错误由统一拦截器提示，保留原页面供用户重试。
  } finally {
    runningId.value = undefined
  }
}

const handleToggle = async (row: AgentJob) => {
  if (row.status === 1 && !await ElMessageBox.confirm(
    '停止后会取消排队中的周期任务。已经开始的执行可在记录中单独取消。', '停止定时任务'
  ).then(() => true, () => false)) return
  await agentJobApi.changeStatus(row.id, row.status === 1 ? 0 : 1)
  ElMessage.success(row.status === 1 ? '已停止' : '已启用')
  getList()
}

const handleDelete = (row: AgentJob) => {
  ElMessageBox.confirm(`确定删除任务"${row.jobName}"吗？将同步移除调度。`, '提示', { type: 'warning' })
    .then(async () => {
      await agentJobApi.remove(row.id)
      ElMessage.success('删除成功')
      getList()
    }).catch(() => { /* 取消 */ })
}
</script>


<style scoped>
.job-note { margin-left: 14px; color: var(--el-text-color-secondary); font-size: 13px; }
</style>
