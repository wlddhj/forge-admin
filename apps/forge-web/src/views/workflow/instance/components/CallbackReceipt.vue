<template>
  <div v-if="allowed" class="receipt">
    <div class="action">
      <el-button type="primary" link :loading="loading" @click="query">查询接收方回执</el-button>
      <span>仅向已登记的服务发送报文指纹</span>
    </div>
    <el-alert v-if="receipt" :title="receipt.available ? '接收方回执 · 仅供参考' : '缺少接收方回执'"
      :description="receipt.message" :type="receipt.available ? 'info' : 'warning'" :closable="false" show-icon />
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { mcpApi, type McpReceipt } from '@/api/ai/mcp'
import { hasAllPermissions } from '@/directives/permission'
import { useUserStore } from '@/stores/user'

const props = defineProps<{ instanceId: string; recordId: string }>()
const user = useUserStore()
const allowed = computed(() => hasAllPermissions(['ai:mcp:use', 'workflow:instance:query', 'workflow:callback:query']))
const receipt = ref<McpReceipt>()
const loading = ref(false)
let current: AbortController | undefined

/** 回执独立于本地诊断。每次点击只查当前投递，失败时清除旧回执。 */
async function query() {
  if (!allowed.value || loading.value) return
  receipt.value = undefined
  const request = new AbortController()
  current = request
  loading.value = true
  try {
    const reply = await mcpApi.receipt(props.instanceId, props.recordId, request.signal)
    if (!request.signal.aborted) receipt.value = reply
  } catch {
    if (!request.signal.aborted) {
      receipt.value = { available: false, message: '查询未完成，无法确认接收方处理结果。本地投递结果不变。' }
    }
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

/** 身份、权限或投递变化后丢弃在途结果，不自动重查。 */
function clear() {
  current?.abort()
  receipt.value = undefined
  loading.value = false
}
watch([allowed, () => user.userInfo?.userId, () => user.tenantId, () => props.instanceId, () => props.recordId],
  clear, { flush: 'sync' })
onDeactivated(clear)
onBeforeUnmount(clear)
</script>

<style scoped>
.receipt { margin-top: 10px; }
.action { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; color: var(--el-text-color-secondary); font-size: 12px; }
.receipt .el-alert { margin-top: 8px; }
</style>
