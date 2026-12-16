import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { SkillDetail, SkillGeneration, SkillTrial, SkillVersion } from '@/api/ai/skill'
import SkillDetailDrawer from '../SkillDetailDrawer.vue'
import SkillFormDialog from '../SkillFormDialog.vue'
import SkillImpactDialog from '../SkillImpactDialog.vue'
import SkillReviewDialog from '../SkillReviewDialog.vue'
import SkillTrialReport from '../SkillTrialReport.vue'
import SkillVersions from '../SkillVersions.vue'
import SkillGrantDialog from '../SkillGrantDialog.vue'
import { tenantCenterKey } from '../../useSkillCenter'

const api = vi.hoisted(() => ({
  create: vi.fn(), generate: vi.fn(),
  detail: vi.fn(), submit: vi.fn(), trial: vi.fn(), edit: vi.fn(), review: vi.fn(), impact: vi.fn(), retire: vi.fn()
}))
const tenantApi = vi.hoisted(() => ({ edit: vi.fn(), generate: vi.fn(), create: vi.fn() }))
const grantApi = vi.hoisted(() => ({ list: vi.fn(), change: vi.fn() }))
vi.mock('@/api/ai/skill', () => ({ skillApi: api, tenantSkillApi: tenantApi, skillGrantApi: grantApi }))
vi.mock('@/api/ai/agent', () => ({ agentApi: {} }))
vi.mock('@/directives/permission', () => ({ hasPermission: () => true }))

const generated: SkillGeneration = {
  runId: '37', status: 'SUCCEEDED',
  value: { code: 'progress-check', name: '进度巡检', description: '周报', instructions: '1. 核对各周待办。\n2. 标记逾期事项。' }
}
const sample = {
  label: '样例', input: '输入', output: '<b>结论</b>', valid: true, inputTokens: 20, outputTokens: 40, durationMs: 100
}
const trial: SkillTrial = {
  fingerprint: 'known', model: '试验模型', baseline: [sample], candidate: [{ ...sample, inputTokens: 28 }], tools: []
}
const version: SkillVersion = {
  ref: 'weekly@1', name: '旧版', description: '场景', instructions: '步骤一', state: 'ACTIVE', fingerprint: 'v1', createTime: 1797380010
}
const detail: SkillDetail = {
  skill: { id: 21, code: 'weekly', name: '新版', description: '场景', state: 'DRAFT', revision: 7, latestVersion: 1, updateTime: 1797380080 },
  authorId: 7, canReview: false, instructions: '步骤二', fingerprint: 'known', trial, history: [], versions: [version]
}
const modal = { props: ['modelValue'], template: '<section v-if="modelValue"><slot /><footer><slot name="footer" /></footer></section>' }
const options = {
  plugins: [ElementPlus],
  directives: { permission: () => {} },
  stubs: { ElDrawer: modal, ElDialog: modal, DictValue: true, AgentSkillDrawer: true }
}

describe('平台技能中心', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.detail.mockResolvedValue(detail)
  })
  afterEach(() => {
    vi.restoreAllMocks()
  })

  it('AI 生成后只预填四个字段，人工修订并确认后才新建草稿', async () => {
    api.generate.mockResolvedValueOnce(generated)
    api.create.mockResolvedValueOnce('53')
    const wrapper = mount(SkillFormDialog, { props: { modelValue: true, ai: true }, global: options })
    await wrapper.get('textarea').setValue('   ')
    expect(wrapper.get('footer button:last-child').attributes('disabled')).toBeDefined()
    await wrapper.get('textarea').setValue(' 汇总每周待办 ')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(api.generate).toHaveBeenCalledWith('汇总每周待办')
    expect(api.create).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('运行 #37')
    expect(wrapper.findAll('textarea')[1].element.value).toBe('1. 核对各周待办。\n2. 标记逾期事项。')
    expect(wrapper.emitted('success')).toBeUndefined()
    await wrapper.findAll('input')[1].setValue('每周巡检')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(api.create).toHaveBeenCalledWith({ ...generated.value, name: '每周巡检', revision: 0 })
    expect(wrapper.emitted('success')).toEqual([['53']])
    wrapper.unmount()
  })

  it('私有技能重新生成失败时保留需求和已编辑的预览，仍可返回保存', async () => {
    tenantApi.generate.mockResolvedValueOnce(generated)
      .mockResolvedValueOnce({ status: 'INVALID_OUTPUT', runId: '38', failureReason: '请调整需求' })
    tenantApi.create.mockResolvedValueOnce('54')
    const wrapper = mount(SkillFormDialog, {
      props: { modelValue: true, ai: true }, global: { ...options, provide: { [tenantCenterKey]: true } }
    })
    await wrapper.get('textarea').setValue('按周对比')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    await wrapper.findAll('textarea')[1].setValue('人工补充')
    await wrapper.get('footer button:nth-child(2)').trigger('click')
    expect(wrapper.get('textarea').element.value).toBe('按周对比')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('请调整需求')
    expect(tenantApi.create).not.toHaveBeenCalled()
    await wrapper.get('footer button:nth-child(2)').trigger('click')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(tenantApi.create).toHaveBeenCalledWith({ ...generated.value, instructions: '人工补充', revision: 0 })
    expect(api.generate).not.toHaveBeenCalled()
    expect(api.create).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('生成时关闭再打开手动新建，旧请求不能覆盖新表单', async () => {
    let finish!: (value: SkillGeneration) => void
    api.generate.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    const wrapper = mount(SkillFormDialog, { props: { modelValue: true, ai: true }, global: options })
    await wrapper.get('textarea').setValue('按周对比')
    await wrapper.get('footer button:last-child').trigger('click')
    await wrapper.setProps({ modelValue: false })
    await wrapper.setProps({ modelValue: true, ai: false })
    await wrapper.get('input').setValue('manual')
    finish(generated)
    await flushPromises()
    expect(wrapper.get('input').element.value).toBe('manual')
    expect(wrapper.text()).not.toContain('调整需求')
    expect(api.create).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('租户页只保存至私有接口，历史版本不提供平台分发操作', async () => {
    const global = { ...options, provide: { [tenantCenterKey]: true } }
    const wrapper = mount(SkillFormDialog, { props: { modelValue: true, detail }, global })
    await flushPromises()
    expect(wrapper.text()).toContain('当前租户')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(tenantApi.edit).toHaveBeenCalledWith(21, expect.objectContaining({ revision: 7 }))
    expect(api.edit).not.toHaveBeenCalled()
    wrapper.unmount()
    const versions = mount(SkillVersions, { props: { detail }, global })
    expect(versions.text()).not.toContain('租户授权')
    versions.unmount()
  })

  it('撤销授权需要二次确认，只处理明确的租户和版本', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm')
      .mockRejectedValueOnce('cancel').mockResolvedValueOnce('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    grantApi.list.mockResolvedValueOnce([{ tenantId: '71', name: '租户一' }]).mockResolvedValueOnce([])
    const wrapper = mount(SkillGrantDialog, { props: { modelValue: true, skillId: 21, version }, global: options })
    await flushPromises()
    await wrapper.get('.grant-list button').trigger('click')
    await flushPromises()
    expect(grantApi.change).not.toHaveBeenCalled()
    await wrapper.get('.grant-list button').trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledTimes(2)
    expect(grantApi.change).toHaveBeenCalledWith(21, 'weekly@1', '71', false)
    expect(wrapper.text()).toContain('尚未授权')
    wrapper.unmount()
  })

  it('保留原工作稿修订号，复制历史版本仅预填表单', async () => {
    const wrapper = mount(SkillFormDialog, {
      props: { modelValue: true, detail, source: version }, global: options
    })
    await flushPromises()
    expect(api.edit).not.toHaveBeenCalled()
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(api.edit).toHaveBeenCalledWith(21, {
      name: '旧版', code: 'weekly', description: '场景', instructions: '步骤一', revision: 7
    })
    expect(wrapper.emitted('success')).toEqual([[21]])
    wrapper.unmount()
  })

  it('审核必须明确携带展示的修订号、指纹和人工结论', async () => {
    const wrapper = mount(SkillReviewDialog, {
      props: { modelValue: true, detail, approve: false }, global: options
    })
    await wrapper.get('textarea').setValue('需要补充依据')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(api.review).toHaveBeenCalledWith(21, {
      revision: 7, fingerprint: 'known', comment: '需要补充依据', approve: false
    })
    wrapper.unmount()
  })

  it('直接展示文本，缺失用量时不计算虚假差额', async () => {
    const wrapper = mount(SkillTrialReport, { props: { trial } })
    expect(wrapper.text()).toContain('60 → 68（+8）')
    expect(wrapper.get('pre').text()).toBe('<b>结论</b>')
    expect(wrapper.find('b').exists()).toBe(false)
    await wrapper.setProps({ trial: { ...trial, baseline: [{ ...sample, inputTokens: null }] } })
    expect(wrapper.text()).toContain('未知 → 68')
    expect(wrapper.text()).not.toContain('（+')
    wrapper.unmount()
  })

  it('展示工作稿与版本的文本差异，历史记录不会原地修改', async () => {
    const wrapper = mount(SkillVersions, { props: { detail }, global: options })
    expect(wrapper.findAll('.comparison .changed').map(node => node.text())).toEqual(['旧版', '步骤一', '新版', '步骤二'])
    await wrapper.get('article button:last-child').trigger('click')
    expect(wrapper.emitted('copy')).toEqual([[version]])
    wrapper.unmount()
  })

  it('影响范围冲突后重新加载，禁止自动重试撤回', async () => {
    const confirm = vi.spyOn(ElMessageBox, 'confirm')
      .mockResolvedValue('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    api.impact.mockResolvedValueOnce({ agents: [], tenantBindingCount: 0, targets: [], runs: [], hash: 'before' })
      .mockResolvedValueOnce({ agents: [], tenantBindingCount: 0, targets: [], runs: [{ runId: 44, status: 'RUNNING' }], hash: 'after' })
    api.retire.mockRejectedValueOnce(new Error('范围变化'))
    const wrapper = mount(SkillImpactDialog, { props: { modelValue: true, skillId: 21, version }, global: options })
    await flushPromises()
    await wrapper.get('textarea').setValue('紧急撤回原因')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(confirm).toHaveBeenCalledOnce()
    expect(api.retire).toHaveBeenCalledWith(21, 'weekly@1', true, '紧急撤回原因', 'before')
    expect(api.retire).toHaveBeenCalledOnce()
    expect(wrapper.emitted('success')).toBeUndefined()
    expect(wrapper.text()).toContain('运行 #44')
    wrapper.unmount()
  })

  it('过期请求和指纹不符的报告都不能开启送审', async () => {
    let finish!: (value: SkillDetail) => void
    api.detail.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
      .mockResolvedValueOnce({ ...detail, fingerprint: 'other' })
    const wrapper = mount(SkillDetailDrawer, {
      props: { modelValue: true, skillId: 5 },
      global: { ...options, stubs: { ...options.stubs, SkillVersions: true, SkillFormDialog: true, SkillReviewDialog: true } }
    })
    await wrapper.setProps({ skillId: 21 })
    await flushPromises()
    finish(detail)
    await flushPromises()
    expect(wrapper.get('footer button:last-child').text()).toBe('送审')
    expect(wrapper.get('footer button:last-child').attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })
})
