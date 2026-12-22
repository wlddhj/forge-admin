import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import ElementPlus, { ElSelect } from 'element-plus'
import type { AgentTeam, TeamTaskRule } from '@/api/ai/agentTeam'
import { alignTaskPlan, checkTaskPlan } from '../../teamTaskPlan'
import TeamForm from '../TeamForm.vue'

const update = vi.hoisted(() => vi.fn())
vi.mock('@/api/ai/agentTeam', () => ({ getTeamTools: async () => [], agentTeamApi: { update } }))
const options = [{ value: 1, label: '统计员' }, { value: 2, label: '分析员' }, { value: 3, label: '复核员' }]
const members = options.map(item => ({ agentId: item.value, memberRole: item.label, toolMode: 'INHERIT' as const }))
const rules: TeamTaskRule[] = [
  { agentId: 1, deliverable: '统计数量', inputAgentIds: [] },
  { agentId: 2, deliverable: '组合分析', inputAgentIds: [1] },
  { agentId: 3, deliverable: '检查结论', inputAgentIds: [1, 2] }
]
const team: AgentTeam = {
  teamCode: 'ops', teamName: '统计', id: 9, members, taskPlan: rules,
  description: '', status: 1, supervisorPrompt: '调度', modelBindings: null, remark: null, createTime: '', maxRounds: 4
}

describe('团队分工与交接', () => {
  it('换序保留授权，替换成员不继承来源，失效引用要求显式修复', () => {
    expect(alignTaskPlan([...members].reverse(), rules)).toEqual([...rules].reverse())
    const after = alignTaskPlan([{ ...members[0], agentId: 4 }, ...members.slice(1)], rules)
    expect(after[0]).toEqual({ agentId: 4, inputAgentIds: [], deliverable: '' })
    expect(checkTaskPlan(after, 5).error).toContain('离队')
  })

  it('同批多级依赖只占一次分派，长链预留总结轮，拒绝循环、自引用和重复来源', () => {
    expect(checkTaskPlan(rules, 2)).toEqual({ minimum: 2 })
    const chain = Array.from({ length: 9 }, (_, i) => ({
      agentId: i + 1, inputAgentIds: i ? [i] : [], deliverable: '统计'
    }))
    expect(checkTaskPlan(chain, 2).error).toContain('3 轮')
    expect(checkTaskPlan([{ ...rules[0], inputAgentIds: [3] }, ...rules.slice(1)], 5).error).toContain('循环')
    for (const inputs of [[1], [2, 2]]) {
      expect(checkTaskPlan([{ ...rules[0], inputAgentIds: inputs }, ...rules.slice(1)], 5).error).toContain('其他成员')
    }
  })

  it('分支汇合按实际必需的成员数估算轮次，共享来源只计一次', () => {
    const inputs = [[], [], [], [], [], [], [1, 2, 3], [4, 5, 6], [7, 8]]
    const plan = inputs.map((inputAgentIds, i) => ({ agentId: i + 1, deliverable: '统计', inputAgentIds }))
    expect(checkTaskPlan(plan, 2).error).toContain('3 轮')
    plan[7].inputAgentIds = [3, 4, 5]
    expect(checkTaskPlan(plan.reverse(), 2)).toEqual({ minimum: 2 })
  })

  it('编辑分工独立于列表快照，保存使用 Agent 编号，关闭后显式清空配置', async () => {
    const wrapper = mount(TeamForm, {
      props: { agentOptions: options },
      global: { plugins: [ElementPlus], stubs: {
        ElDialog: { template: '<div><slot/><slot name="footer"/></div>' },
        VxeTable: true, VxeColumn: true
      } }
    })
    await wrapper.vm.open(team)
    await flushPromises()
    const editor = wrapper.get('.plan-editor')
    expect(editor.get('.rounds').text()).toContain('2 轮')
    await editor.findAll('input.el-input__inner')[1].setValue('复核分布')
    editor.findAllComponents(ElSelect)[2].vm.$emit('update:modelValue', [1])
    await flushPromises()
    expect(editor.get('.rounds').text()).toContain('2 轮')
    const save = wrapper.get('button.el-button--primary:not(.is-plain)')
    await save.trigger('click')
    await flushPromises()
    expect(update).toHaveBeenCalledWith(9, expect.objectContaining({
      taskPlan: [rules[0], { ...rules[1], deliverable: '复核分布' }, { ...rules[2], inputAgentIds: [1] }]
    }))
    expect(team.taskPlan?.[1].deliverable).toBe('组合分析')
    expect(team.taskPlan?.[2].inputAgentIds).toEqual([1, 2])
    await wrapper.vm.open(team)
    await flushPromises()
    await editor.get('.el-switch').trigger('click')
    await save.trigger('click')
    await flushPromises()
    expect(update).toHaveBeenLastCalledWith(9, expect.objectContaining({ taskPlan: [] }))
    await wrapper.vm.open({ ...team, taskPlan: undefined })
    await flushPromises()
    expect(editor.find('.rules').exists()).toBe(false)
    wrapper.unmount()
  })
})
