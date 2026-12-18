<template>
  <el-dialog v-model="visible" title="排查流程异常" :width="isMobile ? '94%' : '620px'" append-to-body>
    <div v-if="loading" class="diagnosis-loading" role="status">正在核验流程实例…</div>
    <el-alert v-else-if="error" :title="error" type="error" :closable="false" show-icon />
    <InstanceDiagnosisDetails v-else-if="diagnosis" :diagnosis="diagnosis">
      <template #receipt="{ record }">
        <CallbackReceipt v-if="visible && instanceId" :instance-id="instanceId" :record-id="record.recordId" />
      </template>
    </InstanceDiagnosisDetails>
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
import CallbackReceipt from './CallbackReceipt.vue'
import InstanceDiagnosisDetails from './InstanceDiagnosisDetails.vue'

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
</style>
