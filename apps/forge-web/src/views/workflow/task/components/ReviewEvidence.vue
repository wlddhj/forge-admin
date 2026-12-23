<template>
  <details
    v-for="note in notes" :key="note.slots.join('-') + note.text"
    class="evidence" :class="{ question: ai }"
  >
    <summary>
      <el-icon aria-hidden="true"><MagicStick v-if="ai" /><WarningFilled v-else /></el-icon>
      <span class="content">
        <strong>{{ note.title || note.text }}</strong>
        <!-- 计算全程来自本地规则。引用不足的模型提问不能替换算式或原值。 -->
        <span v-if="note.calculation" class="calculation">
          <span>{{ note.calculation.expression }}</span>
          <span>申报值 {{ note.calculation.declared }}，{{ note.calculation.difference }}</span>
        </span>
        <span class="source">
          {{ ai ? 'AI 追问' : '本地检查' }}
          <template v-if="note.mergedQuestions"> · 已合并 {{ note.mergedQuestions }} 条重复追问</template>
        </span>
      </span>
      <span class="toggle">{{ note.slots.length }} 项依据</span>
    </summary>
    <dl>
      <template v-for="slot in note.slots" :key="slot">
        <dt>{{ sources.get(slot)?.label }}</dt>
        <dd>{{ sources.get(slot)?.value || '未填写' }}</dd>
      </template>
    </dl>
  </details>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { MagicStick, WarningFilled } from '@element-plus/icons-vue'
import type { ReviewField, ReviewFinding, ReviewNote } from '@/api/workflow/form-review'

/** 展示一组本地问题或独立追问。旧服务仅返回 text 和 slots，依据始终从本轮材料中读取。 */
const props = defineProps<{ notes: (ReviewNote & Partial<ReviewFinding>)[]; fields: ReviewField[]; ai?: boolean }>()
const sources = computed(() => new Map(props.fields.map(field => [field.slot, field])))
</script>

<style scoped lang="scss">
.evidence {
  margin-top: 8px;
  border-radius: 6px;
  background: var(--el-fill-color-lighter);
  summary {
    display: flex;
    align-items: flex-start;
    gap: 8px;
    padding: 9px 10px;
    cursor: pointer;
    list-style: none;
    &::-webkit-details-marker { display: none; }
    &:focus-visible { outline: 2px solid var(--el-color-primary); border-radius: inherit; }
    .el-icon { flex-shrink: 0; margin-top: 3px; color: var(--el-color-warning-dark-2); font-size: 15px; }
  }
  &.question .el-icon { color: var(--el-color-primary); }
  .content { min-width: 0; }
  strong { display: block; color: var(--el-text-color-primary); font-weight: 600; }
  .calculation {
    display: flex;
    flex-wrap: wrap;
    gap: 2px 16px;
    font-variant-numeric: tabular-nums;
    span:last-child { color: var(--el-color-warning-dark-2); }
  }
  .source, .toggle { color: var(--el-text-color-secondary); font-size: 12px; }
  .toggle {
    margin-left: auto;
    flex-shrink: 0;
    color: var(--el-color-primary);
    &::after { content: ' ＋'; }
  }
  &[open] .toggle::after { content: ' －'; }
  dl {
    display: grid;
    grid-template-columns: minmax(76px, 26%) minmax(0, 1fr);
    gap: 4px 10px;
    margin: 0 10px;
    border-top: 1px solid var(--el-border-color-lighter);
    padding: 8px 0;
  }
  dt { color: var(--el-text-color-secondary); }
  dd { margin: 0; white-space: pre-wrap; font-variant-numeric: tabular-nums; }
}
</style>
