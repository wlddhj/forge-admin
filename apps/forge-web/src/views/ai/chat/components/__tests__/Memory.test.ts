import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MemoryDrawer from '../MemoryDrawer.vue'
import MemoryFormDialog from '../MemoryFormDialog.vue'

const api = vi.hoisted(() => ({
  setting: vi.fn(), toggle: vi.fn(), list: vi.fn(), history: vi.fn(), save: vi.fn(), remove: vi.fn()
}))
const store = reactive({ tenantId: 7, userInfo: { userId: 71, permissions: ['ai:memory:use'] } })
vi.mock('@/api/ai/memory', () => ({ memoryApi: api }))
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/directives/permission', () => ({ hasPermission: (key: string) => store.userInfo.permissions.includes(key) }))
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: { value: true }, loadIfNeeded: async () => {} })
}))
vi.mock('@/composables/useDict', () => ({
  useDict: () => ({ getDictLabel: (key: string) => key === 'TENANT' ? '租户事实' : '个人偏好' })
}))

const shell = { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
const global = {
  plugins: [ElementPlus],
  stubs: { ElDrawer: shell, ElDialog: shell, DictValue: true, TablePagination: true }
}
const entry = {
  id: '9007199254740993', scopeType: 'PERSONAL' as const, content: '<b>只给本人看</b>', keyword: '采购',
  expired: true, revision: 7, sourceRunId: '9007199254740994', updateTime: 1789000000, expireTime: 1789100000
}
const button = (form: VueWrapper, label: string) => form.findAll('button').find(b => b.text() === label)!
const open = () => mount(MemoryDrawer, { props: { modelValue: true }, global })
const confirm = (form: VueWrapper) => form.findComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)

describe('长期记忆', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    store.tenantId = 7
    store.userInfo.permissions = ['ai:memory:use']
    api.setting.mockResolvedValue({ enabled: false, revision: 0 })
    api.list.mockResolvedValue({ list: [entry], total: 1 })
  })
  afterEach(() => { vi.restoreAllMocks() })

  it('从运行添加时不复制回答，内容变化后重新确认，原样保留长编号', async () => {
    const form = mount(MemoryFormDialog, { props: { scope: 'PERSONAL', sourceRunId: entry.sourceRunId, modelValue: true }, global })
    const content = form.get('textarea')
    expect((content.element as HTMLTextAreaElement).value).toBe('')
    await content.setValue('先给结论')
    expect(button(form, '确认保存').attributes('disabled')).toBeDefined()
    confirm(form)
    await flushPromises()
    await content.setValue('先给结论，再列依据')
    expect(button(form, '确认保存').attributes('disabled')).toBeDefined()
    confirm(form)
    await flushPromises()
    await button(form, '确认保存').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith('PERSONAL', {
      keyword: '', content: '先给结论，再列依据', revision: 0, confirmed: true, sourceRunId: entry.sourceRunId, validDays: 30
    }, undefined)
    expect(form.emitted('success')).toHaveLength(1)
    form.unmount()
  })

  it('发布事实必须有发布权和触发词，不能复用个人来源', async () => {
    store.userInfo.permissions.push('ai:memory:publish')
    const form = mount(MemoryFormDialog, { props: { scope: 'TENANT', sourceRunId: entry.sourceRunId, modelValue: true }, global })
    await form.get('textarea').setValue('周三开例会')
    confirm(form)
    await flushPromises()
    expect(button(form, '确认发布').attributes('disabled')).toBeDefined()
    await form.get('input.el-input__inner').setValue('青松')
    confirm(form)
    await flushPromises()
    await button(form, '确认发布').trigger('click')
    expect(api.save).toHaveBeenCalledWith('TENANT', expect.objectContaining({ keyword: '青松', sourceRunId: null }), undefined)
    form.unmount()
  })

  it('修正过期条目传原编号与版本，不替换原始来源', async () => {
    const form = mount(MemoryFormDialog, { props: { scope: 'PERSONAL', entry, modelValue: true }, global })
    await form.get('textarea').setValue('新内容')
    confirm(form)
    await flushPromises()
    await button(form, '确认保存').trigger('click')
    expect(api.save).toHaveBeenCalledWith('PERSONAL', expect.objectContaining({ content: '新内容', revision: 7, sourceRunId: null }), entry.id)
    form.unmount()
  })

  it('过期条目可本人管理，纯文本展示，未授权不能修改租户事实', async () => {
    const box = open()
    await flushPromises()
    expect(box.text()).toContain('已过期')
    expect(box.text()).toContain(entry.content)
    expect(box.find('b').exists()).toBe(false)
    expect(box.text()).toContain('修正')
    api.list.mockResolvedValue({ list: [{ ...entry, scopeType: 'TENANT', sourceRunId: null }], total: 1 })
    await box.findAll('input[type=radio]')[1].setValue()
    await flushPromises()
    expect(api.list).toHaveBeenLastCalledWith('TENANT', 1, 20)
    expect(box.text()).not.toContain('发布事实')
    expect(box.text()).not.toContain('删除')
    expect(box.text()).not.toContain('修正')
    box.unmount()
  })

  it('关闭召回带回服务器版本，取消开启不会写入', async () => {
    api.setting.mockResolvedValueOnce({ enabled: true, revision: 5 })
    const box = open()
    await flushPromises()
    const toggle = box.findComponent({ name: 'ElSwitch' })
    toggle.vm.$emit('change', false)
    await flushPromises()
    expect(api.toggle).toHaveBeenCalledWith({ enabled: false, revision: 5 })
    vi.spyOn(ElMessageBox, 'confirm').mockRejectedValue('cancel')
    toggle.vm.$emit('change', true)
    await flushPromises()
    expect(api.toggle).toHaveBeenCalledTimes(1)
    box.unmount()
  })

  it('身份切换后清空列表，丢弃迟到的正文', async () => {
    let finish!: (data: unknown) => void
    api.list.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const box = open()
    await flushPromises()
    store.tenantId = 8
    await flushPromises()
    finish({ list: [entry], total: 1 })
    await flushPromises()
    expect(box.text()).not.toContain(entry.content)
    expect(box.emitted('update:modelValue')).toEqual([[false]])
    box.unmount()
  })

  it('切换到使用记录后不带出原文，撤销权限立即关闭', async () => {
    api.history.mockResolvedValue({ list: [{ id: 1, actionType: 'RECALL', memoryId: entry.id, scopeType: 'PERSONAL',
      revision: 7, runId: 83, replyId: null, createTime: 1789000000 }], total: 1 })
    const box = open()
    await flushPromises()
    await box.findAll('input[type=radio]')[2].setValue()
    await flushPromises()
    expect(box.text()).toContain('运行 #83')
    expect(box.text()).not.toContain(entry.content)
    store.userInfo.permissions = []
    await flushPromises()
    expect(box.text()).not.toContain('运行 #83')
    expect(box.emitted('update:modelValue')).toEqual([[false]])
    box.unmount()
  })
})
