import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { reactive, ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { Experience, ExperienceStatistics } from '@/api/ai/experience'
import ExperienceAction from '@/views/ai/components/ExperienceAction.vue'
import ExperienceDialog from '@/views/ai/components/ExperienceDialog.vue'
import SkillCenter from '../../index.vue'
import { tenantCenterKey } from '../../useSkillCenter'
import ExperienceDrawer from '../ExperienceDrawer.vue'
import PersonalMethodDrawer from '@/views/ai/chat/components/PersonalMethodDrawer.vue'
import ContributionDrawer from '../ContributionDrawer.vue'
import ContributionReviewDialog from '../ContributionReviewDialog.vue'

const api = vi.hoisted(() => ({
  preview: vi.fn(), submit: vi.fn(), withdraw: vi.fn(), page: vi.fn(), adopt: vi.fn(), reject: vi.fn(), statistics: vi.fn()
}))
const methods = vi.hoisted(() => ({
  assist: vi.fn(), save: vi.fn(), similar: vi.fn(), merge: vi.fn(), page: vi.fn(), get: vi.fn(),
  mine: vi.fn(), remove: vi.fn(), trace: vi.fn()
}))
const contributions = vi.hoisted(() => ({
  queue: vi.fn(), copies: vi.fn(), apply: vi.fn(), withdraw: vi.fn(), decide: vi.fn(), adopt: vi.fn(), reject: vi.fn()
}))
vi.mock('@/api/ai/experiencePlus', () => ({ methodApi: methods, contributionApi: contributions }))
const submit = ['ai:experience:submit', 'ai:agent:query']
const review = ['ai:experience:review', 'ai:tenant-skill:query']
const edit = 'ai:tenant-skill:edit'
const store = reactive({ tenantId: 7, userInfo: { userId: '71', permissions: [...submit] } })
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/directives/permission', () => ({
  hasPermission: (code: string) => store.userInfo.permissions.includes(code)
}))
vi.mock('@/api/ai/experience', () => ({ experienceApi: api }))
vi.mock('@/api/ai/skill', () => {
  const skills = { page: async () => ({ list: [], total: 0 }) }
  return { tenantSkillApi: skills, skillApi: skills }
})
vi.mock('@/composables/useTenantConfig', () => ({
  useTenantConfig: () => ({ enabled: ref(false), loadIfNeeded: async () => {} })
}))
vi.mock('@/composables/useDict', () => ({
  useDict: (type: string) => ({
    dictData: ref(type === 'ai_experience_state' ? [
      { dictLabel: '待审阅', dictValue: 'PENDING' }, { dictLabel: '已采纳', dictValue: 'ADOPTED' },
      { dictLabel: '已驳回', dictValue: 'REJECTED' }, { dictLabel: '已撤回', dictValue: 'WITHDRAWN' }
    ] : [{ dictLabel: '已有同类技能', dictValue: 'DUPLICATE' }]),
    getTagType: () => 'info'
  })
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
const statistics: ExperienceStatistics = {
  total: 28, pending: '5', reviewable: '3', adopted: '20', rejected: '3', withdrawn: '0'
}
const catalog = (tenant = true) => mount(SkillCenter, {
  global: {
    ...global, provide: { [tenantCenterKey]: tenant }, directives: { permission: () => {} },
    stubs: {
      ...global.stubs, SkillFormDialog: true, SkillDetailDrawer: true, VxeColumn: true, VxeButton: true,
      VxeToolbar: { template: '<div><slot name="buttons" /><slot name="tools" /></div>' },
      VxeTable: { template: '<div />', methods: { connect() {}, clearCurrentRow() {} } }
    }
  }
})

describe('经验复用', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    store.tenantId = 7
    store.userInfo.userId = '71'
    store.userInfo.permissions = [...submit, ...review, edit]
    methods.similar.mockResolvedValue([])
    api.preview.mockResolvedValue(preview)
    api.submit.mockResolvedValue({ ...row, mine: true })
    api.page.mockResolvedValue({ list: [row], total: 1 })
    api.statistics.mockResolvedValue(statistics)
  })

  it('入口显示租户总数和待审角标，默认待审，切换筛选不改变全租户统计', async () => {
    const wrapper = catalog()
    await flushPromises()
    const entry = wrapper.get('.experience-entry')
    expect(entry.text()).toContain('共 28 条')
    expect(entry.get('.el-badge__content').text()).toBe('5')
    expect(api.page).not.toHaveBeenCalled()
    await entry.trigger('click')
    await flushPromises()
    expect(api.page).toHaveBeenCalledWith('PENDING', 1, 20)
    expect(wrapper.get('.summary').text()).toContain('你可审阅 3 条')
    const filters = wrapper.findAll('.filters button')
    expect(filters.map(b => b.get('strong').text())).toEqual(['28', '5', '20', '3', '0'])
    expect(filters[1].attributes('aria-pressed')).toBe('true')
    await filters[0].trigger('click')
    expect(api.page).toHaveBeenLastCalledWith(undefined, 1, 20)
    await filters[4].trigger('click')
    expect(api.page).toHaveBeenLastCalledWith('WITHDRAWN', 1, 20)
    expect(filters[4].attributes('aria-pressed')).toBe('true')
    expect(filters[0].get('strong').text()).toBe('28')
    expect(api.statistics).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('驳回最后一条后自动刷新入口与抽屉，字符串零不显示红色角标', async () => {
    api.statistics.mockResolvedValue({ ...statistics, total: 1, pending: '1', reviewable: 1, adopted: 0, rejected: 0 })
    const wrapper = catalog()
    await flushPromises()
    await wrapper.get('.experience-entry').trigger('click')
    await flushPromises()
    await button(wrapper, '审阅方法').trigger('click')
    await button(wrapper, '驳回').trigger('click')
    wrapper.get('.method').getComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'DUPLICATE')
    await flushPromises()
    api.statistics.mockResolvedValue({ ...statistics, total: 1, pending: '0', reviewable: 0, adopted: 0, rejected: 1 })
    api.page.mockResolvedValue({ list: [], total: 0 })
    await button(wrapper, '确认驳回').trigger('click')
    await flushPromises()
    expect(wrapper.find('.experience-entry .el-badge').exists()).toBe(false)
    expect(wrapper.get('.summary').text()).toContain('0 条待审阅')
    expect(wrapper.findAll('.filters strong').map(n => n.text())).toEqual(['1', '0', '0', '1', '0'])
    expect(wrapper.find('article').exists()).toBe(false)
    wrapper.unmount()
  })

  it('统计失败时不误报零条，刷新可恢复，候选列表仍可使用', async () => {
    api.statistics.mockRejectedValue(new Error('网络异常'))
    const wrapper = catalog()
    await flushPromises()
    expect(wrapper.get('.experience-entry').text()).toContain('统计暂不可用')
    await wrapper.get('.experience-entry').trigger('click')
    await flushPromises()
    expect(wrapper.get('.summary').text()).toContain('统计加载失败')
    expect(wrapper.get('article').text()).toContain(row.title)
    api.statistics.mockResolvedValue(statistics)
    await button(wrapper, '刷新').trigger('click')
    await flushPromises()
    expect(wrapper.get('.summary').text()).toContain('你可审阅 3 条')
    wrapper.unmount()
  })

  it('平台和缺少权限时不查统计，身份变更后旧响应不会恢复旧数量', async () => {
    const platform = catalog(false)
    await flushPromises()
    expect(platform.find('.experience-entry').exists()).toBe(false)
    platform.unmount()
    store.userInfo.permissions = [review[0]]
    const wrapper = catalog()
    await flushPromises()
    expect(api.statistics).not.toHaveBeenCalled()
    let finish!: (value: ExperienceStatistics) => void
    api.statistics.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    store.userInfo.permissions = [...review]
    await flushPromises()
    store.tenantId = 8
    await flushPromises()
    finish({ ...statistics, total: 100 })
    await flushPromises()
    expect(wrapper.get('.experience-entry').text()).toContain('共 28 条')
    store.userInfo.permissions = []
    await flushPromises()
    expect(wrapper.find('.experience-entry').exists()).toBe(false)
    wrapper.unmount()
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
    expect(wrapper.emitted('refresh')).toHaveLength(2)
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

  it('个人保存不提交，辅助提炼需另行点击，替换预览后清除之前的分享确认', async () => {
    store.userInfo.permissions = [...submit, 'ai:experience:assist', 'ai:agent:run']
    const wrapper = form()
    await flushPromises()
    expect(wrapper.text()).toContain('调用一次模型会产生用量')
    expect(methods.assist).not.toHaveBeenCalled()
    wrapper.getComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)
    const refreshed = { ...preview, instructions: '检查反例', fingerprint: 'b'.repeat(64) }
    methods.assist.mockResolvedValue(refreshed)
    await button(wrapper, 'AI 辅助提炼').trigger('click')
    await flushPromises()
    expect(methods.assist).toHaveBeenCalledWith(preview.runId)
    expect(wrapper.text()).toContain('检查反例')
    expect(button(wrapper, '验收并提交').attributes('disabled')).toBeDefined()
    const save = button(wrapper, '存到我的方法')
    await Promise.all([save.trigger('click'), save.trigger('click')])
    expect(methods.save).toHaveBeenCalledTimes(1)
    expect(methods.save).toHaveBeenCalledWith(preview.runId, refreshed.fingerprint)
    expect(api.submit).not.toHaveBeenCalled()
  })

  it('仅将收到确认的步骤交给输入框，切换租户时废弃未完成的选用', async () => {
    const personal = { ...preview, id: '9007199254740998' }
    methods.page.mockResolvedValue({ list: [personal], total: 1 })
    methods.get.mockResolvedValue(personal)
    const wrapper = mount(PersonalMethodDrawer, { props: { modelValue: true, busy: false }, global })
    await flushPromises()
    await button(wrapper, '插入输入框').trigger('click')
    await flushPromises()
    expect(wrapper.emitted('use')).toEqual([[personal.instructions]])
    expect(api.submit).not.toHaveBeenCalled()
    const other = mount(PersonalMethodDrawer, { props: { modelValue: true, busy: false }, global })
    await flushPromises()
    let finish!: () => void
    methods.get.mockReturnValueOnce(new Promise(resolve => { finish = () => resolve(personal) }))
    await button(other, '插入输入框').trigger('click')
    store.tenantId = 8
    finish()
    await flushPromises()
    expect(other.emitted('use')).toBeUndefined()
    expect(other.text()).not.toContain(personal.title)
  })

  it('改变共享范围前独立预览确认，租户分享不自动贡献', async () => {
    store.userInfo.permissions = [...submit, 'ai:experience:contribute']
    const adopted = { ...row, mine: true, state: 'ADOPTED', skillCode: 'test' }
    methods.page.mockResolvedValue({ list: [{ ...preview, id: 11 }], total: 1 })
    methods.mine.mockResolvedValue({ list: [{ candidate: adopted, state: null, matchesDraft: true }], total: 1 })
    const wrapper = mount(PersonalMethodDrawer, { props: { modelValue: true, busy: false }, global })
    await flushPromises()
    await button(wrapper, '提交租户候选').trigger('click')
    expect(button(wrapper, '确认提交租户候选').attributes('disabled')).toBeDefined()
    wrapper.getComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)
    await flushPromises()
    await button(wrapper, '确认提交租户候选').trigger('click')
    await flushPromises()
    expect(api.submit).toHaveBeenCalledWith(preview.runId, preview.fingerprint)
    await button(wrapper, '申请贡献给平台').trigger('click')
    expect(button(wrapper, '确认申请贡献给平台').attributes('disabled')).toBeDefined()
    expect(contributions.apply).not.toHaveBeenCalled()
    wrapper.getComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)
    await flushPromises()
    await button(wrapper, '确认申请贡献给平台').trigger('click')
    expect(contributions.apply).toHaveBeenCalledWith(row.id, row.fingerprint)
  })

  it('相似方法只提示，由审阅人选择后提交双方的指纹', async () => {
    const peer = { ...row, id: '22', instructions: row.instructions + '\n复核', fingerprint: 'b'.repeat(64) }
    methods.similar.mockResolvedValue([peer])
    methods.merge.mockResolvedValue(88)
    const wrapper = form(row)
    await flushPromises()
    expect(wrapper.text()).toContain('可合并')
    await button(wrapper, '采纳为草稿').trigger('click')
    expect(methods.merge).not.toHaveBeenCalled()
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', '22')
    await flushPromises()
    expect(wrapper.text()).toContain('复核')
    await button(wrapper, '确认合并采纳').trigger('click')
    expect(methods.merge).toHaveBeenCalledWith(row.id, row.fingerprint, peer, 'practice-' + row.id)
    expect(api.adopt).not.toHaveBeenCalled()
  })

  it('授权时须选中原稿的评测批次并核对，缺价不会显示为免费', async () => {
    const score = { passed: 1, samples: 2, averageMs: 81, cost: null }
    methods.trace.mockResolvedValue({
      code: 'demo', draftHash: 'x', unchanged: true, evaluationVisible: true, costVisible: false,
      versions: [{ ref: 'tenant:demo@1', original: true, state: 'ACTIVE', comparison: {
        batchId: '9007199254740997', baseline: null, base: score, candidate: { ...score, passed: 2 } } }]
    })
    const record = { candidate: row, requestId: '44', matchesDraft: true, state: 'REQUESTED' as const, requestedAt: 1698000000 }
    const wrapper = mount(ContributionReviewDialog, { props: { modelValue: true, record }, global })
    await flushPromises()
    expect(wrapper.text()).toContain('未知')
    expect(button(wrapper, '确认授权').attributes('disabled')).toBeDefined()
    wrapper.getComponent({ name: 'ElRadio' }).vm.$emit('update:modelValue', '9007199254740997')
    await flushPromises()
    expect(button(wrapper, '确认授权').attributes('disabled')).toBeDefined()
    wrapper.getComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)
    await flushPromises()
    await button(wrapper, '确认授权').trigger('click')
    expect(contributions.decide).toHaveBeenCalledWith('44', row.fingerprint, true, '9007199254740997')
  })

  it('平台只请求副本，从独立核对到转工作稿均不访问租户数据', async () => {
    store.userInfo.permissions = ['ai:skill:query', 'ai:skill:edit', 'ai:experience:platform']
    contributions.copies.mockResolvedValue({ list: [{ id: '60', title: '通用复核', instructions: '检查遗漏',
      description: '审核', basePass: 2, candidatePass: 3, samples: 4, fingerprint: 'h', state: 'PENDING',
      reviewable: true, createTime: 1698000000 }], total: 1 })
    contributions.adopt.mockResolvedValue(78)
    const wrapper = mount(ContributionDrawer, { props: { modelValue: true, platform: true }, global })
    await flushPromises()
    await button(wrapper, '审阅副本').trigger('click')
    expect(wrapper.text()).toContain('候选通过 3 个')
    expect(button(wrapper, '转平台工作稿').attributes('disabled')).toBeDefined()
    wrapper.getComponent({ name: 'ElCheckbox' }).vm.$emit('update:modelValue', true)
    await flushPromises()
    await button(wrapper, '转平台工作稿').trigger('click')
    await flushPromises()
    expect(contributions.adopt).toHaveBeenCalledWith('60', 'h', 'shared-60')
    expect(contributions.queue).not.toHaveBeenCalled()
    expect(api.preview).not.toHaveBeenCalled()
    expect(methods.trace).not.toHaveBeenCalled()
    expect(wrapper.emitted('success')).toEqual([[78]])
  })
})
