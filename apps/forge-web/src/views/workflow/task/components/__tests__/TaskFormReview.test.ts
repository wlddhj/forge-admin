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
  it('展开只检查本地材料，显式勾选后仅发送字段序号，依据和摘要还原原值', async () => {
    const wrapper = await open()
    expect(api.analyze).not.toHaveBeenCalled()
    expect(wrapper.get('.selection button').attributes('disabled')).toBeDefined()
    expect(wrapper.get('details dd').text()).toBe('未提供')
    const boxes = wrapper.findAll('input[type=checkbox]')
    expect(boxes[2].attributes('disabled')).toBeDefined()
    await boxes[0].setValue(true)
    await wrapper.get('.selection button').trigger('click')
    await flushPromises()
    expect(api.analyze).toHaveBeenCalledWith('19', 'v1', [1], expect.any(AbortSignal))
    expect(wrapper.get('.summary').text()).toContain('办公设备')
    expect(wrapper.get('.analysis details dd').text()).toBe('办公设备')
    expect(wrapper.emitted('update:comment')).toBeUndefined()
    expect(wrapper.find('.field-list').exists()).toBe(false)
    await wrapper.get('.selection button').trigger('click')
    await wrapper.findAll('input[type=checkbox]')[1].setValue(true)
    expect(wrapper.find('.analysis').exists()).toBe(false)
    expect(wrapper.get('.opinion').text()).toBe(local.opinion)
    wrapper.unmount()
  })

  it('先复核，再保留校验期间的编辑并追加意见，不重复已有句子', async () => {
    const wrapper = await open('原意见')
    await wrapper.get('input').setValue(true)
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
    await wrapper.get('input').setValue(true)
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
