import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MemoryAction from '../MemoryAction.vue'
import MemoryDrawer from '../MemoryDrawer.vue'
import MemoryFormDialog from '../MemoryFormDialog.vue'

const api = vi.hoisted(() => ({
  setting: vi.fn(), toggle: vi.fn(), list: vi.fn(), history: vi.fn(), suggest: vi.fn(), suggestReply: vi.fn(), save: vi.fn(), remove: vi.fn()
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
const reply = {
  id: '9007199254740994', conversationId: 9, role: 'assistant' as const, status: 1, questionLinked: true,
  content: '本轮回答', reasoningContent: '思考内容', createTime: '2026-12-17'
}
const chatPermissions = ['ai:memory:use', 'ai:chat:query', 'ai:chat:create']
const button = (form: VueWrapper, label: string) => form.findAll('button').find(b => b.text() === label)!
const open = () => mount(MemoryDrawer, { props: { modelValue: true }, global })
const fromAnswer = () => mount(MemoryFormDialog, {
  props: { scope: 'PERSONAL', sourceRunId: entry.sourceRunId, modelValue: true }, global
})
const confirm = (form: VueWrapper) => form.findComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)

describe('长期记忆', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    store.tenantId = 7
    store.userInfo.permissions = ['ai:memory:use', 'ai:agent:run']
    api.setting.mockResolvedValue({ enabled: false, revision: 0 })
    api.list.mockResolvedValue({ list: [entry], total: 1 })
  })
  afterEach(() => { vi.restoreAllMocks() })

  it('普通对话使用回复主键提取，无需 Agent 权限，核对后只保存编辑结果', async () => {
    store.userInfo.permissions = chatPermissions
    api.suggestReply.mockResolvedValue({ content: '按表格展示', keyword: '统计' })
    const action = mount(MemoryAction, { props: { reply }, global })
    expect(api.suggestReply).not.toHaveBeenCalled()
    await button(action, '添加个人偏好').trigger('click')
    await flushPromises()
    expect(api.suggestReply).toHaveBeenCalledWith(reply.id)
    expect(api.suggest).not.toHaveBeenCalled()
    expect(action.text()).toContain('来源回复 #' + reply.id)
    expect((action.get('textarea').element as HTMLTextAreaElement).value).toBe('按表格展示')
    expect((action.get('input.el-input__inner').element as HTMLInputElement).value).toBe('统计')
    expect(button(action, '确认保存').attributes('disabled')).toBeDefined()
    expect(api.save).not.toHaveBeenCalled()
    await action.get('textarea').setValue('先列汇总再列明细')
    confirm(action)
    await flushPromises()
    await button(action, '确认保存').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith('PERSONAL', {
      keyword: '统计', content: '先列汇总再列明细', revision: 0, confirmed: true, validDays: 30,
      sourceRunId: null, sourceReplyId: reply.id
    }, undefined)
    expect(action.find('textarea').exists()).toBe(false)
    action.unmount()
  })

  it('普通对话仅本人已获查询与发送权限且回复完成、有正文和父问题时显示入口', async () => {
    const action = mount(MemoryAction, { props: { reply }, global })
    expect(action.find('button').exists()).toBe(false)
    for (const key of chatPermissions) {
      store.userInfo.permissions = chatPermissions.filter(p => p !== key)
      await flushPromises()
      expect(action.find('button').exists()).toBe(false)
    }
    store.userInfo.permissions = chatPermissions
    for (const change of [{ role: 'user' as const }, { status: 0 }, { status: 2 }, { status: undefined },
      { content: '  ' }, { questionLinked: false }]) {
      await action.setProps({ reply: { ...reply, ...change } })
      expect(action.find('button').exists()).toBe(false)
    }
    expect(api.suggestReply).not.toHaveBeenCalled()
    action.unmount()
  })

  it('普通回复切换后销毁旧草稿，取消不保存，编号相同的运行也使用独立提取接口', async () => {
    store.userInfo.permissions = [...chatPermissions, 'ai:agent:run']
    let finish!: (data: unknown) => void
    api.suggestReply.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    api.suggest.mockResolvedValue({ content: '来自运行', keyword: '' })
    const action = mount(MemoryAction, { props: { reply }, global })
    await button(action, '添加个人偏好').trigger('click')
    await action.setProps({ reply: undefined, runId: reply.id })
    expect(action.find('textarea').exists()).toBe(false)
    await button(action, '添加个人偏好').trigger('click')
    finish({ content: '旧回复', keyword: '旧词' })
    await flushPromises()
    expect(api.suggest).toHaveBeenCalledWith(reply.id)
    expect((action.get('textarea').element as HTMLTextAreaElement).value).toBe('来自运行')
    await button(action, '取消').trigger('click')
    expect(api.save).not.toHaveBeenCalled()
    action.unmount()
  })

  it('查看和修正普通回复来源的偏好时保留来源且不重新调用模型', async () => {
    store.userInfo.permissions = ['ai:memory:use']
    api.list.mockResolvedValue({ list: [{ ...entry, sourceRunId: null, sourceReplyId: reply.id }], total: 1 })
    const box = open()
    await flushPromises()
    expect(box.text()).toContain('来源回复 #' + reply.id)
    await button(box, '修正').trigger('click')
    expect(box.getComponent(MemoryFormDialog).text()).toContain('来源回复 #' + reply.id)
    expect(api.suggestReply).not.toHaveBeenCalled()
    expect(api.suggest).not.toHaveBeenCalled()
    box.unmount()
  })

  it('从本轮运行提取两项建议，保留长编号，编辑后重新确认才保存', async () => {
    api.suggest.mockResolvedValue({ content: '先给结论', keyword: '分析' })
    const form = fromAnswer()
    expect(form.text()).toContain('AI 正在')
    expect(api.suggest).toHaveBeenCalledWith(entry.sourceRunId)
    await flushPromises()
    const content = form.get('textarea')
    const keyword = form.get('input.el-input__inner')
    expect((content.element as HTMLTextAreaElement).value).toBe('先给结论')
    expect((keyword.element as HTMLInputElement).value).toBe('分析')
    expect(button(form, '确认保存').attributes('disabled')).toBeDefined()
    expect(api.save).not.toHaveBeenCalled()
    confirm(form)
    await flushPromises()
    await content.setValue('先给结论，再列依据')
    expect(button(form, '确认保存').attributes('disabled')).toBeDefined()
    confirm(form)
    await flushPromises()
    await keyword.setValue('网站')
    expect(button(form, '确认保存').attributes('disabled')).toBeDefined()
    confirm(form)
    await flushPromises()
    await button(form, '确认保存').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith('PERSONAL', {
      keyword: '网站', content: '先给结论，再列依据', revision: 0, confirmed: true, sourceRunId: entry.sourceRunId, sourceReplyId: null, validDays: 30
    }, undefined)
    expect(form.emitted('success')).toHaveLength(1)
    form.unmount()
  })

  it('生成失败允许重试，未发现偏好时可手动填写并确认', async () => {
    api.suggest.mockRejectedValueOnce(new Error('timeout')).mockResolvedValueOnce({ content: '', keyword: '' })
    const form = fromAnswer()
    await flushPromises()
    expect(form.text()).toContain('提取失败')
    await button(form, '重新提取').trigger('click')
    await flushPromises()
    expect(api.suggest).toHaveBeenCalledTimes(2)
    expect(form.text()).toContain('未发现可复用的偏好')
    await form.get('textarea').setValue('用中文回答')
    expect(form.text()).not.toContain('重新提取')
    confirm(form)
    await flushPromises()
    await button(form, '确认保存').trigger('click')
    expect(api.save).toHaveBeenCalledWith('PERSONAL',
      expect.objectContaining({ content: '用中文回答', keyword: '', sourceRunId: entry.sourceRunId }), undefined)
    form.unmount()
  })

  it('提取期间开始手动输入时，迟到的建议不能覆盖任一字段', async () => {
    let finish!: (data: unknown) => void
    api.suggest.mockImplementation(() => new Promise(resolve => { finish = resolve }))
    const form = fromAnswer()
    await form.get('input.el-input__inner').setValue('手动触发词')
    finish({ content: '迟到的偏好', keyword: '迟到的触发词' })
    await flushPromises()
    expect((form.get('textarea').element as HTMLTextAreaElement).value).toBe('')
    expect((form.get('input.el-input__inner').element as HTMLInputElement).value).toBe('手动触发词')
    expect(api.save).not.toHaveBeenCalled()
    form.unmount()
  })

  it('切换来源后只回填新建议，撤销运行权限时关闭并丢弃建议', async () => {
    let finish!: (data: unknown) => void
    api.suggest.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ content: '新建议', keyword: '' })
    const form = fromAnswer()
    await form.setProps({ sourceRunId: '192' })
    await flushPromises()
    finish({ content: '旧建议', keyword: '旧触发词' })
    await flushPromises()
    expect((form.get('textarea').element as HTMLTextAreaElement).value).toBe('新建议')
    store.userInfo.permissions = ['ai:memory:use']
    await flushPromises()
    expect(form.emitted('update:modelValue')).toEqual([[false]])
    expect((form.get('textarea').element as HTMLTextAreaElement).value).toBe('')
    expect(api.save).not.toHaveBeenCalled()
    form.unmount()
  })

  it('从长期记忆面板手动新增无需运行权限且不生成建议', async () => {
    store.userInfo.permissions = ['ai:memory:use']
    const form = mount(MemoryFormDialog, { props: { scope: 'PERSONAL', modelValue: true }, global })
    expect(api.suggest).not.toHaveBeenCalled()
    await form.get('textarea').setValue('回答要简短')
    confirm(form)
    await flushPromises()
    await button(form, '确认保存').trigger('click')
    expect(api.save).toHaveBeenCalledWith('PERSONAL', expect.objectContaining({ sourceRunId: null }), undefined)
    form.unmount()
  })

  it('发布事实必须有发布权和触发词，不能复用个人来源', async () => {
    store.userInfo.permissions.push('ai:memory:publish')
    const form = mount(MemoryFormDialog, { props: { scope: 'TENANT', sourceRunId: entry.sourceRunId, modelValue: true }, global })
    expect(api.suggest).not.toHaveBeenCalled()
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
    expect(api.suggest).not.toHaveBeenCalled()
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
