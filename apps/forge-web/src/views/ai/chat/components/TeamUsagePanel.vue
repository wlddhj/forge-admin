<template>
  <section class="team-usage" aria-label="团队用量">
    <header>
      <h4><el-icon><DataAnalysis /></el-icon>团队用量</h4>
      <el-button link type="primary" size="small" :icon="Refresh" @click="emit('refresh')">更新账单</el-button>
    </header>
    <p v-if="!bills.length">暂无本轮账单，稍后可更新核对。</p>
    <template v-else>
      <div class="totals">
        <div><small>已发送</small><b>{{ total.actualCalls }} 次</b></div>
        <div><small>已结算</small><b>{{ money(total.spent) }}</b></div>
        <div><small>仍预留</small><b>{{ money(total.held) }}</b></div>
      </div>
      <div v-for="row in bills" :key="row.agentId ?? 'team'" class="member">
        <div>
          <strong>{{ row.agentId == null ? '主管与总结等公共调用' : row.name || '成员 #' + row.agentId }}</strong>
          <small>{{ row.actualCalls }} 次 · <template v-if="Number(row.inputTokens) > 0">输入 {{ row.inputTokens }} / 输出 {{ row.outputTokens }}</template><template v-else>暂无实报用量</template></small>
          <small v-if="warnings(row)" class="attention">{{ warnings(row) }}</small>
        </div>
        <div class="cost">
          <b>{{ Number(row.spent) || !Number(row.pending) ? money(row.spent) : '待核对' }}</b>
          <small v-if="Number(row.held)">预留 {{ money(row.held) }}</small>
        </div>
      </div>
      <p>按本次运行的个人账单汇总，仅统计模型实报的 Token。{{ recovered ? '沿用的交付计入原运行。' : '' }}</p>
      <p v-if="total.pending || total.unpriced" class="attention">待核对或缺少单价的调用尚未计入结算金额。</p>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { DataAnalysis, Refresh } from '@element-plus/icons-vue'
import type { MemberBill } from '@/api/ai/agent'
import { money } from '../../cost/cost'

/** 只展示已获个人账单权限的当次运行。refresh 由父抽屉重新加载授权、证据和用量。 */
const props = defineProps<{ bills: MemberBill[]; recovered: boolean }>()
const emit = defineEmits<{ refresh: [] }>()
// 已结算与未释放预留分列。沿用账单的九位小数显示精度，不按步骤价格反推。
const total = computed(() => props.bills.reduce((sum, row) => ({
  actualCalls: sum.actualCalls + Number(row.actualCalls), spent: sum.spent + Number(row.spent),
  held: sum.held + Number(row.held), pending: sum.pending + Number(row.pending), unpriced: sum.unpriced + Number(row.unpriced)
}), { actualCalls: 0, spent: 0, held: 0, pending: 0, unpriced: 0 }))

function warnings(row: MemberBill) {
  return [['待核对', row.pending], ['缺单价', row.unpriced], ['估算', row.estimated], ['用量缺失', row.missing]]
    .filter(([, count]) => Number(count) > 0).map(([label, count]) => label + ' ' + count + ' 笔').join(' · ')
}
</script>

<style scoped lang="scss">
.team-usage { font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
header, h4, .member { display: flex; gap: 8px; align-items: center; }
header, .member { justify-content: space-between; }
h4 { margin: 0; color: var(--el-text-color-primary); }
.totals { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px;
  border-radius: 8px; background: var(--el-fill-color-light); margin-top: 10px; padding: 10px 12px; }
b { color: var(--el-text-color-primary); font-weight: 600; }
.member { padding: 10px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.member strong { font-weight: 500; }
.cost { text-align: right; flex-shrink: 0; max-width: 42%; }
small, p { display: block; font-size: 12px; color: var(--el-text-color-secondary); }
p { margin: 8px 0 0; }
.attention { color: var(--el-color-warning-dark-2); }
</style>
