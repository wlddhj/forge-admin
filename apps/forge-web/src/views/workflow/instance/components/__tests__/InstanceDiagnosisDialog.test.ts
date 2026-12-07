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
      ElButton: true,
      ElTag: { template: '<span><slot /></span>' },
      ElCollapse: { template: '<div><slot /></div>' },
      ElCollapseItem: { template: '<section><slot name="title" /><slot /></section>' },
      ElDescriptions: true,
      ElDescriptionsItem: true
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

  it('按实际调用顺序显示查证过程，并标出结论引用的记录', async () => {
    diagnose.mockResolvedValue({
      ...result('查到终态回调投递失败'),
      diagnosisMode: 'AGENT',
      runId: '9007199254740993',
      steps: [
        { title: '核验流程实例', summary: '实例已结束', source: 'RULE' },
        { title: '查询终态投递', summary: '查到 1 个回调的最近记录', source: 'AGENT' }
      ],
      deliveries: [{ recordId: '96001', callbackName: '业务回调', statusLabel: '投递失败' }],
      citedRecordIds: ['96001']
    } satisfies InstanceDiagnosis)
    const wrapper = mountDiagnosis()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('Agent 自主查证')
    expect(text).toContain('运行 ID 9007199254740993')
    expect(text.indexOf('核验流程实例')).toBeLessThan(text.indexOf('查询终态投递'))
    expect(text).toContain('Agent 调用')
    expect(text).toContain('结论引用')
    wrapper.unmount()
  })

  it('规则回退时区分模型步骤和系统补查', async () => {
    diagnose.mockResolvedValue({
      ...result('暂未查到终态回调投递记录'),
      diagnosisMode: 'RULE',
      steps: [
        { title: '查询终态投递', summary: '暂无记录', source: 'AGENT' },
        { title: '核对回调订阅', summary: '查到 1 个启用的订阅', source: 'RULE' }
      ]
    } satisfies InstanceDiagnosis)
    const wrapper = mountDiagnosis()
    await flushPromises()

    expect(wrapper.text()).toContain('规则诊断')
    expect(wrapper.text()).toContain('查询终态投递Agent 调用')
    expect(wrapper.text()).toContain('核对回调订阅系统核验')
    wrapper.unmount()
  })
})
