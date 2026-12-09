<template>
  <el-dialog v-model="visible" title="AI 进度摘要" :width="isMobile ? '94%' : '480px'" append-to-body>
    <p v-if="loading" role="status">正在生成进度摘要…</p>
    <el-alert v-else-if="error" :title="error" type="error" :closable="false" show-icon />
    <p v-else-if="result?.value" class="progress-text">{{ result.value.text }}</p>
    <div v-if="result?.runId" class="progress-run">
      <span>运行 ID {{ result.runId }}</span>
      <router-link v-if="canViewHistory" :to="{ path: '/ai/agent/run', query: { runId: result.runId } }">
        查看运行记录
      </router-link>
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button type="primary" :loading="loading" :disabled="!instanceId" @click="loadSummary">重新生成</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { processInstanceApi, type InstanceProgressSummary } from '@/api/workflow/process-instance'
import { useResponsive } from '@/composables/useResponsive'
import { hasAllPermissions } from '@/directives/permission'

defineOptions({ name: 'InstanceProgressSummaryDialog' })

const props = defineProps<{
  modelValue: boolean
  /** 当前实例 ID。打开或切换实例时重新取摘要。 */
  instanceId?: string
}>()
const emit = defineEmits<{ (event: 'update:modelValue', value: boolean): void }>()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})
const { isMobile } = useResponsive()
const canViewHistory = computed(() => hasAllPermissions(['ai:agent:list']))
const loading = ref(false)
const result = ref<InstanceProgressSummary>()
const error = ref('')
let activeRequest: AbortController | undefined

async function loadSummary() {
  // 关闭、重试或切换实例时，旧结果不能覆盖当前摘要。
  activeRequest?.abort()
  result.value = undefined
  error.value = ''
  loading.value = false
  if (!props.modelValue || !props.instanceId) return

  const request = new AbortController()
  activeRequest = request
  loading.value = true
  try {
    const summary = await processInstanceApi.summarizeProgress(props.instanceId, request.signal)
    if (request.signal.aborted) return
    result.value = summary
    if (summary.status !== 'SUCCEEDED' || !summary.value) {
      error.value = summary.failureReason || '生成进度摘要失败，请重试。'
    }
  } catch (failure) {
    if (!request.signal.aborted) error.value = failure instanceof Error ? failure.message : '生成进度摘要失败，请重试。'
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

watch([() => props.modelValue, () => props.instanceId], loadSummary, { immediate: true })
onBeforeUnmount(() => activeRequest?.abort())
</script>

<style scoped>
.progress-text {
  margin: 0;
  line-height: 1.65;
}

.progress-run {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-top: 12px;
  color: var(--el-text-color-secondary);
}

.progress-run a {
  color: var(--el-color-primary);
}
</style>
