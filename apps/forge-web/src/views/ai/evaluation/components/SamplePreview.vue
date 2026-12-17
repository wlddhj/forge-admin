<template>
  <dl class="preview">
    <dt>用户提问</dt><dd>{{ sample.input }}</dd>
    <dt>给 AI 的材料</dt><dd>{{ sample.mockResult }}</dd>
    <dt>{{ rubric(strategy).body }}必含</dt><dd>{{ sample.expected.join('、') }}</dd>
    <dt>禁止说法</dt><dd>{{ sample.forbidden.join('、') }}</dd>
    <template v-if="!strategy || strategy === 'FACT'">
      <dt>引用证据</dt><dd>{{ sample.evidence }}</dd>
      <dt>建议需提及</dt><dd>{{ sample.action }}</dd>
    </template>
  </dl>
</template>

<script setup lang="ts">
import type { Sample, Strategy } from '@/api/ai/evaluation'
import { rubric } from '../evaluation'

defineOptions({ name: 'SamplePreview' })
/** 内置示例、生成的候选和复核页均按版本对应的协议分开展示材料和判分依据。 */
defineProps<{ sample: Sample; strategy?: Strategy }>()
</script>

<style scoped>
.preview { display: grid; grid-template-columns: 88px minmax(0, 1fr); gap: 4px; padding: 10px 12px; margin: 0 0 6px; font-size: 13px; line-height: 1.6; background: var(--el-fill-color-light); border-radius: 4px; }
dt { color: var(--el-text-color-secondary); }
dd { margin: 0; color: var(--el-text-color-primary); white-space: pre-wrap; overflow-wrap: anywhere; }
@media (max-width: 700px) {
  .preview { grid-template-columns: 78px minmax(0, 1fr); padding: 8px; }
}
</style>
