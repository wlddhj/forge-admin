<template>
  <el-dialog v-model="dialogVisible" title="编辑 Agent 配置" width="640px" class="dialog-form-responsive">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="120px">
      <el-form-item label="Agent 名称" prop="agentName">
        <el-input v-model="formData.agentName" maxlength="100" placeholder="请输入 Agent 名称" />
      </el-form-item>
      <el-form-item label="描述">
        <el-input v-model="formData.description" maxlength="500" placeholder="请输入描述" />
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
          <el-select v-if="hasPermission('ai:model:query')" v-model="decisionModelId" clearable placeholder="跟随默认文本模型">
            <el-option v-for="model in modelOptions" :key="model.id" :label="model.modelName" :value="model.id" />
          </el-select>
          <small v-else>保留原模型，可在能力预览中核对。</small>
        </el-form-item>
        <el-form-item label="每轮工具数">
          <el-input-number v-model="formData.toolsPerStep" :min="1" :max="ceiling?.toolsPerStep ?? undefined" />
          <small v-if="ceiling?.toolsPerStep">代码上限 {{ ceiling.toolsPerStep }}</small>
        </el-form-item>
        <el-form-item label="运行时限（秒）">
          <el-input-number v-model="formData.timeoutSeconds" :min="1" :max="ceiling?.timeoutSeconds ?? undefined" />
          <small v-if="ceiling?.timeoutSeconds">代码上限 {{ ceiling.timeoutSeconds }} 秒</small>
        </el-form-item>
      </template>
      <el-form-item v-else label="模型绑定">
        <el-input v-model="formData.modelBindings" type="textarea" :rows="4"
          placeholder="JSON：{&quot;decision&quot;:{&quot;modelType&quot;:&quot;text&quot;},&quot;multimodal&quot;:{&quot;modelType&quot;:&quot;multimodal&quot;},&quot;summary&quot;:{&quot;modelType&quot;:&quot;text&quot;}}，modelId 优先" />
        <small v-if="isAssistantChat">工具决策默认使用快速模式。设置 decision.fastResponse 为 false 可沿用模型的思考设置。</small>
      </el-form-item>
      <el-form-item label="步数上限">
        <el-input-number v-model="formData.maxSteps" :min="1" :max="ceiling?.maxSteps ?? 50" />
        <small v-if="ceiling?.maxSteps">代码上限 {{ ceiling.maxSteps }}</small>
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="formData.remark" maxlength="255" type="textarea" placeholder="请输入备注（可选）" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitLoading" @click="handleSubmit">
        {{ canPreview ? '预览变更' : '确定' }}
      </el-button>
    </template>
  </el-dialog>
  <AgentCapabilityDrawer v-model="previewVisible" :row="currentRow" :draft="draft" :saving="submitLoading" @save="save" />
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { modelApi, type ModelConfigResponse } from '@/api/ai/model'
import { agentApi } from '@/api/ai/agent'
import { agentCapabilityApi, type AgentDraft, type CapabilityBudget } from '@/api/ai/agentCapability'
import { hasPermission } from '@/directives/permission'
import AgentCapabilityDrawer from './AgentCapabilityDrawer.vue'
import type { AgentConfig } from '@/api/ai/agent'

defineOptions({ name: 'AgentConfigForm' })

const dialogVisible = ref(false)
const submitLoading = ref(false)
const formRef = ref<FormInstance>()
const currentRow = ref<AgentConfig>()
const draft = ref<AgentDraft>()
const ceiling = ref<CapabilityBudget>()
const canPreview = ref(false)
const previewVisible = ref(false)
let generation = 0
let originalDecision: number | undefined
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
  const current = ++generation
  currentRow.value = row
  previewVisible.value = false
  draft.value = undefined
  ceiling.value = undefined
  canPreview.value = row.graphKey === 'conversational-assistant' && hasPermission('ai:agent:query')
  // 编辑时先展示业务定义的限制，预览和保存仍由服务端按最新定义校验。
  if (canPreview.value && row.executionMode === 'BUSINESS') {
    agentCapabilityApi.preview(row.id, false).then(result => {
      if (current === generation) ceiling.value = result.ceiling
    }).catch(() => { /* 允许修复失效配置。 */ })
  }
  isBusiness.value = row.executionMode === 'BUSINESS'
  isAssistantChat.value = !isBusiness.value && row.agentCode === 'conversational-assistant' && row.graphKey === 'conversational-assistant'
  if (isBusiness.value) {
    try {
      decisionModelId.value = JSON.parse(row.modelBindings || '{}')?.decision?.modelId
    } catch {
      decisionModelId.value = undefined
    }
    originalDecision = decisionModelId.value
    modelOptions.value = []
    if (hasPermission('ai:model:query')) {
      modelApi.list('text')
        .then(res => { if (current === generation) modelOptions.value = res.data.filter(model => model.status === 1) })
        .catch(() => { /* 请求拦截器显示错误，保留当前绑定。 */ })
    }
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
  const changes = { ...formData, modelBindings: formData.modelBindings.trim() || '{}' }
  if (isBusiness.value) {
    let bindings: Record<string, unknown> = {}
    try {
      const previous = JSON.parse(changes.modelBindings || '{}')
      if (previous && typeof previous === 'object' && !Array.isArray(previous)) bindings = previous
    } catch { /* 用当前所选模型修复旧配置。 */ }
    // 未切换决策模型时保留该节点的其他设置，避免只改提示词也改写模型。
    if (!bindings.decision || originalDecision !== decisionModelId.value) {
      bindings.decision = decisionModelId.value ? { modelId: decisionModelId.value } : { modelType: 'text' }
    }
    changes.modelBindings = JSON.stringify(bindings)
  }
  draft.value = changes
  if (canPreview.value) previewVisible.value = true
  else await save()
}

/** 仅保存本次预览过的草稿。其他编排图沿用原编辑流程。 */
async function save(revision?: string) {
  if (!draft.value || !currentRow.value || submitLoading.value) return
  submitLoading.value = true
  try {
    await agentApi.updateConfig(currentRow.value.id, draft.value, revision)
    previewVisible.value = false
    ElMessage.success('更新成功')
    dialogVisible.value = false
    emit('success')
  } finally {
    submitLoading.value = false
  }
}

/** 由配置列表传入完整记录，打开时清理上一份预览。 */
defineExpose({ open })
</script>

<style scoped>
small { color: var(--el-text-color-secondary); margin-inline-start: 10px; }
</style>
