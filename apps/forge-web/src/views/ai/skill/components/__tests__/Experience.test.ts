import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { reactive, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Experience } from '@/api/ai/experience'
import ExperienceAction from '@/views/ai/components/ExperienceAction.vue'
import ExperienceDialog from '@/views/ai/components/ExperienceDialog.vue'
import ExperienceDrawer from '../ExperienceDrawer.vue'

const api = vi.hoisted(() => ({
  preview: vi.fn(), submit: vi.fn(), withdraw: vi.fn(), page: vi.fn(), adopt: vi.fn(), reject: vi.fn()
}))
const submit = ['ai:experience:submit', 'ai:agent:query']
const review = ['ai:experience:review', 'ai:tenant-skill:query']
const edit = 'ai:tenant-skill:edit'
const store = reactive({ tenantId: 7, userInfo: { userId: '71', permissions: [...submit] } })
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/directives/permission', () => ({
  hasPermission: (code: string) => store.userInfo.permissions.includes(code)
}))
vi.mock('@/api/ai/experience', () => ({ experienceApi: api }))
vi.mock('@/composables/useDict', () => ({
  useDict: () => ({ dictData: ref([{ dictLabel: '已有同类技能', dictValue: 'DUPLICATE' }]) })
}))

const shell = { template: '<section><slot /><footer><slot name="footer" /></footer></section>' }
const global = {
  plugins: [ElementPlus],
  stubs: { ElDrawer: shell, ElDialog: shell, DictValue: true, TablePagination: true }
}
const preview: Experience = {
  id: null, runId: '9007199254740993', title: '流程积压核对', description: '核对时间范围',
  instructions: '<b>先复核证据</b>', fingerprint: 'a'.repeat(64), mine: true, state: null, reason: null,
  skillId: null, skillCode: null, draftHash: null, createTime: null, updateTime: null
}
const row: Experience = { ...preview, id: '9007199254740995', state: 'PENDING', mine: false, createTime: 1797450000 }
const button = (wrapper: VueWrapper, label: string) => wrapper.findAll('button').find(b => b.text() === label)!
const form = (candidate?: Experience) => mount(ExperienceDialog, {
  props: { runId: preview.runId, modelValue: true, candidate }, global
})
const queue = () => mount(ExperienceDrawer, { props: { modelValue: true }, global })

describe('经验复用', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    store.tenantId = 7
    store.userInfo.userId = '71'
    store.userInfo.permissions = [...submit, ...review, edit]
    api.preview.mockResolvedValue(preview)
    api.submit.mockResolvedValue({ ...row, mine: true })
    api.page.mockResolvedValue({ list: [row], total: 1 })
  })

  it('只对本人展示入口，缺少运行查询权时隐藏', async () => {
    const wrapper = mount(ExperienceAction, { props: { runId: preview.runId, ownerId: 72 }, global })
    expect(wrapper.text()).toBe('')
    await wrapper.setProps({ ownerId: 71 })
    expect(wrapper.text()).toContain('提炼经验')
    store.userInfo.permissions = ['ai:experience:submit']
    await flushPromises()
    expect(wrapper.text()).toBe('')
  })

  it('预览按纯文本显示，确认后只提交原始长编号和指纹，重复点击不会重复提交', async () => {
    const wrapper = form()
    await flushPromises()
    expect(api.preview).toHaveBeenCalledWith(preview.runId)
    expect(wrapper.find('b').exists()).toBe(false)
    expect(wrapper.text()).toContain('<b>先复核证据</b>')
    expect(button(wrapper, '验收并提交').attributes('disabled')).toBeDefined()
    wrapper.findComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)
    await flushPromises()
    const submitButton = button(wrapper, '验收并提交')
    await Promise.all([submitButton.trigger('click'), submitButton.trigger('click')])
    await flushPromises()
    expect(api.submit).toHaveBeenCalledTimes(1)
    expect(api.submit).toHaveBeenCalledWith(preview.runId, preview.fingerprint)
    expect(wrapper.text()).toContain('撤回提交')
    expect(wrapper.text()).not.toContain('采纳为草稿')
    await button(wrapper, '撤回提交').trigger('click')
    expect(api.withdraw).not.toHaveBeenCalled()
    await button(wrapper, '确认撤回').trigger('click')
    expect(api.withdraw).toHaveBeenCalledWith(row.id)
  })

  it('驳回后重开运行只显示结果，无法再次提交', async () => {
    api.preview.mockResolvedValue({ ...row, mine: true, state: 'REJECTED', reason: 'DUPLICATE' })
    const wrapper = form()
    await flushPromises()
    expect(wrapper.text()).toContain('驳回原因')
    expect(wrapper.text()).not.toContain('验收并提交')
    expect(wrapper.text()).not.toContain('撤回提交')
  })

  it('审阅只展示冻结内容，无编辑权可选择受控原因驳回', async () => {
    store.userInfo.permissions = [...review]
    const wrapper = form(row)
    expect(api.preview).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('采纳为草稿')
    await button(wrapper, '驳回').trigger('click')
    expect(button(wrapper, '确认驳回').attributes('disabled')).toBeDefined()
    wrapper.findComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'DUPLICATE')
    await flushPromises()
    await button(wrapper, '确认驳回').trigger('click')
    expect(api.reject).toHaveBeenCalledWith(row.id, row.fingerprint, 'DUPLICATE')
    expect(api.adopt).not.toHaveBeenCalled()
  })

  it('本人在队列中也不能审阅自己的提交', async () => {
    const wrapper = form({ ...row, mine: true })
    expect(wrapper.text()).toContain('等待其他成员审阅')
    expect(button(wrapper, '采纳为草稿')).toBeUndefined()
    expect(button(wrapper, '驳回')).toBeUndefined()
  })

  it('采纳校验新编码，冲突保留待审，成功才将技能编号交给目录', async () => {
    api.adopt.mockRejectedValueOnce(new Error('编码占用')).mockResolvedValueOnce('9007199254740999')
    const wrapper = queue()
    await flushPromises()
    expect(api.page).toHaveBeenCalledWith('PENDING', 1, 20)
    await button(wrapper, '审阅方法').trigger('click')
    await button(wrapper, '采纳为草稿').trigger('click')
    const input = wrapper.get('input[aria-label="新技能编码"]')
    await input.setValue('含有中文')
    expect(button(wrapper, '确认创建草稿').attributes('disabled')).toBeDefined()
    await input.setValue('practice-1')
    await button(wrapper, '确认创建草稿').trigger('click')
    await flushPromises()
    expect(wrapper.emitted('success')).toBeUndefined()
    await input.setValue('practice-2')
    await button(wrapper, '确认创建草稿').trigger('click')
    await flushPromises()
    expect(api.adopt).toHaveBeenLastCalledWith(row.id, row.fingerprint, 'practice-2')
    expect(wrapper.emitted('success')).toEqual([['9007199254740999']])
    expect(api.preview).not.toHaveBeenCalled()
  })

  it('撤权或切换租户后关闭，不写回迟到的队列和预览', async () => {
    let finishPage!: (result: { list: Experience[]; total: number }) => void
    let finishPreview!: (result: Experience) => void
    api.page.mockReturnValue(new Promise(resolve => { finishPage = resolve }))
    api.preview.mockReturnValue(new Promise(resolve => { finishPreview = resolve }))
    const queueView = queue()
    const dialog = form()
    store.tenantId = 8
    store.userInfo.permissions = []
    await flushPromises()
    finishPage({ list: [row], total: 1 })
    finishPreview(preview)
    await flushPromises()
    for (const wrapper of [queueView, dialog]) {
      expect(wrapper.emitted('update:modelValue')).toContainEqual([false])
      expect(wrapper.text()).not.toContain(row.title)
    }
  })

  it('切换运行编号重新验收，旧预览无法覆盖新运行', async () => {
    let finish!: (result: Experience) => void
    api.preview.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    const dialog = form()
    await dialog.setProps({ runId: 97 })
    await flushPromises()
    finish({ ...preview, title: '旧运行' })
    await flushPromises()
    expect(dialog.text()).not.toContain('旧运行')
    expect(button(dialog, '验收并提交').attributes('disabled')).toBeDefined()
  })
})
