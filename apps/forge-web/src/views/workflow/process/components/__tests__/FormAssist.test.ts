import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import FormAssistPanel from '../FormAssistPanel.vue'
import FormAssistSettingsDialog from '../FormAssistSettingsDialog.vue'
import ProcessStartDialog from '../ProcessStartDialog.vue'
import type { ProcessDefinition } from '@/types/workflow'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const api = vi.hoisted(() => ({ settings: vi.fn(), configure: vi.fn(), suggest: vi.fn(), check: vi.fn() }))
const workflow = vi.hoisted(() => ({
  getById: vi.fn(), getUserTaskNodes: vi.fn(), start: vi.fn(), form: vi.fn()
}))
vi.mock('@/api/workflow/form-assist', () => ({ formAssistApi: api }))
vi.mock('@/api/workflow/process-definition', () => ({ processDefinitionApi: workflow }))
vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: workflow }))
vi.mock('@/api/workflow/form', () => ({ formApi: { getById: workflow.form } }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ userInfo: { nickname: '申请人' } }) }))
vi.mock('@/api/system', () => ({ getUserList: vi.fn(), getDictDataByType: async () => [] }))

const field = { key: 'qty', label: '数量', type: 'number', options: [], maxLength: 10, required: true }
const preview = {
  runId: '21', version: 'grant1',
  suggestions: [{ field, quote: '12', value: '12' }],
  missing: [{ ...field, key: 'dept', label: '部门' }], skipped: ['附件']
}
const fill = vi.fn(() => true)
const global = { plugins: [ElementPlus] }
const dialog = { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
let wrapper: VueWrapper

// 在真实发起弹窗替换表单渲染器，分别观察控件变更与最终提交的业务参数。
async function startDialog(version = 'v1') {
  workflow.getById.mockResolvedValue({ formId: 10, formType: 10, assistFormVersion: version })
  workflow.getUserTaskNodes.mockResolvedValue([])
  workflow.form.mockResolvedValue({
    fields: JSON.stringify([{ type: 'inputNumber', field: 'qty', title: '数量' }]),
    status: 0, formVersion: 'v1'
  })
  wrapper = mount(ProcessStartDialog, {
    props: { modelValue: true, row: { id: '1', name: '领用' } as ProcessDefinition },
    global: { ...global, stubs: { ElDialog: dialog, FormCreate: { name: 'FormCreate', template: '<div />' } } }
  })
  await flushPromises()
  const form = wrapper.getComponent({ name: 'FormCreate' })
  const validate = vi.fn().mockResolvedValue(true)
  const setValue = vi.fn(patch => form.vm.$emit('update:modelValue', patch))
  form.vm.$emit('update:api', { model: () => ({ qty: {} }), validate, setValue })
  await flushPromises()
  return { validate, setValue, form }
}

async function panel(values: Record<string, unknown> = {}) {
  wrapper = mount(FormAssistPanel, { props: { processId: '1', formVersion: 'v1', values, fill }, global })
  await wrapper.get('.assist-heading').trigger('click')
  await wrapper.get('textarea').setValue('需 12 支')
  await wrapper.get('.extract-line button').trigger('click')
  await flushPromises()
}

beforeEach(() => {
  vi.resetAllMocks()
  fill.mockReturnValue(true)
  api.suggest.mockResolvedValue(preview)
  api.check.mockResolvedValue({ qty: 12 })
})
afterEach(() => wrapper.unmount())

describe('流程智能填表', () => {
  it('打开和应用都不发起，用户确认后仅提交表单变量', async () => {
    const { setValue } = await startDialog()
    expect(api.suggest).not.toHaveBeenCalled()
    await wrapper.get('.assist-heading').trigger('click')
    await wrapper.get('.assist-body textarea').setValue('需 12 支')
    await wrapper.get('.extract-line button').trigger('click')
    await flushPromises()
    expect(wrapper.get('footer').text()).toContain('还有 1 项建议未应用')
    await wrapper.get('.actions button:last-child').trigger('click')
    await flushPromises()
    expect(setValue).toHaveBeenCalledWith({ qty: 12 })
    expect(workflow.start).not.toHaveBeenCalled()
    expect(wrapper.get('footer').text()).not.toContain('未应用')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(workflow.start).toHaveBeenCalledTimes(1)
    expect(workflow.start.mock.calls[0][0].variables).toEqual({ qty: 12 })
    expect(JSON.stringify(workflow.start.mock.calls)).not.toContain('需 12 支')
  })

  it('表单版本过期时只显示手填，原有提交可独立完成', async () => {
    const { form } = await startDialog('old')
    expect(wrapper.find('.assist-panel').exists()).toBe(false)
    form.vm.$emit('update:modelValue', { qty: 4 })
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(workflow.start.mock.calls[0][0].variables).toEqual({ qty: 4 })
    expect(api.suggest).not.toHaveBeenCalled()
  })

  it('预算不足和必填项校验失败后保留说明，切换租户销毁弹窗后停止发起', async () => {
    const { validate } = await startDialog()
    api.suggest.mockRejectedValue(new Error('预算不足'))
    await wrapper.get('.assist-heading').trigger('click')
    await wrapper.get('.assist-body textarea').setValue('需 12 支')
    await wrapper.get('.extract-line button').trigger('click')
    await flushPromises()
    validate.mockResolvedValueOnce(false)
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('预算不足')
    expect(wrapper.get<HTMLTextAreaElement>('.assist-body textarea').element.value).toBe('需 12 支')
    let complete!: (ok: boolean) => void
    validate.mockReturnValueOnce(new Promise(resolve => { complete = resolve }))
    await wrapper.get('footer button:last-child').trigger('click')
    wrapper.unmount()
    complete(true)
    await flushPromises()
    expect(workflow.start).not.toHaveBeenCalled()
  })

  it('预览只发送说明。原值为零仍需明确勾选，应用时仅校验本人编辑后的值', async () => {
    await panel({ qty: 0, dept: '行政部', secret: '未授权' })
    expect(api.suggest).toHaveBeenCalledWith('1', 'v1', '需 12 支', expect.any(AbortSignal))
    expect(wrapper.text()).toContain('当前为「0」')
    expect(wrapper.text()).not.toContain('部门（必填）')
    expect(wrapper.text()).toContain('附件')
    expect(wrapper.get('.actions button:last-child').attributes('disabled')).toBeDefined()
    expect(fill).not.toHaveBeenCalled()
    await wrapper.get('input[type=checkbox]').setValue(true)
    await wrapper.get('.field-content input').setValue('15')
    api.check.mockResolvedValue({ qty: 15 })
    await wrapper.get('.actions button:last-child').trigger('click')
    await flushPromises()
    expect(api.check).toHaveBeenCalledWith('1', 'grant1', { qty: '15' }, expect.any(AbortSignal))
    expect(fill).toHaveBeenCalledWith({ qty: 15 })
    expect(wrapper.text()).toContain('已填入 1 项')
  })

  it('提取中手填的值不自动选中，修改说明后废弃预览', async () => {
    let respond!: (data: typeof preview) => void
    api.suggest.mockReturnValue(new Promise(resolve => { respond = resolve }))
    await panel()
    await wrapper.setProps({ values: { qty: 9 } })
    respond(preview)
    await flushPromises()
    expect(wrapper.text()).toContain('已选 0 / 1')
    expect(wrapper.text()).toContain('部门（必填）')
    await wrapper.get('textarea').setValue('改为 13 支')
    expect(wrapper.find('.suggestion').exists()).toBe(false)
    expect(api.check).not.toHaveBeenCalled()
  })

  it('核验期间再次手填时保留最新值，双击应用仅发送一次', async () => {
    let respond!: (data: { qty: number }) => void
    api.check.mockReturnValue(new Promise(resolve => { respond = resolve }))
    await panel()
    const button = wrapper.get('.actions button:last-child')
    await Promise.all([button.trigger('click'), button.trigger('click')])
    await wrapper.setProps({ values: { qty: 3 } })
    respond({ qty: 12 })
    await flushPromises()
    expect(api.check).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('表单已修改')
    expect(fill).not.toHaveBeenCalled()
  })

  it('撤权或表单变更时不接受旧响应，放弃后不提交', async () => {
    api.check.mockRejectedValue(new Error('表单或授权已变化'))
    await panel()
    await wrapper.get('.actions button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('表单或授权已变化')
    await wrapper.get('.actions button').trigger('click')
    expect(wrapper.find('.suggestion').exists()).toBe(false)
    expect(fill).not.toHaveBeenCalled()
  })

  it('提取超时提示可手填，无响应不能应用', async () => {
    api.suggest.mockResolvedValue({ ...preview, suggestions: [], message: 'Agent 运行超时' })
    await panel()
    expect(wrapper.text()).toContain('运行超时')
    expect(wrapper.text()).not.toContain('应用所选')
    expect(fill).not.toHaveBeenCalled()
  })

  it('弹窗卸载后拒绝迟到的回填结果', async () => {
    let respond!: (data: { qty: number }) => void
    api.check.mockReturnValue(new Promise(resolve => { respond = resolve }))
    await panel()
    await wrapper.get('.actions button:last-child').trigger('click')
    wrapper.unmount()
    expect(api.check.mock.calls[0][3].aborted).toBe(true)
    respond({ qty: 12 })
    await flushPromises()
    expect(fill).not.toHaveBeenCalled()
  })

  it('管理端清空字段要显式保存，使用原授权版本并通知父页刷新', async () => {
    api.settings.mockResolvedValue({ version: 'scope', selected: ['qty'], schema: { fields: [field], skipped: [] } })
    wrapper = mount(FormAssistSettingsDialog, {
      props: { modelValue: true, row: { id: '1', name: '领用' } as ProcessDefinition },
      global: { ...global, stubs: { ElDialog: dialog } }
    })
    await flushPromises()
    await wrapper.get('.selection button').trigger('click')
    expect(api.configure).not.toHaveBeenCalled()
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(api.configure).toHaveBeenCalledWith('1', 'scope', [])
    expect(wrapper.emitted('success')).toHaveLength(1)
  })
})
