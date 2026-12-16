<template>
  <section class="trial">
    <div class="metrics">
      <strong>{{ trial.model }}</strong>
      <span>结构通过 {{ passed(trial.baseline) }} → {{ passed(trial.candidate) }}</span>
      <span>总 token {{ total(trial.baseline) ?? '未知' }} → {{ total(trial.candidate) ?? '未知' }}{{ delta }}</span>
      <span>工具调用 {{ trial.tools.length }} 次</span>
    </div>
    <p>基准为{{ trial.baselineRef || '无技能对照' }}。结构通过仅说明输出符合约定，仍需人工核对事实与建议。</p>
    <article v-for="(sample, index) in trial.candidate" :key="sample.label">
      <strong>{{ sample.label }}</strong>
      <p>{{ sample.input }}</p>
      <div class="pair">
        <section v-for="(result, side) in [trial.baseline[index], sample]" :key="side">
          <strong>{{ side ? '当前工作稿' : '基准' }}</strong>
          <span>{{ result.valid ? '格式通过' : '格式未通过' }} · {{ result.durationMs }} ms</span>
          <pre>{{ result.output }}</pre>
          <small>输入 {{ result.inputTokens ?? '未知' }} · 输出 {{ result.outputTokens ?? '未知' }} token</small>
        </section>
      </div>
    </article>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { SkillTrial, TrialSample } from '@/api/ai/skill'

/** 样例按固定输入顺序成对比较。模型未返回用量时，不能用零值推算差额。 */
const props = defineProps<{ trial: SkillTrial }>()
const passed = (rows: TrialSample[]) => `${rows.filter(item => item.valid).length}/${rows.length}`
function total(rows: TrialSample[]) {
  let value = 0
  for (const row of rows) {
    if (row.inputTokens == null || row.outputTokens == null) return undefined
    value += row.inputTokens + row.outputTokens
  }
  return value
}
const delta = computed(() => {
  const before = total(props.trial.baseline)
  const after = total(props.trial.candidate)
  if (before == null || after == null) return ''
  return `（${after > before ? '+' : ''}${after - before}）`
})
</script>

<style scoped lang="scss">
.trial {
  font-size: 14px;
  line-height: 1.6;
  .metrics { display: flex; flex-wrap: wrap; gap: 6px 16px; }
  p, small, span { color: var(--el-text-color-regular); }
  article { padding: 16px 0; border-top: 1px solid var(--el-border-color-lighter); }
  .pair { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(260px, 100%), 1fr)); gap: 12px; }
  .pair section { padding: 14px; background: var(--el-fill-color-light); border-radius: 6px; }
  .pair span { display: block; font-size: 12px; }
  pre { white-space: pre-wrap; overflow-wrap: anywhere; font: inherit; }
}
</style>
