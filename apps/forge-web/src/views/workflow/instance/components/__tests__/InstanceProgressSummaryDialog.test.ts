import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { InstanceProgressSummary } from '@/api/workflow/process-instance'
import InstanceProgressSummaryDialog from '../InstanceProgressSummaryDialog.vue'

const { summarizeProgress, hasAllPermissions } = vi.hoisted(() => ({
  summarizeProgress: vi.fn(),
  hasAllPermissions: vi.fn()
}))

vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: { summarizeProgress } }))
vi.mock('@/directives/permission', () => ({ hasAllPermissions }))

const showDialog = (modelValue = true) => mount(InstanceProgressSummaryDialog, {
  props: { modelValue, instanceId: '42' },
  global: {
    stubs: {
      ElDialog: { props: ['modelValue'], template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>' },
      ElAlert: { props: ['title'], template: '<p>{{ title }}</p>' },
      ElButton: true,
      RouterLink: { props: ['to'], template: '<a :href="String(to.query.runId)"><slot /></a>' }
    }
  }
})

describe('InstanceProgressSummaryDialog', () => {
  beforeEach(() => {
    summarizeProgress.mockReset()
    hasAllPermissions.mockReturnValue(true)
  })

  it('打开时展示摘要，可按原始长整数定位运行记录', async () => {
    summarizeProgress.mockResolvedValue({
      runId: '9007199254740993', status: 'SUCCEEDED', value: { stage: 'ACTIVE', text: '正在进行采购复核。' }
    } satisfies InstanceProgressSummary)
    const wrapper = showDialog(false)
    expect(summarizeProgress).not.toHaveBeenCalled()
    await wrapper.setProps({ modelValue: true })
    await flushPromises()
    expect(summarizeProgress).toHaveBeenCalledWith('42', expect.any(AbortSignal))
    expect(wrapper.text()).toContain('正在进行采购复核。')
    expect(wrapper.get('a').attributes('href')).toBe('9007199254740993')
    wrapper.unmount()
  })

  it('切换实例时丢弃旧结果，并为有运行 ID 的失败保留排查信息', async () => {
    let resolvePrevious!: (result: InstanceProgressSummary) => void
    summarizeProgress.mockReturnValueOnce(new Promise<InstanceProgressSummary>(resolve => { resolvePrevious = resolve }))
      .mockResolvedValueOnce({ runId: '43', status: 'INVALID_OUTPUT', failureReason: '模型判断与流程实际状态不符' })
    hasAllPermissions.mockReturnValue(false)
    const wrapper = showDialog()
    const oldSignal = summarizeProgress.mock.calls[0][1] as AbortSignal
    await wrapper.setProps({ instanceId: '43' })
    resolvePrevious({ runId: '42', status: 'SUCCEEDED', value: { stage: 'ENDED', text: '旧流程已结束。' } })
    await flushPromises()
    expect(oldSignal.aborted).toBe(true)
    expect(wrapper.text()).not.toContain('旧流程已结束')
    expect(wrapper.text()).toContain('模型判断与流程实际状态不符')
    expect(wrapper.text()).toContain('运行 ID 43')
    expect(wrapper.find('a').exists()).toBe(false)
    wrapper.unmount()
  })
})
