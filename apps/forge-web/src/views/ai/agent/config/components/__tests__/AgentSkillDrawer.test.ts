import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { AgentConfig } from '@/api/ai/agent'
import AgentSkillDrawer from '../AgentSkillDrawer.vue'

const { getSkills, updateSkills, getTenantSkills, updateTenantSkills } = vi.hoisted(() => ({
  getSkills: vi.fn(), updateSkills: vi.fn(), getTenantSkills: vi.fn(), updateTenantSkills: vi.fn()
}))
vi.mock('@/api/ai/agent', () => ({ agentApi: { getSkills, updateSkills, getTenantSkills, updateTenantSkills } }))

const row = (id: number) => ({ id, agentName: `助手 ${id}` }) as AgentConfig
const catalog = ['a@1', 'b@2', 'c@1', 'a@2'].map(ref => ({
  ref, name: `方法 ${ref}`, description: '示例', instructions: '<b>纯文本</b>'
}))
const result = (bindings: string[]) => ({ data: { limit: 2, bindings, catalog } })

function openDrawer(teamId?: number, agentId = 1) {
  return mount(AgentSkillDrawer, {
    props: { modelValue: true, teamId, row: row(agentId) },
    global: {
      plugins: [ElementPlus],
      stubs: {
        ElDrawer: { template: '<div><slot /><footer><slot name="footer" /></footer></div>' }
      }
    }
  })
}

/** 绑定顺序影响实际提示，切换行和冲突时都不能误写其他配置。 */
describe('AgentSkillDrawer', () => {
  beforeEach(() => {
    getSkills.mockReset().mockResolvedValue(result(['a@1']))
    updateSkills.mockReset().mockResolvedValue({})
    getTenantSkills.mockReset()
    updateTenantSkills.mockReset().mockResolvedValue({})
  })

  it('独立 Agent 可从继承切到显式空绑定，不改全局配置', async () => {
    getTenantSkills.mockResolvedValue({ data: { ...result([]).data, inherited: true } })
    const wrapper = openDrawer(0)
    await flushPromises()
    expect(getTenantSkills).toHaveBeenCalledWith(0, 1)
    expect(wrapper.text()).toContain('沿用平台默认')
    await wrapper.get('.el-switch').trigger('click')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(updateTenantSkills).toHaveBeenCalledWith(0, 1, {
      expected: [], expectedInherited: true, inherit: false, bindings: []
    })
    expect(updateSkills).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('同名版本区分来源，团队主管独立选择且无继承开关', async () => {
    const options = ['tenant:check@1', 'platform:check@1'].map(ref => ({ ...catalog[0], ref }))
    getTenantSkills.mockResolvedValue({ data: { bindings: [], inherited: false, catalog: options, limit: 3 } })
    const wrapper = openDrawer(9, 0)
    await flushPromises()
    expect(wrapper.find('.el-switch').exists()).toBe(false)
    expect(wrapper.text()).toContain('私有')
    await wrapper.get('article button').trigger('click')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(updateTenantSkills).toHaveBeenCalledWith(9, 0, {
      expected: [], expectedInherited: false, inherit: false, bindings: ['tenant:check@1']
    })
    expect(getSkills).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('只按纯文本预览，达到上限后禁止新增，提交原顺序与新顺序', async () => {
    const wrapper = openDrawer()
    await flushPromises()
    expect(wrapper.get('details p').text()).toBe('<b>纯文本</b>')
    expect(wrapper.get('footer button:last-child').attributes('disabled')).toBeDefined()
    const add = wrapper.findAll('article button')
    expect(add[0].attributes('disabled')).toBeDefined()
    expect(add[3].attributes('disabled')).toBeDefined()
    expect(add[3].text()).toContain('移除已选版本')
    await add[1].trigger('click')
    expect(add[2].attributes('disabled')).toBeDefined()
    await wrapper.findAll('li')[1].get('button').trigger('click')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(updateSkills).toHaveBeenCalledWith(1, ['a@1'], ['b@2', 'a@1'])
    expect(wrapper.emitted('success')).toHaveLength(1)
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
    wrapper.unmount()
  })

  it('允许清空，发生冲突后保留编辑，显式刷新读取他人的绑定', async () => {
    updateSkills.mockRejectedValueOnce(new Error('冲突'))
    const wrapper = openDrawer()
    await flushPromises()
    await wrapper.get('li button:last-child').trigger('click')
    expect(wrapper.findAll('article button')[3].attributes('disabled')).toBeUndefined()
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(updateSkills).toHaveBeenCalledWith(1, ['a@1'], [])
    expect(wrapper.emitted('success')).toBeUndefined()
    expect(wrapper.findAll('li')).toHaveLength(0)
    getSkills.mockResolvedValueOnce(result(['c@1']))
    await wrapper.get('footer button').trigger('click')
    await flushPromises()
    expect(wrapper.get('li').text()).toContain('c@1')
    wrapper.unmount()
  })

  it('快速切换 Agent 时忽略较晚返回的旧请求', async () => {
    let finish!: (value: ReturnType<typeof result>) => void
    getSkills.mockReturnValueOnce(new Promise(resolve => { finish = resolve }))
    const wrapper = openDrawer()
    await wrapper.setProps({ row: row(2) })
    await flushPromises()
    finish(result(['c@1']))
    await flushPromises()
    expect(wrapper.get('li').text()).toContain('a@1')
    await wrapper.get('li button:last-child').trigger('click')
    await wrapper.get('footer button:last-child').trigger('click')
    await flushPromises()
    expect(updateSkills).toHaveBeenCalledWith(2, ['a@1'], [])
    wrapper.unmount()
  })

  it('停用的版本仍可解绑，缺少查询权限时不渲染正文预览', async () => {
    getSkills.mockResolvedValueOnce({ data: {
      bindings: ['retired@1'], limit: 3, catalog: [{ ...catalog[0], instructions: '' }]
    } })
    const wrapper = openDrawer()
    await flushPromises()
    expect(wrapper.get('li').text()).toContain('retired@1')
    expect(wrapper.find('details').exists()).toBe(false)
    await wrapper.get('article button').trigger('click')
    expect(wrapper.get('footer button:last-child').attributes('disabled')).toBeDefined()
    await wrapper.get('li button:last-child').trigger('click')
    await wrapper.get('footer button:last-child').trigger('click')
    expect(updateSkills).toHaveBeenCalledWith(1, ['retired@1'], ['a@1'])
    wrapper.unmount()
  })
})
