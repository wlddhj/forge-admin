import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { expect, it, vi } from 'vitest'
import { getAgentSteps, type AgentRun, type AgentRunStep } from '@/api/ai/agent'
import RunDetailDrawer from '../RunDetailDrawer.vue'

vi.mock('@/api/ai/agent', () => ({ getAgentSteps: vi.fn().mockResolvedValue([]) }))

it('已完成的团队运行只回看总结统计，不使用审计字段或替代本人读取来源', async () => {
  const wrapper = mount(RunDetailDrawer, { global: {
    plugins: [ElementPlus],
    stubs: { ElDrawer: { template: '<section><slot /></section>' }, DictValue: true, ElEmpty: true }
  } })
  vi.mocked(getAgentSteps).mockResolvedValueOnce([{
    id: 21, runId: 28, seq: 36, nodeName: 'summary', status: 'SUCCESS', stepType: 'LLM',
    stepOutput: '{"output":"内部汇报","conflicts":88}', stepInput: null, modelId: 2, toolName: null,
    durationMs: 1000, createTime: '2026-12-22 09:00:00', errorMsg: null, tokensIn: 91, tokensOut: 35,
    teamProgress: { event: 'STEP_END', node: 'summary', name: '', data: {
      runId: '28', seq: 36, status: 'SUCCESS', conclusions: 1, conflicts: 2, omitted: 1, missing: 0
    } }
  }])
  await wrapper.vm.open({ id: 28, teamId: 7, status: 'SUCCEEDED', triggerType: 'SCHEDULED' } as AgentRun)
  expect(wrapper.get('.process-toggle').text()).toContain('1 条结论 · 2 处分歧待核实 · 1 项超出预算')
  expect(wrapper.text()).not.toMatch(/内部汇报|88 处|重新核验/)
  wrapper.unmount()
})

it('团队调度复用已授权步骤，默认只显示协作摘要，切换运行时收起审计正文', async () => {
  const wrapper = mount(RunDetailDrawer, { global: {
    plugins: [ElementPlus],
    stubs: { ElDrawer: { template: '<section><slot /></section>' }, DictValue: true, ElEmpty: true }
  } })
  const show = (id: number, legacy = false) => {
    const row: AgentRunStep = {
      id, runId: id, seq: 1, nodeName: 'supervisor', status: 'SUCCESS', stepOutput: '{"output":"内部指令"}',
      stepType: 'LLM', modelId: null, toolName: null, stepInput: null, errorMsg: null,
      tokensIn: 0, tokensOut: 0, durationMs: 0, createTime: '2026-12-21 09:00:00',
      teamProgress: legacy ? null : { event: 'STEP_END', name: '', node: 'supervisor',
        data: { runId: String(id), seq: 1, status: 'SUCCESS', round: 1, assignment: 1, agentName: '专家' + id } }
    }
    vi.mocked(getAgentSteps).mockResolvedValueOnce([row])
    return wrapper.vm.open({ id, teamId: 7, status: 'RUNNING', triggerType: 'SCHEDULED' } as AgentRun)
  }
  await show(3)
  expect(wrapper.text()).toContain('专家3')
  expect(wrapper.text()).toContain('仅显示已归档步骤')
  expect(wrapper.text()).not.toContain('内部指令')
  await wrapper.get('.audit-toggle').trigger('click')
  expect(wrapper.text()).toContain('内部指令')
  await show(4)
  expect(wrapper.text()).toContain('专家4')
  expect(wrapper.text()).not.toMatch(/内部指令|专家3/)
  await show(5, true)
  expect(wrapper.find('.agent-timeline').exists()).toBe(false)
  expect(wrapper.get('.step-timeline').text()).toContain('内部指令')
  wrapper.unmount()
})

/** 运行详情仅依赖该轮快照，切换不同年代的运行不保留上次的技能或预算。 */
it('按注入顺序显示技能指纹，兼容仅有阶段的业务运行和无快照的旧运行', async () => {
  const wrapper = mount(RunDetailDrawer, {
    global: {
      plugins: [ElementPlus],
      stubs: { ElDrawer: { template: '<section><slot /></section>' }, DictValue: true, ElEmpty: true }
    }
  })
  const show = (executionProfile: string | null) => wrapper.vm.open({ id: 7, executionProfile } as AgentRun)
  const skills = [
    { ref: 'b@1', sha256: '0123456789abcdef' },
    { ref: 'a@2', sha256: '123456789abcdef0' }
  ]
  const phase = { phase: 'review', timeoutSeconds: 20, requiredPromptVersion: 'rule', adminPromptVersion: 'admin' }
  await show(JSON.stringify({ skills }))
  const skillLine = wrapper.get('.run-profile')
  expect(skillLine.text()).toContain('1. b@1 · 0123456789ab')
  expect(skillLine.text()).toContain('2. a@2 · 123456789abc')
  expect(skillLine.get('[title]').attributes('title')).toBe(skills[0].sha256)
  expect(wrapper.text()).not.toContain('时限')
  await show(JSON.stringify({ ...phase, skills }))
  expect(wrapper.findAll('.run-profile')).toHaveLength(2)
  await show(JSON.stringify({ teamSkills: [{ agentId: '0', skills: [] }, { agentId: '21', skills }] }))
  expect(wrapper.get('.run-profile').text()).toContain('团队主管未绑定')
  expect(wrapper.findAll('.run-profile')[1].text()).toContain('专家 #21')
  expect(wrapper.findAll('.run-profile')[1].text()).toContain('1. b@1 · 0123456789ab')
  await show(JSON.stringify(phase))
  expect(wrapper.text()).toContain('阶段 review')
  expect(wrapper.text()).not.toContain('本轮技能')
  for (const legacy of [null, 'bad-json', '{"skills":[null,{}]}']) {
    await show(legacy)
    expect(wrapper.find('.run-profile').exists()).toBe(false)
  }
  wrapper.unmount()
})
