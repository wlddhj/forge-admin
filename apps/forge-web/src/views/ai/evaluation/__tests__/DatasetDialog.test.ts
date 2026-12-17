import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ScenarioOption, SetRow } from '@/api/ai/evaluation'
import { example } from '../evaluation'
import DatasetDialog from '../components/DatasetDialog.vue'

const api = vi.hoisted(() => ({
  scenarios: vi.fn(), dataset: vi.fn(), save: vi.fn(), options: vi.fn(), generate: vi.fn(), source: vi.fn()
}))
vi.mock('@/directives/permission', () => ({ hasPermission: () => true }))
vi.mock('@/api/ai/evaluation', () => ({ evaluationApi: api }))
vi.mock('@/composables/useResponsive', () => ({ useResponsive: () => ({ isMobile: ref(false) }) }))
const scene: ScenarioOption = {
  code: 'STOCK', name: '库存核查', datasetName: '门店盘点',
  samples: ['甲库', '乙库'].map(title => ({
    title, input: '有多少库存？', mockResult: '库存 20 件', expected: ['20 件'],
    forbidden: ['售罄'], evidence: '20 件', action: '盘点'
  }))
}

let wrapper: VueWrapper
async function open(row?: SetRow, sourceRunId?: string) {
  wrapper = mount(DatasetDialog, {
    props: { modelValue: true, row, sourceRunId },
    global: {
      plugins: [ElementPlus],
      stubs: { ElDialog: { template: '<div><slot /><slot name="footer" /></div>' } }
    }
  })
  await flushPromises()
}
function button(name: string) {
  return wrapper.findAll('button').find(el => el.text() === name)!
}

describe('新建和修订评测集', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.scenarios.mockResolvedValue([scene])
    api.save.mockResolvedValue('8')
  })
  afterEach(() => wrapper.unmount())

  it('首次可直接保存勾选项，改变选择后重新确认', async () => {
    await open()
    expect(wrapper.text()).toContain('库存核查')
    expect(wrapper.find('.sample-editor').exists()).toBe(false)
    const consent = wrapper.get('.footer input[type="checkbox"]')
    await consent.setValue(true)
    await wrapper.get('.examples input[type="checkbox"]').setValue(false)
    expect(button('保存评测集').attributes('disabled')).toBeDefined()
    await consent.setValue(true)
    await button('保存评测集').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith({ ...example(scene), samples: [scene.samples[1]] }, true, undefined)
    expect(wrapper.emitted('success')).toHaveLength(1)
  })

  it('目录为空时不提供默认选项，重试按接口实际返回的场景填充', async () => {
    api.scenarios.mockResolvedValueOnce([])
    await open()
    expect(wrapper.text()).toContain('暂无可用场景')
    expect(button('保存评测集')).toBeUndefined()
    await button('重新加载').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('库存核查')
    await button('自己填写').trigger('click')
    const material = wrapper.findAll('.sample-editor textarea')[1]!
    expect((material.element as HTMLTextAreaElement).value).toBe('')
    expect(material.attributes('placeholder')).toBe('库存 20 件')
    await material.setValue('报表显示库存 20 件')
    const area = material.element as HTMLTextAreaElement
    area.setSelectionRange(4, area.value.length)
    await button('从材料引用').trigger('click')
    const evidence = wrapper.findAll('.sample-editor input')[1]!.element as HTMLInputElement
    expect(evidence.value).toBe('库存 20 件')
  })

  it('生成只提供预览，确认采用后允许编辑，保存前重新核对', async () => {
    const sample = { ...scene.samples[0]!, title: '只用这道题', evidence: '', action: '' }
    api.scenarios.mockResolvedValue([{ ...scene, strategy: 'TITLE', samples: [sample] }])
    api.options.mockResolvedValue({ agents: [{ id: '42', scenario: scene.code, name: '标题建议' }] })
    api.generate.mockResolvedValue(sample)
    await open()
    await button('AI 生成样本').trigger('click')
    await flushPromises()
    const focus = wrapper.get('textarea')
    await focus.setValue('核对批次')
    const confirm = wrapper.getComponent({ name: 'GenerateSampleDialog' }).get('input[type=checkbox]')
    await confirm.setValue(true)
    await button('生成候选').trigger('click')
    await flushPromises()
    expect(api.generate).toHaveBeenCalledWith(expect.objectContaining({ agentId: '42', focus: '核对批次', confirmed: true }), expect.anything())
    expect(api.save).not.toHaveBeenCalled()
    await button('仅用此题').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.sample-editor textarea')).toHaveLength(4)
    expect(wrapper.text()).not.toContain('下一步建议')
    expect(button('保存评测集').attributes('disabled')).toBeDefined()
    await wrapper.get('.sample-editor input').setValue('核对修订后的标题')
    await wrapper.get('.footer input[type=checkbox]').setValue(true)
    await button('保存评测集').trigger('click')
    await flushPromises()
    expect(api.save.mock.calls[0]?.[0].samples).toEqual([{ ...sample, title: '核对修订后的标题' }])
  })

  it('从运行加入时先定位场景，追加保留旧题、门槛和长整型来源', async () => {
    const run = '9007199254740993'
    const previous = example(scene)
    previous.limits.maxTokens = 4321
    api.source.mockResolvedValue({ source: { target: { id: '4', scenario: scene.code }, hint: '核对状态' },
      destinations: [{ id: '7', revision: 3, sampleCount: 2, name: '原版' }] })
    api.dataset.mockResolvedValue(previous)
    await open(undefined, run)
    expect(wrapper.text()).toContain(run)
    expect(wrapper.find('.examples').exists()).toBe(false)
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('change', '7')
    await flushPromises()
    const materials = wrapper.findAll('.sample-editor textarea')
    for (const [i, value] of ['库存多少', '库存7件', '7件', '8件'].entries()) {
      await materials[i]!.setValue(value)
    }
    await button('从材料引用').trigger('click')
    await wrapper.findAll('.sample-editor input')[2]!.setValue('核实')
    await wrapper.get('.footer input[type=checkbox]').setValue(true)
    await button('保存评测集').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith({ ...previous, samples: [...previous.samples,
      expect.objectContaining({ sourceRunId: run, title: '核对状态', evidence: '库存7件' })] }, true, '7')
  })

  it('修订只按原版本读取，停用场景仍能展示名称和原始样本', async () => {
    const original = example(scene)
    original.samples[0]!.title = '业务人员保存的标题'
    api.dataset.mockResolvedValue(original)
    await open({ id: '9', scenario: scene.code, scenarioName: scene.name } as SetRow)
    expect(api.scenarios).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('库存核查')
    expect(wrapper.find('.examples').exists()).toBe(false)
    expect((wrapper.get('.sample-editor input').element as HTMLInputElement).value).toBe('业务人员保存的标题')
    expect(button('重选示例')).toBeUndefined()
  })
})
