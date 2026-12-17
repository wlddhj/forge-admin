import type { Batch, Dataset, Metrics, Report, ResultRow, Sample, ScenarioOption, Strategy } from '@/api/ai/evaluation'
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

/** 同一输出协议共用填写提示，场景名称与内容始终由后端目录决定。 */
export function rubric(strategy: Strategy = 'FACT') {
  return {
    FACT: { body: '结论', hint: '核对事实、证据原文和下一步建议。' },
    SUMMARY: { body: '摘要', hint: '材料中写入一个阶段码 ACTIVE（运行中）、SUSPENDED（挂起）或 ENDED（结束）。摘要限 100 字。' },
    TITLE: { body: '标题', hint: '检查单行标题中的主题、类型和限定词，标题限 40 字。' },
    TEMPLATE: { body: '条款正文', hint: '检查条款段落和变量定义。用 {{place}} 这样的短语验证指定变量。' },
    SKILL: { body: '技能步骤', hint: '检查技能编码、适用范围和至少两条不同步骤。必含短语只匹配步骤。' }
  }[strategy || 'FACT']
}

/** 提交时按行去掉空白短语，保留编辑中的换行和样本顺序。 */
export function cleanSample(sample: Sample): Sample {
  const clean = (items: string[]) => items.map(v => v.trim()).filter(Boolean)
  return { ...sample, expected: clean(sample.expected), forbidden: clean(sample.forbidden) }
}

/** 对已清理的样本定位第一个问题，隐藏的样本也要逐一检查。最终规则仍由服务端校验。 */
export function sampleProblem(s: Sample, strategy: Strategy = 'FACT'): { field: keyof Sample; message: string } | undefined {
  if (!s.title.trim()) return { field: 'title', message: '给这条样本起个简短的名字' }
  if (!s.input.trim()) return { field: 'input', message: '写下用户会问的问题' }
  if (!s.mockResult.trim()) return { field: 'mockResult', message: '提供回答问题所需的模拟数据或原文' }
  for (const field of ['expected', 'forbidden'] as const) {
    const terms = s[field]
    if (!terms.length) return { field, message: field === 'expected' ? '写下正确结论必须提到的短语' : '写下 AI 不应作出的判断' }
    if (terms.length > 10 || terms.some(v => v.length > 160)) {
      return { field, message: '每行一条，最多 10 条，每条不超过 160 字' }
    }
  }
  if (strategy === 'SUMMARY' && s.mockResult.match(/\b(ACTIVE|SUSPENDED|ENDED)\b/g)?.length !== 1) {
    return { field: 'mockResult', message: '材料中请写一个阶段码 ACTIVE、SUSPENDED 或 ENDED' }
  }
  if ((!strategy || strategy === 'FACT') && (!s.evidence.trim() || !s.mockResult.includes(s.evidence))) {
    return { field: 'evidence', message: '请从材料中原样摘录一段连续文字，保留原有空格和标点' }
  }
  if ((!strategy || strategy === 'FACT') && !s.action.trim()) return { field: 'action', message: '写下建议中应该出现的关键词' }
  // 与 EvaluationRules 的短语匹配口径一致，提前指出会让正确答案也无法通过的冲突。
  const normalize = (v: string) => v.normalize('NFKC').toLowerCase().replace(/\s+/g, '').replace(/办结了/g, '办结').replace(/三件/g, '3件')
  const required = [...s.expected, s.action].map(normalize)
  const conflict = s.forbidden.find(term => required.some(text => text.includes(normalize(term))))
  if (conflict) return { field: 'forbidden', message: `“${conflict}”也出现在必填结论或建议中，请调整短语` }
}

/** 按接口返回的模板建立可编辑副本。空目录保持空白，重新选择时不沿用上次编辑过的短语。 */
export function example(scene?: ScenarioOption): Dataset {
  const samples = scene?.samples.map(s => ({ ...s, expected: [...s.expected], forbidden: [...s.forbidden] })) ?? []
  return { strategy: scene?.strategy, name: scene?.datasetName ?? '', scenario: scene?.code ?? '', samples,
    limits: { minStructure: 100, minBusiness: 100, maxRejected: 0, maxTokens: 20000, maxCost: null } }
}
