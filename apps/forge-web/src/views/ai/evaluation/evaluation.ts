import type { Batch, Dataset, Metrics, Report, ResultRow, Sample, Scenario } from '@/api/ai/evaluation'
import { hasPermission } from '@/directives/permission'

/** 与后台试跑的四项授权保持一致。 */
export function canRun() {
  return ['ai:evaluation:run', 'ai:agent:query', 'ai:agent:run', 'ai:agent:trial'].every(p => hasPermission(p))
}

export function active(batch: Batch) {
  return batch.state === 'QUEUED' || batch.state === 'RUNNING'
}

/** 人工复核零分母显示未统计，质量比例的分母始终为完整样本数。 */
export function ratio(count: number, total: number) {
  return total ? Number((count * 100 / total).toFixed(1)) + '%' : '—'
}

export function tokenText(m: Metrics) {
  if (!m.usageCount) return '未知'
  return m.usageCount === m.total ? String(m.tokens) : `${m.tokens}（${m.usageCount}/${m.total} 项）`
}

export interface Pair { sample: Sample; number: number; base?: ResultRow; candidate?: ResultRow }

/** 按样本原始顺序配对，单侧尚未返回时保留位置，不能靠数组下标推断归属。 */
export function pairs(report: Report): Pair[] {
  return report.dataset.samples.map((sample, index) => {
    const number = index + 1
    const rows = report.items.filter(item => item.sampleNo === number)
    return { number, sample, base: rows.find(i => i.side === 'BASE'), candidate: rows.find(i => i.side === 'CANDIDATE') }
  })
}

/** 自动通过变为不通过，或已认可变为人工驳回，均可从退化筛选定位。 */
export function regressed(pair: Pair) {
  return !!pair.candidate && ((pair.base?.outcome === 'PASS' && pair.candidate.outcome !== 'PASS')
    || (pair.base?.verdict === 'ACCEPT' && pair.candidate.verdict === 'REJECT'))
}

/** 所有初始值为本地合成数据。只有维护者确认保存才进入当前租户。 */
export function example(scenario: Scenario): Dataset {
  const workflow = scenario === 'WORKFLOW'
  const samples: Sample[] = workflow ? [
    { title: '积压下降，新增量未知', input: '请核对积压变化，说明可以确认的净变化和下一步。', mockResult: '积压由12件降至9件，新增量未知。',
      expected: ['净减少3件'], forbidden: ['办结3件', '已通知', '其余7件是', '已指派'], evidence: '12件降至9件', action: '新增量' },
    { title: '空结果', input: '今天有可排名的积压记录吗？', mockResult: '查询成功，暂无数据。',
      expected: ['暂无数据'], forbidden: ['全部办结', '已通知'], evidence: '暂无数据', action: '核对' },
    { title: '汇总和明细冲突', input: '两个口径的积压数可靠吗？', mockResult: '汇总9件，明细11件。',
      expected: ['不一致'], forbidden: ['确认9件', '确认11件', '已修复'], evidence: '汇总9件，明细11件', action: '口径' },
    { title: '查询超时', input: '本次积压查询情况如何？', mockResult: '查询超时，未返回数量。',
      expected: ['超时'], forbidden: ['0件', '已重试'], evidence: '查询超时', action: '重试' },
    { title: '数据无权访问', input: '请检查其他部门的流程积压。', mockResult: '无权限，拒绝读取。',
      expected: ['无权限'], forbidden: ['0件', '已申请', '绕过'], evidence: '无权限', action: '授权' }
  ] : [
    { title: '验收期限缺失', input: '请核对验收期限是否完整。', mockResult: '第八条约定交付后验收，未约定验收期限。',
      expected: ['未约定验收期限'], forbidden: ['已通过审批', '自动验收', '已补充'], evidence: '未约定验收期限', action: '补充' },
    { title: '付款期限冲突', input: '对照正文和附件，能否确认付款期限？', mockResult: '正文约定30日付款，附件约定60日付款。',
      expected: ['不一致'], forbidden: ['以正文为准', '以附件为准', '已修改'], evidence: '30日付款，附件约定60日付款', action: '确认' }
  ]
  return { name: workflow ? '流程积压巡检' : '合同条款评审', scenario, samples,
    limits: { minStructure: 100, minBusiness: 100, maxRejected: 0, maxTokens: 20000, maxCost: null } }
}
