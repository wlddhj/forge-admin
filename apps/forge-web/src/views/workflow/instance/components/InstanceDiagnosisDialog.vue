<template>
  <el-dialog v-model="visible" title="排查流程异常" :width="isMobile ? '94%' : '620px'" append-to-body>
    <div v-if="loading" class="diagnosis-loading" role="status">正在查询实例及回调记录…</div>
    <el-alert v-else-if="error" :title="error" type="error" :closable="false" show-icon />
    <template v-else-if="diagnosis">
      <el-tag v-if="diagnosis.diagnosisMode" class="diagnosis-mode"
        :type="diagnosis.diagnosisMode === 'AGENT' ? 'success' : 'info'" effect="plain">
        {{ diagnosis.diagnosisMode === 'AGENT' ? 'Agent 自主查证' : '规则诊断' }}
      </el-tag>
      <span v-if="diagnosis.runId" class="diagnosis-run-id">运行 ID {{ diagnosis.runId }}</span>
      <el-alert :title="diagnosis.title" type="info" :closable="false" show-icon />
      <ul class="diagnosis-list">
        <li v-for="finding in diagnosis.findings" :key="finding">{{ finding }}</li>
      </ul>

      <!-- 仅展示服务端实际执行的步骤，来源区分模型选择和系统核验。 -->
      <template v-if="diagnosis.steps?.length">
        <h3 class="diagnosis-heading">查证过程</h3>
        <ol class="diagnosis-list diagnosis-steps">
          <li v-for="step in diagnosis.steps" :key="step.title">
            <strong>{{ step.title }}</strong>
            <span class="diagnosis-step-source">{{ step.source === 'AGENT' ? 'Agent 调用' : '系统核验' }}</span>
            <div>{{ step.summary }}</div>
          </li>
        </ol>
      </template>

      <template v-if="diagnosis.deliveries.length">
        <h3 class="diagnosis-heading">投递证据</h3>
        <el-collapse>
          <el-collapse-item v-for="record in diagnosis.deliveries" :key="record.recordId" :name="record.recordId">
            <template #title>
              {{ record.callbackName || '业务回调' }} · {{ record.statusLabel }}
              <el-tag v-if="diagnosis.citedRecordIds?.includes(record.recordId)" class="diagnosis-citation"
                size="small" effect="plain">
                结论引用
              </el-tag>
            </template>
            <el-descriptions :column="isMobile ? 1 : 2" size="small" border>
              <el-descriptions-item label="记录 ID">{{ record.recordId }}</el-descriptions-item>
              <el-descriptions-item label="投递时间">{{ formatDateTime(record.createTime) }}</el-descriptions-item>
              <el-descriptions-item label="HTTP 状态">{{ record.httpStatus ?? '未收到响应' }}</el-descriptions-item>
              <el-descriptions-item label="重试次数">{{ record.retryCount ?? '—' }}</el-descriptions-item>
            </el-descriptions>
          </el-collapse-item>
        </el-collapse>
      </template>

      <h3 class="diagnosis-heading">下一步</h3>
      <ul class="diagnosis-list">
        <li v-for="step in diagnosis.nextSteps" :key="step">{{ step }}</li>
      </ul>
      <div v-if="diagnosis.aiSuggestion" class="diagnosis-advice">
        <h3 class="diagnosis-heading">AI 排查建议</h3>
        <p>{{ diagnosis.aiSuggestion }}</p>
      </div>
    </template>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button type="primary" :loading="loading" :disabled="!instanceId" @click="loadDiagnosis">
        重新排查
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { processInstanceApi, type InstanceDiagnosis } from '@/api/workflow/process-instance'
import { useResponsive } from '@/composables/useResponsive'
import { formatDateTime } from '@/utils/dateFormat'

defineOptions({ name: 'InstanceDiagnosisDialog' })

const props = defineProps<{
  modelValue: boolean
  /** 当前详情的实例 ID。实例改变时清除上一条诊断结果。 */
  instanceId?: string
}>()
const emit = defineEmits<{ (event: 'update:modelValue', value: boolean): void }>()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})
const { isMobile } = useResponsive()
const diagnosis = ref<InstanceDiagnosis>()
const loading = ref(false)
const error = ref('')
let activeRequest: AbortController | undefined

const loadDiagnosis = async () => {
  // 切换实例或关闭时取消旧请求，避免其结果覆盖当前实例。
  activeRequest?.abort()
  diagnosis.value = undefined
  error.value = ''
  if (!props.modelValue || !props.instanceId) {
    loading.value = false
    return
  }
  const request = new AbortController()
  activeRequest = request
  loading.value = true
  try {
    const result = await processInstanceApi.diagnose(props.instanceId, request.signal)
    if (!request.signal.aborted) diagnosis.value = result
  } catch {
    if (!request.signal.aborted) error.value = '排查暂未完成，请稍后重试。'
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

watch([() => props.modelValue, () => props.instanceId], loadDiagnosis, { immediate: true })
onBeforeUnmount(() => activeRequest?.abort())
</script>

<style scoped>
.diagnosis-loading {
  padding: 20px 0;
  color: var(--el-text-color-secondary);
}

.diagnosis-heading {
  margin: 16px 0 8px;
  font-size: var(--el-font-size-base);
}

.diagnosis-list {
  padding-inline-start: 20px;
  line-height: 1.7;
}

.diagnosis-mode {
  margin-bottom: 10px;
}

.diagnosis-run-id {
  margin-inline-start: 8px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}

.diagnosis-steps li + li {
  margin-top: 8px;
}

.diagnosis-step-source {
  margin-inline-start: 8px;
  color: var(--el-text-color-secondary);
}

.diagnosis-citation {
  margin-inline-start: 8px;
}

.diagnosis-advice p {
  margin: 0;
  white-space: pre-wrap;
}
</style>
