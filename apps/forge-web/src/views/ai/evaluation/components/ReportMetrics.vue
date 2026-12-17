<template>
  <section class="metrics">
    <div class="table-wrap">
      <table aria-label="版本对比">
        <thead>
          <tr>
<th>版本</th><th>总数</th><th>已判定</th><th>待复核</th><th>结构通过</th><th>业务通过</th>
            <th>调用失败</th><th>人工驳回</th><th>P95</th><th>Token</th><th>估算费用</th>
</tr>
        </thead>
        <tbody>
          <tr v-for="{ side, m } in groups" :key="side">
            <th><dict-value :dict-type="DICT_TYPE.AI_EVALUATION_SIDE" :value="side" /></th>
            <td>{{ m.total }}</td><td>{{ m.judged }}</td><td>{{ m.pendingReview }}</td>
            <td>{{ ratio(m.structured, m.total) }}</td><td><strong>{{ ratio(m.passed, m.total) }}</strong></td>
            <td :class="{ bad: m.failed }">{{ m.failed }}</td>
            <td>{{ ratio(m.rejected, m.reviewed) }} <small>({{ m.rejected }}/{{ m.reviewed }})</small></td>
            <td>{{ m.p95Ms == null ? '—' : m.p95Ms + ' ms' }}</td><td>{{ tokenText(m) }}</td>
            <td>{{ m.cost == null ? '未知' : '¥' + m.cost }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <p class="hint">通过率按全部样本计算，含失败和未返回项。人工驳回率只计已复核项。未提供用量或单价时，费用显示未知。</p>
    <details>
      <summary>配置与版本指纹 · {{ report.plan.agentName }}</summary>
      <div class="arms">
        <div v-for="{ side, arm } in groups" :key="side">
          <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_SIDE" :value="side" />
          {{ arm.model.name }} #{{ arm.model.id }} · {{ arm.skills.join('、') || '不绑定技能' }}
          <div v-if="side === 'CANDIDATE' && report.plan.start.choice.factor === 'CONFIG'">附加指导 {{ report.plan.start.choice.guidance }}</div>
          <code>{{ arm.fingerprint }}</code>
        </div>
      </div>
      <div class="hint">样本 {{ report.plan.setHash }}<br>配置 {{ report.plan.revision }}<br>评测 {{ report.plan.fingerprint }}</div>
    </details>
    <details>
      <summary>质量趋势 · 同版本同因素最近 {{ report.trend.length }} 个完整批次</summary>
      <div v-if="report.trend.length" class="table-wrap">
        <table aria-label="历史趋势">
          <thead><tr><th>批次</th><th>版本指纹</th><th>结构通过</th><th>业务通过</th><th>失败</th><th>人工驳回</th><th>P95</th><th>Token</th></tr></thead>
          <tbody v-for="point in report.trend" :key="point.batchId">
            <tr v-for="side in sides" :key="side">
              <td>#{{ point.batchId }} <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_SIDE" :value="side === 'base' ? 'BASE' : 'CANDIDATE'" /></td>
              <td><code :title="point[`${side}Hash`]">{{ point[`${side}Hash`].slice(0, 10) }}</code></td>
              <td>{{ ratio(point[side].structured, point[side].total) }}</td>
              <td>
<span class="bar"><i :class="side" :style="{ width: ratio(point[side].passed, point[side].total) }" /></span>
                {{ ratio(point[side].passed, point[side].total) }}
</td>
              <td>{{ point[side].failed }}</td><td>{{ ratio(point[side].rejected, point[side].reviewed) }}</td>
              <td>{{ point[side].p95Ms }} ms</td><td>{{ tokenText(point[side]) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else>评测完成后可查看趋势。</p>
    </details>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { Report } from '@/api/ai/evaluation'
import { DICT_TYPE } from '@/constants/dict'
import { ratio, tokenText } from '../evaluation'

defineOptions({ name: 'ReportMetrics' })
const props = defineProps<{ report: Report }>()
const sides = ['base', 'candidate'] as const
const groups = computed(() => [
  { side: 'BASE', m: props.report.base, arm: props.report.plan.base },
  { side: 'CANDIDATE', m: props.report.candidate, arm: props.report.plan.candidate }
])
</script>

<style scoped>
.metrics { line-height: 1.6; overflow-wrap: anywhere; }
.table-wrap { overflow: auto; }
table { width: 100%; white-space: nowrap; font-variant-numeric: tabular-nums; border-collapse: collapse; font-size: 13px; }
td, th { text-align: left; padding: 8px; border-bottom: 1px solid var(--el-border-color-lighter); }
thead { background: var(--el-fill-color-light); }
.hint, code, small { color: var(--el-text-color-secondary); font-size: 12px; }
code { display: block; }
details { padding: 7px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
summary { cursor: pointer; font-size: 13px; }
.arms { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(300px, 100%), 1fr)); gap: 14px; margin: 10px 0; }
.bad { color: var(--el-color-danger); }
.bar { display: inline-block; width: 72px; height: 7px; background: var(--el-fill-color); margin-right: 4px; border-radius: 4px; }
.bar i { display: block; height: 100%; background: var(--el-color-info); border-radius: inherit; }
.bar .candidate { background: var(--el-color-primary); }
</style>
