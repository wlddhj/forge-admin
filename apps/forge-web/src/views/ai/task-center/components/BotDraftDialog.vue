<template>
  <el-dialog v-model="visible" :title="row.title + (isProjectInspection(row) ? ' · 巡检结果' : ' · 巡检草稿')" width="min(650px, 94vw)" append-to-body destroy-on-close>
    <div v-loading="loading" class="draft">{{ text }}</div>
    <template #footer><el-button @click="visible = false">关闭</el-button></template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { botApi } from '@/api/ai/bot'
import type { TaskRow } from '@/api/ai/taskCenter'
import { isProjectInspection } from '../presentation'

defineOptions({ name: 'BotDraftDialog' })
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row: TaskRow }>()
const loading = ref(false)
const text = ref('')

// 只从 BOT 原接口读取本人草稿。运行查询权限不能代替模板、工具和负责人授权。
watch(() => visible.value ? props.row : null, async (row, _, cleanup) => {
  let current = true
  cleanup(() => { current = false })
  text.value = ''
  if (row?.source !== 'BOT' || !row.targetId || row.state !== 'SUCCEEDED') return
  loading.value = true
  try {
    const draft = await botApi.draft(row.targetId, row.recordId)
    if (current) text.value = draft
  } catch {
    if (current) visible.value = false
  } finally {
    if (current) loading.value = false
  }
}, { immediate: true })
</script>

<style scoped>
.draft { min-height: 100px; max-height: 62vh; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.7; }
</style>
