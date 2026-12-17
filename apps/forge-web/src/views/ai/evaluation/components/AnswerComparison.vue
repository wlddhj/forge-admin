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
import type { ResultRow, Strategy } from '@/api/ai/evaluation'

defineOptions({ name: 'AnswerComparison' })
const props = defineProps<{ answer: ResultRow; reference?: ResultRow; strategy?: Strategy }>()
// 依照冻结的协议逐字段比较，未知输出始终可展开原文。
const fieldsByStrategy: Record<Strategy, Record<string, string>> = {
  FACT: { summary: '结论', evidence: '证据', next: '下一步' },
  SUMMARY: { stage: '阶段', text: '摘要' },
  TITLE: { title: '标题' },
  TEMPLATE: { name: '名称', sections: '条款', fields: '变量' },
  SKILL: { code: '编码', name: '名称', description: '用途', instructions: '步骤' }
}
const names = computed(() => Object.entries(fieldsByStrategy[props.strategy || 'FACT']).map(([key, label]) => ({ key, label })))

/** 仅拆分服务端判定结构合格的答卷。条款、变量和步骤只渲染文本，禁止执行模型返回的 HTML。 */
function parse(row?: ResultRow) {
  if (!row || row.outcome === 'FORMAT' || row.outcome === 'FAILED') return
  try {
    const text: Record<string, unknown> = JSON.parse(row.output)
    const result: Record<string, string> = {}
    for (const { key } of names.value) {
      const value = text[key]
      if (typeof value === 'string') result[key] = value
      else if (Array.isArray(value)) {
        result[key] = value.map((item, index) => {
          if (key === 'instructions') return (index + 1) + '. ' + item
          if (key === 'sections') return [item.heading, ...item.paragraphs].join('\n')
          return [item.key, item.label, item.type, item.required ? '必填' : '选填'].join(' · ')
        }).join('\n') || '无'
      } else return
    }
    return result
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
dd { margin: 0; overflow-wrap: anywhere; white-space: pre-wrap; color: var(--el-text-color-primary); }
.changed { background: var(--el-color-warning-light-9); }
.changed dt { color: var(--el-color-warning-dark-2); }
details { margin: 6px 0; }
summary { cursor: pointer; }
pre { white-space: pre-wrap; overflow-wrap: anywhere; max-height: 300px; overflow: auto; font: inherit; }
</style>
