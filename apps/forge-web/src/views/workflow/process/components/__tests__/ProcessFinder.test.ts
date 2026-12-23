import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ProcessFinderDialog from '../ProcessFinderDialog.vue'
import ProcessStartDialog from '../ProcessStartDialog.vue'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const finder = vi.hoisted(() => ({ find: vi.fn(), check: vi.fn() }))
const workflow = vi.hoisted(() => ({
  getById: vi.fn(), getUserTaskNodes: vi.fn(), start: vi.fn(), form: vi.fn(), suggest: vi.fn()
}))
vi.mock('@/api/workflow/process-finder', () => ({ processFinderApi: finder }))
vi.mock('@/api/workflow/form-assist', () => ({ formAssistApi: workflow }))
vi.mock('@/api/workflow/process-definition', () => ({ processDefinitionApi: workflow }))
vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: workflow }))
vi.mock('@/api/workflow/form', () => ({ formApi: { getById: workflow.form } }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ userInfo: { nickname: '申请人' } }) }))
vi.mock('@/api/system', () => ({ getUserList: vi.fn(), getDictDataByType: async () => [] }))

const text = '我要给培训领用品'
const first = { id: '1234567890123456789', name: '办公用品领用', key: 'SUPPLY_A', version: 3, description: '总部' }
const second = { ...first, id: '1234567890123456790', key: 'SUPPLY_B', description: '分部' }
const candidates = [first, second]
const dialog = { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
let wrapper: VueWrapper

beforeEach(() => {
  vi.resetAllMocks()
  finder.find.mockResolvedValue({ candidates, runId: '96', message: 'AI 推荐' })
  finder.check.mockImplementation(async (ids: string[]) => candidates.filter(item => ids.includes(item.id)))
  workflow.getById.mockImplementation(async (id: string) => ({
    ...candidates.find(item => item.id === id), processState: 1
  }))
  workflow.getUserTaskNodes.mockResolvedValue([])
  wrapper = mount(ProcessFinderDialog, {
    props: { modelValue: true },
    global: {
      plugins: [ElementPlus],
      stubs: { ElDialog: dialog, FormCreate: { name: 'FormCreate', template: '<div />' } }
    }
  })
})
afterEach(() => {
  wrapper.unmount()
  vi.restoreAllMocks()
})

async function find() {
  await wrapper.get('textarea').setValue(text)
  await wrapper.get('.search-line button').trigger('click')
  await flushPromises()
}

async function choose() {
  await wrapper.get('.choices button').trigger('click')
  await flushPromises()
}

describe('自然语言找流程', () => {
  it('打开和输入不调用模型，按标识区分重名流程，修改原说明后清空旧候选', async () => {
    await wrapper.get('textarea').setValue('描述')
    expect(finder.find).not.toHaveBeenCalled()
    await find()
    expect(finder.find).toHaveBeenCalledWith(text, expect.any(AbortSignal))
    expect(wrapper.text()).toContain('同名流程')
    expect(wrapper.text()).toContain('SUPPLY_A')
    expect(wrapper.text()).toContain('分部')
    expect(wrapper.text()).toContain('运行 #96')
    expect(workflow.getById).not.toHaveBeenCalled()
    await wrapper.get('textarea').setValue('改为出差')
    expect(wrapper.find('.choices').exists()).toBe(false)
    expect(workflow.start).not.toHaveBeenCalled()
  })

  it('即使只有一个匹配仍需明确选择，选中后只预填说明，不自动提取或发起', async () => {
    finder.find.mockResolvedValue({ candidates: [first], message: '按名称匹配' })
    workflow.getById.mockResolvedValue({ ...first, processState: 1, formId: 8, formType: 10, assistFormVersion: 'v1' })
    workflow.form.mockResolvedValue({
      fields: JSON.stringify([{ type: 'input', field: 'reason', title: '用途' }]),
      status: 0, formVersion: 'v1'
    })
    await find()
    expect(finder.check).not.toHaveBeenCalled()
    await choose()
    expect(finder.check).toHaveBeenCalledWith([first.id], expect.any(AbortSignal))
    expect(workflow.getById).toHaveBeenCalledWith(first.id)
    expect(wrapper.get<HTMLTextAreaElement>('.assist-body textarea').element.value).toBe(text)
    expect(wrapper.get<HTMLTextAreaElement>('.el-form textarea').element.value).toBe('')
    expect(workflow.suggest).not.toHaveBeenCalled()
    expect(workflow.start).not.toHaveBeenCalled()
  })

  it('已选流程中途关闭入口，清除建议状态并保留手写备注及提交能力', async () => {
    workflow.getById.mockResolvedValue({ ...first, processState: 1, formId: 8, formType: 10, assistFormVersion: 'v1' })
    workflow.form.mockResolvedValue({
      fields: JSON.stringify([{ type: 'input', field: 'reason', title: '用途' }]),
      status: 0, formVersion: 'v1'
    })
    await find()
    await choose()
    await wrapper.get('.el-form textarea').setValue('保留我的手写备注')
    const panel = wrapper.getComponent({ name: 'FormAssistPanel' })
    panel.vm.$emit('checking', true)
    panel.vm.$emit('pending', 2)
    useBusinessAiStore().enabled = false
    await flushPromises()
    expect(wrapper.find('.assist-panel').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('重选流程')
    expect(wrapper.text()).not.toContain('未应用')
    expect(wrapper.get<HTMLTextAreaElement>('.el-form textarea').element.value).toBe('保留我的手写备注')
    expect(wrapper.get('footer button:last-child').attributes('disabled')).toBeUndefined()
    expect(workflow.suggest).not.toHaveBeenCalled()
  })

  it('未开放填表时仅供参考，正式提交不包含原文', async () => {
    await find()
    await choose()
    expect(wrapper.get('.reference').text()).toContain(text)
    expect(workflow.start).not.toHaveBeenCalled()
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(workflow.start).toHaveBeenCalledTimes(1)
    expect(workflow.start.mock.calls[0][0].processDefinitionId).toBe(first.id)
    expect(JSON.stringify(workflow.start.mock.calls)).not.toContain(text)
    expect(wrapper.emitted('success')).toHaveLength(1)
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
  })

  it('重选时保留原说明，丢弃撤权的流程，无需重问模型', async () => {
    await find()
    await choose()
    finder.check.mockResolvedValueOnce([second])
    await wrapper.get('footer button').trigger('click')
    await flushPromises()
    expect(wrapper.get<HTMLTextAreaElement>('textarea').element.value).toBe(text)
    expect(wrapper.text()).not.toContain(first.key)
    expect(wrapper.text()).toContain(second.key)
    await choose()
    expect(workflow.getById).toHaveBeenLastCalledWith(second.id)
    expect(finder.find).toHaveBeenCalledTimes(1)
    expect(workflow.start).not.toHaveBeenCalled()
  })

  it('重选取消时保留已填内容', async () => {
    await find()
    await choose()
    await wrapper.get('.el-form textarea').setValue('备注')
    const confirm = vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    await wrapper.get('footer button').trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledTimes(1)
    expect(wrapper.get<HTMLTextAreaElement>('.el-form textarea').element.value).toBe('备注')
    expect(finder.check).toHaveBeenCalledTimes(1)
  })

  it('无匹配可返回原列表，失败时保留说明供重试', async () => {
    finder.find.mockRejectedValueOnce(new Error('timeout')).mockResolvedValueOnce({ candidates: [], message: '没有匹配' })
    await find()
    expect(wrapper.get('[role="alert"]').text()).toContain('已保留说明')
    expect(wrapper.get<HTMLTextAreaElement>('textarea').element.value).toBe(text)
    await find()
    expect(wrapper.text()).toContain('没有匹配')
    await wrapper.get('footer button').trigger('click')
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
    expect(finder.check).not.toHaveBeenCalled()
  })

  it('选中时撤权或返回不同版本不再打开详情', async () => {
    for (const changed of [[], [{ ...first, version: 4 }]]) {
      finder.check.mockResolvedValueOnce(changed)
      await find()
      await choose()
      expect(wrapper.get('[role="alert"]').text()).toContain('重新查找')
      expect(wrapper.find('.choices').exists()).toBe(false)
      expect(workflow.getById).not.toHaveBeenCalled()
    }
  })

  it('详情加载时部署已挂起，禁止继续发起', async () => {
    workflow.getById.mockResolvedValueOnce({ ...first, processState: 0 })
    await find()
    await choose()
    expect(wrapper.findComponent(ProcessStartDialog).exists()).toBe(true)
    expect(wrapper.get('footer button:last-child').attributes('disabled')).toBeDefined()
    expect(workflow.start).not.toHaveBeenCalled()
  })

  it('复核后表单被停用，保留重选入口并禁止提交', async () => {
    workflow.getById.mockResolvedValueOnce({ ...first, processState: 1, formType: 10, formId: 8 })
    workflow.form.mockResolvedValueOnce({ status: 1 })
    await find()
    await choose()
    expect(wrapper.get('footer').text()).toContain('重选流程')
    expect(wrapper.get('footer button:last-child').attributes('disabled')).toBeDefined()
    expect(workflow.start).not.toHaveBeenCalled()
  })

  it('触发限流时保留说明并给出可操作的提示', async () => {
    finder.find.mockRejectedValueOnce({ code: 429 })
    await find()
    expect(wrapper.get('[role="alert"]').text()).toContain('查找过于频繁')
    expect(wrapper.get<HTMLTextAreaElement>('textarea').element.value).toBe(text)
  })

  it('重复点击只查找一次，关闭或切换身份后忽略迟到的复核结果', async () => {
    let finish!: (items: typeof candidates) => void
    finder.check.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    await wrapper.get('textarea').setValue(text)
    const button = wrapper.get('.search-line button')
    await Promise.all([button.trigger('click'), button.trigger('click')])
    await flushPromises()
    expect(finder.find).toHaveBeenCalledTimes(1)
    await choose()
    wrapper.unmount()
    expect(finder.check.mock.calls[0][1].aborted).toBe(true)
    finish([first])
    await flushPromises()
    expect(workflow.getById).not.toHaveBeenCalled()
  })
})
