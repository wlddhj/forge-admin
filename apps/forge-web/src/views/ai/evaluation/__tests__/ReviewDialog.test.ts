import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { ref } from 'vue'
import { expect, it, vi } from 'vitest'
import type { ResultRow, Sample } from '@/api/ai/evaluation'
import ReviewDialog from '../components/ReviewDialog.vue'

const api = vi.hoisted(() => ({ options: vi.fn(), judge: vi.fn(), review: vi.fn() }))
vi.mock('@/api/ai/evaluation', () => ({ evaluationApi: api }))
vi.mock('@/directives/permission', () => ({ hasPermission: () => true }))
vi.mock('@/composables/useDict', () => ({ useDict: () => ({ dictData: ref([{ dictValue: 'ACCEPT', dictLabel: '认可' }]) }) }))
vi.mock('@/composables/useResponsive', () => ({ useResponsive: () => ({ isMobile: ref(false) }) }))

/** 参考分可在人工意见之前独立提交，不能把任意分数直接转成人工认可。 */
it('选模型并确认后请求单侧评分，保留用户填写的意见和未选结论', async () => {
  api.options.mockResolvedValue({ models: [{ id: '6', name: '复核模型' }] })
  api.judge.mockResolvedValue({ score: 96, modelName: '复核模型', reason: '主题和批次均保留' })
  const sample: Sample = {
    title: '核对批次', input: '拟题', mockResult: '首批', expected: ['首批'], forbidden: ['第二批'], evidence: '', action: ''
  }
  const item: ResultRow = {
    id: '42', sampleNo: 1, side: 'BASE', outcome: 'PASS', output: '{"title":"首批采购"}', reason: '合格', durationMs: 15
  }
  const wrapper = mount(ReviewDialog, {
    props: { modelValue: true, id: '37', item, title: sample.title, sample, strategy: 'TITLE' },
    global: {
      plugins: [ElementPlus],
      stubs: { ElDialog: { template: '<div><slot /><slot name="footer" /></div>' }, DictValue: true }
    }
  })
  await wrapper.get('textarea').setValue('尚待确认')
  const panel = wrapper.get('details.judge')
  panel.element.setAttribute('open', '')
  await panel.trigger('toggle')
  await flushPromises()
  wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', '6')
  expect(wrapper.get('.consent button').attributes('disabled')).toBeDefined()
  await wrapper.get('.consent input').setValue(true)
  await wrapper.get('.consent button').trigger('click')
  await flushPromises()
  expect(api.judge).toHaveBeenCalledWith('37', '42', '6', true, expect.anything())
  expect(wrapper.text()).toContain('AI 参考 96 分')
  expect(wrapper.emitted('judged')).toHaveLength(1)
  expect(wrapper.get('textarea').element.value).toBe('尚待确认')
  expect(wrapper.find('input[type=radio]:checked').exists()).toBe(false)
  expect(api.review).not.toHaveBeenCalled()
  wrapper.unmount()
})
