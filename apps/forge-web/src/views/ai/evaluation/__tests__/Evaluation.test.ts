import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import type { Metrics, Report, ResultRow, ScenarioOption } from '@/api/ai/evaluation'
import { taskResultPath } from '@/composables/useTaskResult'
import { canRun, cleanSample, example, pairs, ratio, regressed, sampleProblem, tokenText } from '../evaluation'
import AnswerComparison from '../components/AnswerComparison.vue'

const permissions = new Set<string>()
vi.mock('@/directives/permission', () => ({ hasPermission: (p: string) => permissions.has(p) }))

function result(sampleNo: number, side: ResultRow['side'], outcome: ResultRow['outcome'], text: string): ResultRow {
  return { id: side + sampleNo, sampleNo, side, outcome, reason: '', durationMs: 15,
    output: JSON.stringify({ summary: text, evidence: '积压由12件降至9件', next: '核实新增量' }) }
}

// 使用生产目录之外的场景编码，避免把任何固定场景数量带回前端。
const scene: ScenarioOption = {
  code: 'INVENTORY', name: '库存核对', datasetName: '库存抽查',
  samples: Array.from({ length: 5 }, (_, i) => ({
    title: '模拟盘点 ' + i, input: '目前有多少件？', mockResult: '当前库存 10 件',
    expected: ['10 件'], forbidden: ['已经售罄'], evidence: '库存 10 件', action: '盘点'
  }))
}

describe('AI 评测中心', () => {
  it('场景和示例随接口返回，修改副本不污染重选时的模板', () => {
    const dataset = example(scene)
    expect(dataset.scenario).toBe(scene.code)
    expect(dataset.name).toBe(scene.datasetName)
    dataset.samples[0]!.expected.push('修改')
    dataset.samples[1]!.forbidden.pop()
    dataset.samples.pop()
    expect(example(scene).samples).toEqual(scene.samples)
    expect(scene.samples[0]!.expected).toEqual(['10 件'])
    expect(scene.samples[1]!.forbidden).toEqual(['已经售罄'])
    expect(example().samples).toEqual([])
    expect(example().scenario).toBe('')
  })

  it('预校验指出原文不符、短语数量超限和关键词冲突，保留未提交的编辑内容', () => {
    const s = example(scene).samples[0]!
    s.expected = [' 10 件 ', ' ']
    expect(cleanSample(s).expected).toEqual(['10 件'])
    expect(s.expected).toHaveLength(2)
    expect(sampleProblem(cleanSample(s))).toBeUndefined()
    expect(sampleProblem({ ...s, evidence: '库存10件' })?.field).toBe('evidence')
    expect(sampleProblem({ ...s, forbidden: Array(11).fill('短语') })?.field).toBe('forbidden')
    expect(sampleProblem({ ...s, forbidden: ['１０件'] })?.field).toBe('forbidden')
    expect(sampleProblem({ ...s, forbidden: ['盘点'] })?.message).toContain('盘点')
  })

  it('按输出协议校验材料，生成类可省略证据和建议，报告突出显示标题变化', () => {
    const sample = { ...scene.samples[0]!, action: '', evidence: '' }
    expect(sampleProblem(sample, 'TITLE')).toBeUndefined()
    expect(sampleProblem(sample, 'SUMMARY')?.field).toBe('mockResult')
    expect(sampleProblem({ ...sample, mockResult: 'ACTIVE，等待确认' }, 'SUMMARY')).toBeUndefined()
    expect(sampleProblem({ ...sample, mockResult: 'INACTIVE' }, 'SUMMARY')?.field).toBe('mockResult')
    const answer = { ...result(1, 'CANDIDATE', 'PASS', ''), output: '{"title":"办公桌采购合同"}' }
    const reference = { ...answer, output: '{"title":"采购合同"}' }
    const view = mount(AnswerComparison, { props: { answer, reference, strategy: 'TITLE' } })
    expect(view.get('.changed').text()).toContain('办公桌采购合同')
    view.unmount()
  })

  it('结果乱序和半途失败不会造成两侧错位，人工驳回也能定位退化', () => {
    const base = result(1, 'BASE', 'PASS', '净减少3件')
    const candidate = result(1, 'CANDIDATE', 'FACT', '办结3件')
    const rows = pairs({ dataset: example(scene), items: [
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
