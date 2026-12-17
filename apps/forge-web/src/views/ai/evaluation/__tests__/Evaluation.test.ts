import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { Metrics, Report, ResultRow } from '@/api/ai/evaluation'
import { taskResultPath } from '@/composables/useTaskResult'
import { canRun, example, pairs, ratio, regressed, tokenText } from '../evaluation'
import AnswerComparison from '../components/AnswerComparison.vue'

const permissions = new Set<string>()
vi.mock('@/directives/permission', () => ({ hasPermission: (p: string) => permissions.has(p) }))

function result(sampleNo: number, side: ResultRow['side'], outcome: ResultRow['outcome'], text: string): ResultRow {
  return { id: side + sampleNo, sampleNo, side, outcome, reason: '', durationMs: 15,
    output: JSON.stringify({ summary: text, evidence: '积压由12件降至9件', next: '核实新增量' }) }
}

describe('AI 评测中心', () => {
  it('两个场景的示例相互独立，全部证据出自模拟返回', () => {
    const dataset = example('WORKFLOW')
    expect(dataset.samples).toHaveLength(5)
    expect(dataset.samples[0]?.forbidden).toContain('办结3件')
    expect(dataset.samples[0]?.expected).toContain('净减少3件')
    const contract = example('CONTRACT')
    expect(contract.samples).toHaveLength(2)
    for (const sample of [...dataset.samples, ...contract.samples]) expect(sample.mockResult).toContain(sample.evidence)
    dataset.samples.pop()
    expect(example('WORKFLOW').samples).toHaveLength(5)
  })

  it('结果乱序和半途失败不会造成两侧错位，人工驳回也能定位退化', () => {
    const base = result(1, 'BASE', 'PASS', '净减少3件')
    const candidate = result(1, 'CANDIDATE', 'FACT', '办结3件')
    const rows = pairs({ dataset: example('WORKFLOW'), items: [
      result(3, 'BASE', 'FAILED', ''), candidate, base
    ] } as Report)
    expect(rows).toHaveLength(5)
    expect(rows[0]?.candidate).toBe(candidate)
    expect(rows[0]?.base).toBe(base)
    expect(rows.filter(regressed).map(p => p.number)).toEqual([1])
    expect(rows[2]?.candidate).toBeUndefined()
    candidate.outcome = 'PASS'
    expect(regressed(rows[0]!)).toBe(false)
    base.verdict = 'ACCEPT'
    candidate.verdict = 'REJECT'
    expect(regressed(rows[0]!)).toBe(true)
  })

  it('只高亮不同的字段，不执行模型返回的标签，结构错误保留原文', () => {
    const answer = result(1, 'CANDIDATE', 'FACT', '<img src=x>办结3件')
    const reference = result(1, 'BASE', 'PASS', '净减少3件')
    const view = mount(AnswerComparison, { props: { answer, reference } })
    expect(view.findAll('.changed')).toHaveLength(1)
    expect(view.get('.changed').text()).toContain('办结3件')
    expect(view.find('img').exists()).toBe(false)
    const invalid = mount(AnswerComparison, { props: { answer: { ...answer, output: '非 JSON', outcome: 'FORMAT' } } })
    expect(invalid.get('pre').text()).toBe('非 JSON')
  })

  it('明确区分已复核和全部样本，缺失用量不显示为零', () => {
    expect(ratio(0, 0)).toBe('—')
    expect(ratio(1, 3)).toBe('33.3%')
    expect(ratio(0, 5)).toBe('0%')
    expect(tokenText({ usageCount: 0, total: 2, tokens: '0' } as Metrics)).toBe('未知')
    expect(tokenText({ usageCount: 1, total: 2, tokens: '100' } as Metrics)).toContain('1/2')
  })

  it('任务结果仅跳到登记页面，发起评测还需要 Agent 试跑权限', () => {
    expect(taskResultPath('ai-evaluation')).toBe('/ai/evaluation')
    for (const code of ['ai:evaluation:run', 'ai:agent:query', 'ai:agent:run']) permissions.add(code)
    expect(canRun()).toBe(false)
    permissions.add('ai:agent:trial')
    expect(canRun()).toBe(true)
  })
})
