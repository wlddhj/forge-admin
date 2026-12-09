import { describe, expect, it } from 'vitest'
import { changedText, compareClauses, compareFieldDefs, inspectVariables, parseTemplateContent } from '../../templateReview'
import { inspectSigning } from '../../templateSigning'

describe('合同模板正文对比', () => {
  it('对齐保留的段落，分别返回修改、新增和删除', () => {
    const before = '<h2>交付</h2><p>交货后 5 日内验收。</p><p>包装保持完好。</p><p>附件另行提供。</p><h2>付款</h2><p>款项支付后开票。</p>'
    const after = '<h2>交付</h2><p>交货后 7 日内验收。</p><p>验收结果以书面为准。</p><p><strong>包装保持完好。</strong></p><h2>付款</h2><p>款项支付后开票。</p>'
    expect(compareClauses(before, after)).toEqual([
      { section: '交付', before: '交货后 5 日内验收。', after: '交货后 7 日内验收。' },
      { section: '交付', after: '验收结果以书面为准。' },
      { section: '交付', before: '附件另行提供。' }
    ])
    expect(changedText('交货后 5 日内验收。', '交货后 7 日内验收。')).toEqual({
      prefix: '交货后 ', before: '5', after: '7', suffix: ' 日内验收。'
    })
  })

  it('使用变量标识比较正文，并展示变量定义的选项和必填变化', () => {
    const before = '<table><tr><td>签约方</td><td><p><span data-field="party_a">甲方</span></p></td></tr></table>'
    expect(compareClauses(before, before.replace('甲方', '采购单位'))).toEqual([])
    expect(compareClauses(before, before.replace('party_a', 'party_b'))).toEqual([
      { section: '', before: '签约方 ｜ {{party_a}}', after: '签约方 ｜ {{party_b}}' }
    ])
    const original = { key: 'rate', label: '费率', type: 'select' as const, options: ['1%', '2%'] }
    const target = { ...original, required: true, options: ['2%', '1%'] }
    expect(compareFieldDefs([original], [target])).toEqual([{ key: 'rate', before: original, after: target }])
  })

  it('长稿重复段落仍按出现顺序对齐', () => {
    const same = '<p>保留的条款文字。</p>'.repeat(1050)
    expect(compareClauses(same, '<p>新增条款。</p>' + same)).toEqual([{ section: '', after: '新增条款。' }])
  })
})

describe('合同模板检查', () => {
  it('区分缺失、未使用、重复及尚未转换的变量', () => {
    const content = parseTemplateContent('<p><span data-field="buyer">买方</span><span data-field="choice">选择</span>{{delivery_day}} <span data-field="invalid-key">异常</span></p>')
    const unused = { key: 'other', label: '其他', type: 'text' as const }
    expect(inspectVariables(content, [unused, unused, { key: 'choice', label: '选择', type: 'select' }])).toEqual({
      missing: ['buyer', 'invalid-key'],
      unused: ['other'],
      duplicates: ['other'],
      invalid: ['invalid-key'],
      placeholders: ['delivery_day'],
      incomplete: ['choice']
    })
  })

  it('按签署方识别双列表格及共用日期，能指出某一方缺少盖章', () => {
    const html = `<h2>合同签署</h2><table>
      <tr><th><p>甲方</p></th><th><p>乙方</p></th></tr>
      <tr><td><p>签字：____</p><p>盖章处：</p></td><td><p>签字：____</p></td></tr>
      <tr><td colspan="2"><p>签署日期：____年__月__日</p></td></tr>
      </table>`
    expect(inspectSigning(parseTemplateContent(html))).toEqual({
      found: true,
      parties: [
        { name: '甲方', fields: { signature: true, seal: true, date: true } },
        { name: '乙方', fields: { signature: true, seal: false, date: true } }
      ],
      complete: false
    })
    expect(inspectSigning(parseTemplateContent(html.replace(
      '<td><p>签字：____</p></td>', '<td><p>签字：____</p><p>盖章处：</p></td>'
    ))).complete).toBe(true)
  })

  it('识别常用签章填写栏，跳过正文生效约定与日期表格', () => {
    expect(inspectSigning(parseTemplateContent(
      '<h2>生效条件</h2><p>双方签字盖章后生效。</p><table><tr><td>日期：</td></tr></table>'
    )).found).toBe(false)
    expect(inspectSigning(parseTemplateContent(
      '<p>甲方（签章）：____</p><p>日期：____</p><p>乙方（签章）：____</p><p>日期：____</p>'
    )).complete).toBe(true)
  })
})
