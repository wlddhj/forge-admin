<template>
  <div v-if="mayRead" class="citations">
    <el-button v-for="(item, index) in items" :key="index" link type="primary" :loading="loading === index"
      @click="locate(index)">
      文档 #{{ item.documentId }} · {{ fields[item.field] }} {{ item.start }}–{{ item.end }}
    </el-button>
    <p v-if="failed" class="error">引用已失效或无法读取，请核对权限并重新检索。</p>
    <article v-if="excerpt">
      <strong>{{ excerpt.fileName }}</strong>
      <small>{{ excerpt.citation }}</small>
      <p>{{ excerpt.snippet }}</p>
      <el-button link type="primary" @click="excerpt = undefined">收起片段</el-button>
    </article>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { agentAccessApi, type CitationExcerpt, type KnowledgeCitation } from '@/api/ai/agentAccess'
import { hasPermission } from '@/directives/permission'

/** 运行步骤按 stepId 挂载。对话来源经过过滤须保留原下标，审计详情用原列表顺序。每次点击重新校验文档。 */
const props = defineProps<{ stepId: number | string; agentId: number | string; items: (KnowledgeCitation & { index?: number })[] }>()
const fields = { fileName: '文件名', content: '正文', summary: '摘要' }
const mayRead = computed(() => ['ai:agent:run', 'ai:agent:query', 'ai:agent:knowledge', 'ai:document:query']
  .every(code => hasPermission(code)))
const excerpt = ref<CitationExcerpt>()
const loading = ref<number>()
const failed = ref(false)
let version = 0
const locate = async (index: number) => {
  const current = ++version
  loading.value = index
  failed.value = false
  excerpt.value = undefined
  try {
    const result = await agentAccessApi.citation(props.agentId, props.stepId, props.items[index].index ?? index)
    if (current === version) excerpt.value = result
  } catch {
    if (current === version) failed.value = true
  } finally {
    if (current === version) loading.value = undefined
  }
}
</script>

<style scoped>
.citations { display: flex; gap: 8px; flex-wrap: wrap; margin-top: 8px; }
.citations .el-button { margin: 0; white-space: normal; height: auto; }
article { width: 100%; background: var(--el-fill-color-light); padding: 12px; border-radius: 6px; overflow-wrap: anywhere; }
small { display: block; color: var(--el-text-color-secondary); }
p { white-space: pre-wrap; line-height: 1.7; }
.error { color: var(--el-color-danger); }
</style>
