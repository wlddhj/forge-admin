<template>
  <el-dialog v-model="dialogVisible" title="编辑 Agent 配置" width="640px" class="dialog-form-responsive">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="120px">
      <el-form-item label="Agent 名称">
        <el-input v-model="formData.agentName" placeholder="请输入 Agent 名称" />
      </el-form-item>
      <el-form-item label="描述">
        <el-input v-model="formData.description" placeholder="请输入描述" />
      </el-form-item>
      <el-form-item :label="isBusiness ? '任务指导' : '系统提示词'">
        <el-input v-model="formData.systemPrompt" type="textarea" :rows="4"
          :placeholder="isBusiness ? '填写业务表达、语气或任务偏好' : '决策/总结节点的系统提示词'" />
      </el-form-item>
      <el-form-item label="用户提示词模板">
        <el-input v-model="formData.userPromptTemplate" type="textarea" :rows="2" placeholder="支持 {input} 占位符" />
      </el-form-item>
      <template v-if="isBusiness">
        <el-form-item label="决策模型">
          <el-select v-model="decisionModelId" clearable placeholder="跟随默认文本模型">
            <el-option v-for="model in modelOptions" :key="model.id" :label="model.modelName" :value="model.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="每轮工具数">
          <el-input-number v-model="formData.toolsPerStep" :min="1" />
        </el-form-item>
        <el-form-item label="运行时限（秒）">
          <el-input-number v-model="formData.timeoutSeconds" :min="1" />
        </el-form-item>
      </template>
      <el-form-item v-else label="模型绑定">
        <el-input v-model="formData.modelBindings" type="textarea" :rows="4"
          placeholder="JSON：{&quot;decision&quot;:{&quot;modelType&quot;:&quot;text&quot;},&quot;multimodal&quot;:{&quot;modelType&quot;:&quot;multimodal&quot;},&quot;summary&quot;:{&quot;modelType&quot;:&quot;text&quot;}}，modelId 优先" />
        <small v-if="isAssistantChat">工具决策默认使用快速模式。设置 decision.fastResponse 为 false 可沿用模型的思考设置。</small>
      </el-form-item>
      <el-form-item label="步数上限">
        <el-input-number v-model="formData.maxSteps" :min="1" :max="50" />
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="formData.remark" type="textarea" placeholder="请输入备注（可选）" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitLoading" @click="handleSubmit">确定</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { modelApi, type ModelConfigResponse } from '@/api/ai/model'
import { agentApi } from '@/api/ai/agent'
import type { AgentConfig } from '@/api/ai/agent'

defineOptions({ name: 'AgentConfigForm' })

const dialogVisible = ref(false)
const submitLoading = ref(false)
const formRef = ref<FormInstance>()
const currentId = ref<number>()
const isBusiness = ref(false)
const isAssistantChat = ref(false)
const decisionModelId = ref<number>()
const modelOptions = ref<ModelConfigResponse[]>([])

const formData = reactive({
  agentName: '',
  description: '',
  systemPrompt: '',
  userPromptTemplate: '',
  modelBindings: '',
  maxSteps: 8,
  toolsPerStep: undefined as number | undefined,
  timeoutSeconds: undefined as number | undefined,
  remark: ''
})

const formRules: FormRules = {
  agentName: [{ required: true, message: '请输入 Agent 名称', trigger: 'blur' }]
}

/** 加载当前配置。业务模型下拉保留已有绑定，并支持跟随默认文本模型。 */
const open = (row: AgentConfig) => {
  currentId.value = row.id
  isBusiness.value = row.executionMode === 'BUSINESS'
  isAssistantChat.value = !isBusiness.value && row.agentCode === 'conversational-assistant' && row.graphKey === 'conversational-assistant'
  if (isBusiness.value) {
    try {
      decisionModelId.value = JSON.parse(row.modelBindings || '{}')?.decision?.modelId
    } catch {
      decisionModelId.value = undefined
    }
    modelOptions.value = []
    modelApi.list('text')
      .then(res => { modelOptions.value = res.data.filter(model => model.status === 1) })
      .catch(() => { /* 请求拦截器显示错误，保留当前绑定。 */ })
  }
  Object.assign(formData, {
    agentName: row.agentName,
    description: row.description || '',
    systemPrompt: row.systemPrompt || '',
    userPromptTemplate: row.userPromptTemplate || '',
    modelBindings: row.modelBindings || '',
    maxSteps: row.maxSteps,
    toolsPerStep: isBusiness.value ? row.toolsPerStep ?? 1 : undefined,
    timeoutSeconds: isBusiness.value ? row.timeoutSeconds ?? 30 : undefined,
    remark: row.remark || ''
  })
  dialogVisible.value = true
}

const emit = defineEmits(['success'])

const handleSubmit = async () => {
  if (!formRef.value) return
  await formRef.value.validate()
  if (!isBusiness.value && formData.modelBindings.trim()) {
    try {
      JSON.parse(formData.modelBindings)
    } catch {
      ElMessage.error('模型绑定必须是合法 JSON')
      return
    }
  }
  submitLoading.value = true
  try {
    const changes = { ...formData }
    if (isBusiness.value) {
      let bindings: Record<string, unknown> = {}
      try {
        const previous = JSON.parse(changes.modelBindings || '{}')
        if (previous && typeof previous === 'object' && !Array.isArray(previous)) bindings = previous
      } catch { /* 用当前所选模型修复旧配置。 */ }
      bindings.decision = decisionModelId.value ? { modelId: decisionModelId.value } : { modelType: 'text' }
      changes.modelBindings = JSON.stringify(bindings)
    }
    await agentApi.updateConfig(currentId.value!, changes)
    ElMessage.success('更新成功')
    dialogVisible.value = false
    emit('success')
  } finally {
    submitLoading.value = false
  }
}

defineExpose({ open })
</script>
