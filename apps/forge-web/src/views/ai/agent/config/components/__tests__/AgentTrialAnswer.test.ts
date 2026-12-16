import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it } from 'vitest'
import AgentTrialAnswer from '../AgentTrialAnswer.vue'

const show = (output: string) => mount(AgentTrialAnswer, { props: { output }, global: { plugins: [ElementPlus] } })

describe('只读试跑回答排版', () => {
  it('识别 Markdown 中的 JSON 代码块，保留精度、转义和重复键，支持原文切换', async () => {
    const data = '{"id":9007199254740993,"金额":4.00,"文本":"换行\\n\\"引号\\"","id":null,"空":[{},[]]}'
    const output = ['```json', data, '```'].join('\n')
    const wrapper = show(output)
    const code = wrapper.get('pre code.language-json')
    expect(code.text()).toBe([
      '{', '  "id": 9007199254740993,', '  "金额": 4.00,', '  "文本": "换行\\n\\"引号\\"",',
      '  "id": null,', '  "空": [', '    {},', '    []', '  ]', '}'
    ].join('\n'))
    expect(code.findAll('.key')).toHaveLength(5)
    await wrapper.get('button').trigger('click')
    expect(wrapper.get('.original').element.textContent).toBe(output)
    await wrapper.get('button').trigger('click')
    expect(wrapper.find('.language-json').exists()).toBe(true)
    wrapper.unmount()
  })

  it('直接返回的 JSON 对象和数组也会排版，换回答后恢复格式化模式', async () => {
    const wrapper = show('{"sections":[{"heading":"清单","items":[true,false]}]}')
    expect(wrapper.get('pre code').text()).toContain('\n      "heading": "清单"')
    await wrapper.get('button').trigger('click')
    await wrapper.setProps({ output: '[1,2]' })
    expect(wrapper.get('pre code').text()).toBe('[\n  1,\n  2\n]')
    wrapper.unmount()
  })

  it('混合内容支持标题、列表、表格和 JSON，HTML 和外部资源只作为文本', () => {
    const wrapper = show([
      '## 结论', '', '- **进度**已更新', '', '|项目|数量|', '|---|---|', '|完成|3|',
      '', '~~~JSON', '{"title":"<img src=x>"}', '~~~', '',
      '<b>原文</b> [详情](https://example.com) ![图片](https://example.com/photo)'
    ].join('\n'))
    expect(wrapper.get('h5').text()).toBe('结论')
    expect(wrapper.get('li strong').text()).toBe('进度')
    expect(wrapper.get('td').text()).toBe('完成')
    expect(wrapper.get('pre code').text()).toContain('  "title": "<img src=x>"')
    expect(wrapper.text()).toContain('<b>原文</b>')
    expect(wrapper.find('img, a, b').exists()).toBe(false)
    wrapper.unmount()
  })

  it('被截断的 JSON 不补全、不丢弃内容，普通文本保留换行', async () => {
    const partial = '{"title":"**未完成**","items":['
    const wrapper = show(partial)
    expect(wrapper.get('pre').text()).toBe(partial)
    await wrapper.setProps({ output: '```json\n' + partial })
    expect(wrapper.get('pre code').text()).toBe(partial)
    await wrapper.setProps({ output: '第一行\n第二行' })
    expect(wrapper.get('.original').text()).toBe('第一行\n第二行')
    expect(wrapper.find('button').exists()).toBe(false)
    wrapper.unmount()
  })
})
