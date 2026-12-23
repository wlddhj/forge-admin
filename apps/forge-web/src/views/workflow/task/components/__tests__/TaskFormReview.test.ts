import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import TaskFormReview from '../TaskFormReview.vue'

const api = vi.hoisted(() => ({ inspect: vi.fn(), analyze: vi.fn(), check: vi.fn() }))
const account = reactive({ tenantId: '1', userInfo: { userId: '2' } })
vi.mock('@/api/workflow/form-review', () => ({ formReviewApi: api }))
vi.mock('@/stores/user', () => ({ useUserStore: () => account }))

const local = {
  version: 'v1',
  fields: [
    { slot: 1, label: '项目名称', value: '办公设备', selectable: true },
    { slot: 2, label: '部门', value: '财务部', selectable: true },
    { slot: 3, label: '发票', value: '未提供', selectable: false }
  ],
  findings: [{ text: '请补充发票。', slots: [3] }],
  summarySlots: [], questions: [], opinion: '请补充发票。'
}
const analyzed = {
  ...local, runId: '42', summarySlots: [1],
  questions: [{ text: '请说明项目名称对应的采购范围？', slots: [1] }],
  opinion: '请补充发票。\n请说明项目名称对应的采购范围？'
}

async function open(comment = '') {
  const wrapper = mount(TaskFormReview, {
    props: { taskId: '19', disabled: false, comment },
    global: { plugins: [ElementPlus] }
  })
  expect(api.inspect).not.toHaveBeenCalled()
  await wrapper.get('.review-heading').trigger('click')
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  vi.resetAllMocks()
  account.tenantId = '1'
  api.inspect.mockResolvedValue(local)
  api.analyze.mockResolvedValue(analyzed)
  api.check.mockResolvedValue(true)
})

describe('本人待办表单智能审核', () => {
  it('展开默认勾选全部可选字段，附件禁选，点击分析才会发送序号', async () => {
    const wrapper = await open()
    expect(api.analyze).not.toHaveBeenCalled()
    expect(wrapper.get('.selection button').attributes('disabled')).toBeUndefined()
    expect(wrapper.get('details dd').text()).toBe('未提供')
    const boxes = wrapper.findAll<HTMLInputElement>('.field-list input')
    expect(boxes.map(box => box.element.checked)).toEqual([true, true, false])
    expect(boxes[2].attributes('disabled')).toBeDefined()
    expect(wrapper.get<HTMLInputElement>('.select-all input').element.checked).toBe(true)
    expect(wrapper.text()).toContain('已选 2 / 2 项')
    await wrapper.get('.selection button').trigger('click')
    await flushPromises()
    expect(api.analyze).toHaveBeenCalledWith('19', 'v1', [1, 2], expect.any(AbortSignal))
    expect(wrapper.get('.summary').text()).toContain('办公设备')
    expect(wrapper.get('.analysis details dd').text()).toBe('办公设备')
    expect(wrapper.emitted('update:comment')).toBeUndefined()
    expect(wrapper.find('.field-list').exists()).toBe(false)
    await wrapper.get('.selection button').trigger('click')
    await wrapper.get('.select-all input').setValue(false)
    expect(wrapper.find('.analysis').exists()).toBe(false)
    expect(wrapper.get('.opinion').text()).toBe(local.opinion)
    wrapper.unmount()
  })

  it('全选、取消全选与逐项勾选联动，部分勾选只分析所选字段', async () => {
    const wrapper = await open()
    const all = wrapper.get<HTMLInputElement>('.select-all input')
    const boxes = wrapper.findAll<HTMLInputElement>('.field-list input')
    await all.setValue(false)
    expect(boxes.every(box => !box.element.checked)).toBe(true)
    expect(wrapper.get('.selection button').attributes('disabled')).toBeDefined()
    await boxes[0].setValue(true)
    expect(wrapper.find('.select-all .is-indeterminate').exists()).toBe(true)
    await all.setValue(true)
    expect(boxes.map(box => box.element.checked)).toEqual([true, true, false])
    expect(wrapper.find('.select-all .is-indeterminate').exists()).toBe(false)
    await boxes[1].setValue(false)
    expect(wrapper.text()).toContain('已选 1 / 2 项')
    expect(api.analyze).not.toHaveBeenCalled()
    await wrapper.get('.selection button').trigger('click')
    await flushPromises()
    expect(api.analyze).toHaveBeenCalledWith('19', 'v1', [1], expect.any(AbortSignal))
    await wrapper.get('.selection button').trigger('click')
    await wrapper.findAll('.field-list input')[1].setValue(true)
    expect(wrapper.find('.analysis').exists()).toBe(false)
    wrapper.unmount()
  })

  it('没有可选材料时禁止全选和分析，刷新后按最新材料重选', async () => {
    api.inspect.mockResolvedValueOnce({ ...local, fields: [local.fields[2]] })
    const wrapper = await open()
    expect(wrapper.get('.select-all input').attributes('disabled')).toBeDefined()
    expect(wrapper.get('.selection button').attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('暂无可选字段')
    await wrapper.get('.review-body > .toolbar button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已选 2 / 2 项')
    expect(api.analyze).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('超过 20 项时默认勾选前 20 项，补满保留手动选择的末项', async () => {
    const fields = Array.from({ length: 22 }, (_, i) => ({ ...local.fields[0], slot: i + 1 }))
    api.inspect.mockResolvedValue({ ...local, fields })
    const wrapper = await open()
    const all = wrapper.get('.select-all input')
    const boxes = wrapper.findAll<HTMLInputElement>('.field-list input')
    expect(boxes.map(box => box.element.checked)).toEqual(fields.map(field => field.slot <= 20))
    expect(wrapper.text()).toContain('已选 20 / 22 项')
    await all.setValue(false)
    await boxes[21].setValue(true)
    await all.setValue(true)
    expect(boxes.filter(box => box.element.checked)).toHaveLength(20)
    expect(boxes[21].element.checked).toBe(true)
    expect(boxes[19].element.checked).toBe(false)
    wrapper.unmount()
  })

  it('默认全选仍遵守 7000 字限制，取消长字段后恢复分析', async () => {
    const fields = Array.from({ length: 14 }, (_, i) => ({ ...local.fields[0], slot: i + 1, value: '字'.repeat(500) }))
    api.inspect.mockResolvedValue({ ...local, fields })
    const wrapper = await open()
    expect(wrapper.text()).toContain('已选内容超过 7000 字')
    expect(wrapper.get('.selection button').attributes('disabled')).toBeDefined()
    await wrapper.get('.field-list input').setValue(false)
    expect(wrapper.get('.selection button').attributes('disabled')).toBeUndefined()
    wrapper.unmount()
  })

  it('先复核，再保留校验期间的编辑并追加意见，不重复已有句子', async () => {
    const wrapper = await open('原意见')
    await wrapper.get('.selection button').trigger('click')
    await flushPromises()
    let finish!: (result: boolean) => void
    api.check.mockReturnValue(new Promise(resolve => { finish = resolve }))
    await wrapper.get('.draft button').trigger('click')
    expect(api.check).toHaveBeenCalledWith('19', 'v1', expect.any(AbortSignal))
    expect(wrapper.emitted('update:comment')).toBeUndefined()
    await wrapper.setProps({ comment: '手写意见\n请补充发票。' })
    finish(true)
    await flushPromises()
    expect(wrapper.emitted('update:comment')).toEqual([['手写意见\n' + analyzed.opinion]])
    await wrapper.setProps({ comment: analyzed.opinion })
    expect(wrapper.get('.draft button').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('校验失败立即清空旧材料，不替换已有意见', async () => {
    const wrapper = await open('已有意见')
    api.check.mockRejectedValue(new Error('任务已转办'))
    await wrapper.get('.draft button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('任务已转办')
    expect(wrapper.text()).not.toContain('办公设备')
    expect(wrapper.emitted('update:comment')).toBeUndefined()
    wrapper.unmount()
  })

  it('模型降级仍可手工审核，意见超长时不截断', async () => {
    const wrapper = await open('文'.repeat(499))
    api.analyze.mockResolvedValue({ ...local, runId: '43', message: '已保留本地检查结果' })
    await wrapper.get('.selection button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('已保留本地检查结果')
    expect(wrapper.text()).toContain('超过 500 字')
    expect(wrapper.get('.draft button').attributes('disabled')).toBeDefined()
    expect(wrapper.emitted('update:comment')).toBeUndefined()
    wrapper.unmount()
  })

  it.each(['任务切换', '租户切换', '收起'])('%s后迟到的采用校验不能写入意见', async change => {
    const wrapper = await open()
    let finish!: (result: boolean) => void
    api.check.mockReturnValue(new Promise(resolve => { finish = resolve }))
    await wrapper.get('.draft button').trigger('click')
    if (change === '任务切换') await wrapper.setProps({ taskId: '20' })
    else if (change === '租户切换') account.tenantId = '9'
    else await wrapper.get('.review-heading').trigger('click')
    finish(true)
    await flushPromises()
    expect(api.check.mock.calls[0][2].aborted).toBe(true)
    expect(wrapper.emitted('update:comment')).toBeUndefined()
    expect(wrapper.find('.review-body').exists()).toBe(false)
    wrapper.unmount()
  })
})
