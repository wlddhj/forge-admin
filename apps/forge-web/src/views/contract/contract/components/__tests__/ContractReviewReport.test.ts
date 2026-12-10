import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import type { ContractReviewReportView } from '@/api/contract/contract'
import ContractReviewReport from '../ContractReviewReport.vue'

const report: ContractReviewReportView['report'] = {
  contractId: '42',
  templateVersionNo: 3,
  revision: 'current',
  rulesVersion: 'contract-review-v1',
  reviewProfile: '保密',
  findings: [{
    level: 'MEDIUM',
    topic: '保密',
    issue: '保密期限待确认',
    suggestion: '请确认保密期限。',
    evidence: [{ paragraph: 2, quote: '履行完毕后仍应保密' }]
  }]
}

const stubs = {
  ElAlert: true,
  ElButton: { template: '<button type="button"><slot /></button>' },
  DictValue: true
}

it('定位并高亮报告中的原文片段', async () => {
  const wrapper = mount(ContractReviewReport, {
    props: { view: { report, stale: false, paragraphs: [
      { number: 1, text: '资料的保密范围' },
      { number: 2, text: '双方履行完毕后仍应保密。' }
    ] } },
    global: { stubs }
  })
  const scrollIntoView = vi.fn()
  Object.defineProperty(wrapper.get('[data-paragraph="2"]').element, 'scrollIntoView', { value: scrollIntoView })
  await wrapper.get('.review-finding button').trigger('click')
  await flushPromises()
  expect(wrapper.get('mark').text()).toBe('履行完毕后仍应保密')
  expect(scrollIntoView).toHaveBeenCalledOnce()
  wrapper.unmount()
})

it('过期报告保留历史摘录并隐藏正文定位入口', () => {
  const wrapper = mount(ContractReviewReport, {
    props: { view: { report, stale: true, paragraphs: [] } },
    global: { stubs }
  })
  expect(wrapper.text()).toContain('履行完毕后仍应保密')
  expect(wrapper.find('button').exists()).toBe(false)
  wrapper.unmount()
})
