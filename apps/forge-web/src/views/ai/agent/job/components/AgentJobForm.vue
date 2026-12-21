<template>
  <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px" class="dialog-form-responsive">
    <el-alert type="info" :closable="false" show-icon style="margin-bottom: 16px"
      title="按租户执行，不读取个人文档。需要按本人权限检查流程积压时，请新建 BOT 巡检。" />
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="110px">
      <el-form-item label="任务名称" prop="jobName">
        <el-input v-model="formData.jobName" placeholder="请输入任务名称" />
      </el-form-item>
      <el-form-item v-if="canChooseTeam || target === 'team'" label="执行目标">
        <el-radio-group v-model="target" :disabled="!canChooseTeam">
          <el-radio value="agent">单个 Agent</el-radio>
          <el-radio value="team">Agent 团队</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="target === 'team'" label="团队" prop="teamCode">
        <el-select v-model="formData.teamCode" :disabled="!canChooseTeam" placeholder="请选择已启用的团队">
          <el-option v-for="team in teams" :key="team.teamCode" :label="team.teamName" :value="team.teamCode" />
        </el-select>
      </el-form-item>
      <el-form-item v-else label="Agent" prop="agentCode">
        <el-select v-model="formData.agentCode" placeholder="请选择 Agent" style="width: 100%">
          <el-option v-for="agent in agentList" :key="agent.agentCode" :label="agent.agentName" :value="agent.agentCode" />
        </el-select>
      </el-form-item>
      <el-form-item label="Cron 表达式" prop="cronExpression">
        <el-input v-model="formData.cronExpression" placeholder="如 0 0 8 * * ?（每天 8 点）" />
      </el-form-item>
      <el-form-item label="输入模板" prop="inputTemplate">
        <el-input v-model="formData.inputTemplate" type="textarea" :rows="4"
          placeholder="每次调度发给 Agent 的固定指令，支持占位符：{date} 当日、{yesterday} 昨日、{datetime} 当前时刻" />
      </el-form-item>
      <el-form-item v-if="!isEdit" label="状态" prop="status">
        <el-radio-group v-model="formData.status">
          <el-radio :value="1">启用</el-radio>
          <el-radio :value="0">停止</el-radio>
        </el-radio-group>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitLoading" @click="handleSubmit">确定</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, reactive, computed } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { agentJobApi, getAgentConfigs, type AgentConfig, type AgentJob } from '@/api/ai/agent'
import type { JobSettings } from '@/api/ai/automationCenter'
import { getAgentTeams, type AgentTeam } from '@/api/ai/agentTeam'
import { hasPermission } from '@/directives/permission'

defineOptions({ name: 'AgentJobForm' })

const dialogVisible = ref(false)
const dialogTitle = ref('')
const isEdit = ref(false)
const submitLoading = ref(false)
const formRef = ref<FormInstance>()
const currentId = ref<AgentJob['id']>()
const agentList = ref<AgentConfig[]>([])
const target = ref<'agent' | 'team'>('agent')
const canChooseTeam = computed(() => hasPermission('ai:team:query'))
const teams = ref<AgentTeam[]>([])

const formData = reactive({
  jobName: '',
  agentCode: '',
  teamCode: '',
  cronExpression: '',
  inputTemplate: '',
  status: 1
})

const formRules: FormRules = {
  jobName: [{ required: true, message: '请输入任务名称', trigger: 'blur' }],
  teamCode: [{ required: true, message: '请选择团队', trigger: 'change' }],
  agentCode: [{ required: true, message: '请选择 Agent', trigger: 'change' }],
  cronExpression: [{ required: true, message: '请输入 cron 表达式', trigger: 'blur' }]
}

// 只有真正打开编辑器才加载选项。多次切换目标时丢弃前一次目录响应。
let generation = 0
/** 旧入口默认单个 Agent，自动化中心可以预选团队。仅在拥有团队查询权限时加载目录，编辑时以原任务为准。 */
const open = (type: 'create' | 'update', row?: JobSettings, initial: 'agent' | 'team' = 'agent') => {
  formRef.value?.resetFields()
  target.value = row?.teamCode || (type === 'create' && initial === 'team' && canChooseTeam.value) ? 'team' : 'agent'
  const current = ++generation
  agentList.value = []
  teams.value = []
  getAgentConfigs(1).then(list => {
    if (current === generation) agentList.value = list.filter(item => item.executionMode !== 'BUSINESS')
  }).catch(() => {})
  if (canChooseTeam.value) getAgentTeams(1).then(list => {
    if (current === generation) teams.value = list
  }).catch(() => {})
  if (type === 'create') {
    dialogTitle.value = '新增 Agent 任务'
    isEdit.value = false
    Object.assign(formData, { jobName: '', agentCode: '', teamCode: '', cronExpression: '', inputTemplate: '', status: 1 })
  } else if (row) {
    dialogTitle.value = '编辑 Agent 任务'
    isEdit.value = true
    currentId.value = row.id
    Object.assign(formData, {
      jobName: row.jobName,
      agentCode: row.agentCode || '',
      teamCode: row.teamCode || '',
      cronExpression: row.cronExpression,
      inputTemplate: row.inputTemplate || '',
      status: row.status
    })
  }
  dialogVisible.value = true
}

const emit = defineEmits(['success'])

const handleSubmit = async () => {
  if (!formRef.value || submitLoading.value) return
  await formRef.value.validate()
  // 编辑时显式清空另一目标，避免后端按局部更新保留旧编码。
  const payload = { ...formData, agentCode: target.value === 'agent' ? formData.agentCode : '',
    teamCode: target.value === 'team' ? formData.teamCode : '' }
  submitLoading.value = true
  try {
    if (isEdit.value) {
      await agentJobApi.update(currentId.value!, payload)
      ElMessage.success('更新成功')
    } else {
      await agentJobApi.add(payload)
      ElMessage.success('新增成功')
    }
    dialogVisible.value = false
    emit('success')
  } finally {
    submitLoading.value = false
  }
}

defineExpose({ open })
</script>
