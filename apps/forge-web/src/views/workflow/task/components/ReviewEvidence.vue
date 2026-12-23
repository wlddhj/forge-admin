<template>
  <details v-for="note in notes" :key="note.slots.join('-') + note.text" class="evidence">
    <summary>
      <span>{{ note.text }}</span>
      <span class="toggle">依据 · {{ note.slots.length }}</span>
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
import type { ReviewField, ReviewNote } from '@/api/workflow/form-review'

/** 用当前材料的原值展示提示依据，模型问题一律渲染为纯文本。 */
const props = defineProps<{ notes: ReviewNote[]; fields: ReviewField[] }>()
const sources = computed(() => new Map(props.fields.map(field => [field.slot, field])))
</script>

<style scoped lang="scss">
.evidence {
  margin-top: 6px;
  summary {
    display: flex;
    align-items: baseline;
    gap: 8px;
    cursor: pointer;
    list-style: none;
    &::-webkit-details-marker { display: none; }
  }
  .toggle {
    margin-left: auto;
    flex-shrink: 0;
    font-size: 12px;
    color: var(--el-color-primary);
    &::after { content: ' ＋'; }
  }
  &[open] .toggle::after { content: ' －'; }
  dl {
    display: grid;
    grid-template-columns: minmax(76px, 26%) minmax(0, 1fr);
    gap: 4px 10px;
    margin: 6px 0;
    background: var(--el-fill-color-light);
    border-radius: 4px;
    padding: 8px 10px;
  }
  dt { color: var(--el-text-color-secondary); }
  dd { margin: 0; white-space: pre-wrap; }
}
</style>
