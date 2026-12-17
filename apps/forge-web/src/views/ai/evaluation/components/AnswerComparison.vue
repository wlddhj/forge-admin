<template>
  <template v-if="fields">
    <dl>
      <div v-for="field in names" :key="field.key" :class="{ changed: other && fields[field.key] !== other[field.key] }">
        <dt>{{ field.label }}</dt>
        <dd>{{ fields[field.key] }}</dd>
      </div>
    </dl>
    <details>
      <summary>原始输出</summary>
      <pre>{{ answer.output }}</pre>
    </details>
  </template>
  <pre v-else-if="answer.output">{{ answer.output }}</pre>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { ResultRow } from '@/api/ai/evaluation'

defineOptions({ name: 'AnswerComparison' })
const props = defineProps<{ answer: ResultRow; reference?: ResultRow }>()
const names = [
  { key: 'summary', label: '结论' }, { key: 'evidence', label: '证据' }, { key: 'next', label: '下一步' }
] as const

/** 仅拆分服务端判定结构合格的字符串，其他输出按原样转义显示，不将模型内容当作 HTML。 */
function parse(row?: ResultRow) {
  if (!row || row.outcome === 'FORMAT' || row.outcome === 'FAILED') return
  try {
    const text = JSON.parse(row.output)
    if (text && names.every(f => typeof text[f.key] === 'string')) {
      return text as Record<typeof names[number]['key'], string>
    }
  } catch {
    return undefined
  }
}
const fields = computed(() => parse(props.answer))
const other = computed(() => parse(props.reference))
</script>

<style scoped>
dl { margin: 10px 0 6px; max-height: 300px; overflow: auto; }
dl div { display: grid; grid-template-columns: 52px minmax(0, 1fr); padding: 4px 6px; border-radius: 4px; }
dt, summary { color: var(--el-text-color-secondary); font-size: 12px; }
dd { margin: 0; white-space: pre-wrap; color: var(--el-text-color-primary); }
.changed { background: var(--el-color-warning-light-9); }
.changed dt { color: var(--el-color-warning-dark-2); }
details { margin: 6px 0; }
summary { cursor: pointer; }
pre { white-space: pre-wrap; overflow-wrap: anywhere; max-height: 300px; overflow: auto; font: inherit; }
</style>
