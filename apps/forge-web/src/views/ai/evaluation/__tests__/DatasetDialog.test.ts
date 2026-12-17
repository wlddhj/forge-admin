import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ScenarioOption, SetRow } from '@/api/ai/evaluation'
import { example } from '../evaluation'
import DatasetDialog from '../components/DatasetDialog.vue'

const api = vi.hoisted(() => ({ scenarios: vi.fn(), dataset: vi.fn(), save: vi.fn() }))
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
async function open(row?: SetRow) {
  wrapper = mount(DatasetDialog, {
    props: { modelValue: true, row },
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
