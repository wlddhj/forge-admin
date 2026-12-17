<template>
  <section class="pilot" aria-label="租户试点效果">
    <div class="heading">
      <strong>{{ live ? '试点效果' : '试点结束时的效果' }} · {{ report.plan.agentName }}</strong>
      <span v-if="stats?.lastStartTime">最近运行 {{ formatDateTime(stats.lastStartTime, true) }}</span>
    </div>
    <template v-if="stats?.total">
      <div class="numbers">
        <div>
          <span>真实运行</span><strong>{{ stats.total }} 次</strong>
          <small>运行中 {{ stats.running }} · 待审批 {{ stats.waiting }}</small>
        </div>
        <div>
          <span>已结束运行成功率</span><strong>{{ ratio(stats.succeeded, ended) }}</strong>
          <small>成功 {{ stats.succeeded }} / 已结束 {{ ended }}</small>
        </div>
        <div>
          <span>模型平均耗时</span><strong>{{ average }}</strong>
          <small>调用 {{ stats.calls }} 次 · 有耗时 {{ stats.timed }} 次</small>
        </div>
        <div>
          <span>估算费用</span><strong>{{ rollout.cost == null ? '未知' : '¥' + rollout.cost }}</strong>
          <small>Token 输入 {{ stats.tokensIn }} · 输出 {{ stats.tokensOut }}</small>
        </div>
      </div>
      <div :class="{ warn: stats.failed || stats.invalid }">
        失败 {{ stats.failed }} · 输出无效 {{ stats.invalid }} · 取消 {{ stats.cancelled }}
        <span v-if="stats.missingUsage"> · 模型用量不完整</span>
      </div>
      <p>只统计本租户使用试点配置的业务运行。成功率按已结束次数计算，含取消。业务质量仍需人工核对。</p>
    </template>
    <p v-else-if="!stats">该历史试点未记录运行统计。</p>
    <p v-else-if="live">还没有记录到试点运行。请从「{{ report.plan.agentName }}」对应的业务入口发起请求，完成后刷新报告。重跑评测不会计入。</p>
    <p v-else>结束试点时没有记录到真实运行。</p>
    <div v-if="live" class="decision" :class="{ warn: rollout.releaseBlockers.length }">
      {{ rollout.releaseBlockers.length ? rollout.releaseBlockers.join('，') : '请核对业务效果和费用，再决定正式发布或回退。' }}
    </div>
    <div class="history">
      <div v-if="report.publishTime">开始试点 · {{ formatDateTime(report.publishTime, true) }} · {{ report.publishNote }}</div>
      <div v-if="rollout.releaseTime">
        正式发布 · {{ formatDateTime(rollout.releaseTime, true) }} · {{ rollout.releaseNote }}
        <span v-if="rollout.previousReleaseId"> · 上一版 #{{ rollout.previousReleaseId }}</span>
      </div>
      <div v-if="report.rollbackTime">
        {{ rollout.releaseTime ? '撤回发布' : '回退试点' }} · {{ formatDateTime(report.rollbackTime, true) }} · {{ report.rollbackNote }}
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { Report, Rollout } from '@/api/ai/evaluation'
import { formatDateTime } from '@/utils/dateFormat'
import { ratio } from '../evaluation'

defineOptions({ name: 'PilotMetrics' })
/** 实时数据和决策留档共用口径，待审批与运行中不参与成功率，耗时只统计有计时的模型步骤。 */
const props = defineProps<{ report: Report; rollout: Rollout }>()
const live = computed(() => props.report.batch.pilotState === 'ACTIVE')
const stats = computed(() => props.rollout.stats)
const ended = computed(() => {
  const m = stats.value
  return m ? m.succeeded + m.failed + m.invalid + m.cancelled : 0
})
const average = computed(() => {
  const m = stats.value
  return m?.timed ? Math.round(Number(m.durationMs) / m.timed) + ' ms' : '—'
})
</script>

<style scoped>
.pilot { padding: 12px 14px; border: 1px solid var(--el-border-color); border-radius: 6px; margin: 12px 0; font-size: 13px; }
.heading { display: flex; align-items: center; flex-wrap: wrap; justify-content: space-between; gap: 4px 12px; }
.heading strong { font-size: 14px; }
.numbers { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(185px, 100%), 1fr)); gap: 8px; margin: 10px 0; }
.numbers > div { border-radius: 5px; padding: 8px 12px; background: var(--el-fill-color-light); }
.numbers strong { display: block; font-size: 19px; font-variant-numeric: tabular-nums; color: var(--el-text-color-primary); }
small, p, .heading span, .history { font-size: 12px; color: var(--el-text-color-secondary); }
p { margin: 5px 0; }
.decision { color: var(--el-color-primary); }
.warn { color: var(--el-color-warning-dark-2); }
.history { border-top: 1px solid var(--el-border-color-lighter); margin-top: 8px; padding-top: 7px; }
@media (max-width: 700px) {
  .pilot { padding: 10px; }
  .numbers { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .numbers > div { padding: 6px 8px; }
}
</style>
