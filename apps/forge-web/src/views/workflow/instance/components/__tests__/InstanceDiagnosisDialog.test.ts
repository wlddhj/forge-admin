import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { InstanceDiagnosis } from '@/api/workflow/process-instance'
import InstanceDiagnosisDialog from '../InstanceDiagnosisDialog.vue'

const { diagnose } = vi.hoisted(() => ({ diagnose: vi.fn() }))

vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: { diagnose } }))

const result = (title: string): InstanceDiagnosis => ({ title, findings: [], nextSteps: [], deliveries: [] })

const mountDiagnosis = (modelValue = true) => mount(InstanceDiagnosisDialog, {
  props: { modelValue, instanceId: '123' },
  global: {
    stubs: {
      ElDialog: {
        props: ['modelValue'],
        template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>'
      },
      ElAlert: { props: ['title'], template: '<div>{{ title }}</div>' },
      ElButton: true
    }
  }
})

/** 防止切换实例后，先前实例的诊断覆盖当前详情。 */
describe('InstanceDiagnosisDialog', () => {
  beforeEach(() => diagnose.mockReset())

  it('打开前不查询，打开后展示当前诊断', async () => {
    diagnose.mockResolvedValue(result('流程尚未结束'))
    const wrapper = mountDiagnosis(false)
    expect(diagnose).not.toHaveBeenCalled()

    await wrapper.setProps({ modelValue: true })
    await flushPromises()
    expect(diagnose).toHaveBeenCalledWith('123', expect.any(AbortSignal))
    expect(wrapper.text()).toContain('流程尚未结束')
    wrapper.unmount()
  })

  it('切换实例时取消旧请求并忽略延迟返回', async () => {
    let resolvePrevious!: (diagnosis: InstanceDiagnosis) => void
    diagnose.mockReturnValueOnce(new Promise<InstanceDiagnosis>(resolve => { resolvePrevious = resolve }))
      .mockResolvedValueOnce(result('当前实例的结果'))
    const wrapper = mountDiagnosis()
    const previousSignal = diagnose.mock.calls[0][1] as AbortSignal

    await wrapper.setProps({ instanceId: '456' })
    await flushPromises()
    expect(previousSignal.aborted).toBe(true)
    resolvePrevious(result('旧实例的结果'))
    await flushPromises()

    expect(wrapper.text()).toContain('当前实例的结果')
    expect(wrapper.text()).not.toContain('旧实例的结果')
    wrapper.unmount()
  })
})
