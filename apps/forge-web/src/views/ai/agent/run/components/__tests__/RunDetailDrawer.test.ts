import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { expect, it, vi } from 'vitest'
import type { AgentRun } from '@/api/ai/agent'
import RunDetailDrawer from '../RunDetailDrawer.vue'

vi.mock('@/api/ai/agent', () => ({ getAgentSteps: vi.fn().mockResolvedValue([]) }))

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
