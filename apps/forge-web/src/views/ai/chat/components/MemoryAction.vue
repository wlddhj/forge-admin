<template>
  <el-button v-if="allowed" link type="primary" size="small"
    title="用默认文本模型从本轮问答提取偏好，核对后再保存" @click="open = true">
    添加个人偏好
  </el-button>
  <MemoryFormDialog v-if="open && allowed" v-model="open" scope="PERSONAL" v-bind="source" />
</template>

<script setup lang="ts">
import { computed, onDeactivated, ref, watch } from 'vue'
import type { MessageResponse } from '@/api/ai/chat'
import type { MemoryId } from '@/api/ai/memory'
import { canSuggestMemory } from './memorySource'
import MemoryFormDialog from './MemoryFormDialog.vue'

// Agent 和团队传入已成功的运行编号，普通对话传入服务端返回的消息。弹窗只接收来源编号。
const props = defineProps<{ runId?: MemoryId; reply?: MessageResponse }>()
const open = ref(false)
const source = computed(() => ({ sourceRunId: props.runId, sourceReplyId: props.reply?.id }))
const allowed = computed(() => {
  const reply = props.reply
  if (reply && (reply.role !== 'assistant' || reply.status !== 1 || !reply.questionLinked || !reply.content?.trim())) {
    return false
  }
  return canSuggestMemory(source.value)
})

// 切换回复或失去权限时销毁弹窗，避免旧草稿在缓存页面恢复后重新出现。
watch([() => props.runId, () => props.reply?.id, allowed], () => { open.value = false })
onDeactivated(() => { open.value = false })
</script>
