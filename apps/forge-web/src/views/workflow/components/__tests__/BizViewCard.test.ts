import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it, vi } from 'vitest'
import { processInstanceApi } from '@/api/workflow/process-instance'
import { formatCny } from '@/utils/amountFormat'
import InstanceDetail from '../../instance/InstanceDetail.vue'
import InstanceDetailDrawer from '../../instance/components/InstanceDetailDrawer.vue'
import BizViewCard from '../BizViewCard.vue'
import { formatBizViewField } from '../bizViewFormat'

vi.mock('vue-router', async importOriginal => ({
  ...await importOriginal<typeof import('vue-router')>(),
  useRoute: () => ({ query: {} }), useRouter: () => ({})
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({}) }))
vi.mock('@/api/system', () => ({ saveAttachmentById: vi.fn() }))
vi.mock('@/api/workflow/form', () => ({ formApi: {} }))
vi.mock('@/directives/permission', () => ({ hasPermission: () => false }))
vi.mock('@/composables/useDict', () => ({ useDict: () => ({ getDictLabel: () => '-' }) }))
vi.mock('@/utils/formCreate', () => ({ decodeFieldsDisabled: vi.fn() }))
vi.mock('../../instance/useInstanceDiagnosisAccess', () => ({
  useInstanceDiagnosisAccess: () => false, useInstanceProgressAccess: () => false
}))
vi.mock('@/api/workflow/process-instance', () => ({
  processInstanceApi: {
    getById: async () => ({
      id: '101', processDefinitionId: '9', processNo: 'WF202611220001', formType: 20,
      businessKey: 'project:10', endTime: '2026-11-22 19:32:00'
    }),
    getApprovalDetail: async () => ({ nodes: [] }),
    getComments: async () => [],
    getAiDecisions: async () => null,
    getVariables: async () => ({}),
    getBizPreview: vi.fn(async () => new Blob(['PDF'], { type: 'application/pdf' })),
    getBizView: vi.fn(async () => ({
      available: true,
      fields: [
        { label: '项目名称', value: '验证单据' },
        { label: '项目金额', value: '6666.00', format: 'CNY' },
        { label: '责任人', value: '张三' },
        { label: '责任部门', value: '技术部' },
        { label: '备注', value: null }
      ]
    }))
  }
}))

describe('业务单据只读展示', () => {
  it('宽屏单据从左侧半屏打开，预览开关不改变右侧业务卡片布局', async () => {
    const wrapper = mount(BizViewCard, {
      props: { instanceId: '101', data: { available: true, previewEnabled: true, title: '合同' } },
      global: { plugins: [ElementPlus], stubs: { teleport: true } }
    })
    const initialClasses = wrapper.classes()
    await wrapper.get('.card-header button').trigger('click')
    await flushPromises()
    expect(processInstanceApi.getBizPreview).toHaveBeenCalledWith('101', expect.any(AbortSignal))
    const drawer = wrapper.getComponent({ name: 'ElDrawer' })
    expect(drawer.props()).toMatchObject({
      modelValue: true, direction: 'ltr', size: '50%', modal: false, modalPenetrable: true
    })
    expect(wrapper.get('iframe').attributes('src')).toMatch(/^blob:.*#toolbar=0&navpanes=0&view=FitH$/)
    expect(wrapper.classes()).toEqual(initialClasses)
    drawer.vm.$emit('update:modelValue', false)
    await flushPromises()
    expect(wrapper.classes()).toEqual(initialClasses)
    expect(drawer.props('modelValue')).toBe(false)
    wrapper.unmount()
  })

  it.each([
    [375, '100%'],
    [1366, 'min(900px, 100%)'],
    [1920, 'min(900px, 100%)']
  ] as const)('审批详情在 %ipx 窗口保持 %s 宽度', (width, size) => {
    vi.stubGlobal('innerWidth', width)
    try {
      const wrapper = mount(InstanceDetailDrawer, {
        props: { modelValue: true, instanceId: '101', title: '审批详情', readOnly: true },
        global: { plugins: [ElementPlus], stubs: { teleport: true, InstanceDetail: true } }
      })
      expect(wrapper.getComponent({ name: 'ElDrawer' }).props()).toMatchObject({ title: '审批详情', size })
      wrapper.unmount()
    } finally {
      vi.unstubAllGlobals()
    }
  })

  async function mountInstanceDetail() {
    const wrapper = mount(InstanceDetail, {
      props: { embedded: true, readOnly: true, instanceId: '101' },
      global: {
        plugins: [ElementPlus],
        directives: { permission: () => {} },
        stubs: {
          FlowDiagramDialog: true, InstanceCopyDialog: true, InstanceDiagnosisDialog: true,
          InstanceProgressSummaryDialog: true, FormCreate: true, DictValue: true, ElDialog: true
        }
      }
    })
    await flushPromises()
    return wrapper
  }

  it('实例信息保留流程编号，业务卡片和打印区域按同一规则展示金额与末行备注', async () => {
    const wrapper = await mountInstanceDetail()
    expect(wrapper.get('.info-card').text()).toContain('WF202611220001')
    const card = wrapper.get('.bizview-card')
    expect(card.text()).not.toContain('WF202611220001')
    expect(card.text()).toContain('¥ 6,666.00')
    expect(card.findAll('tr')).toHaveLength(3)
    expect(card.get('tr:last-child td:last-child').text()).toBe('-')
    const print = wrapper.get('.flow-print-area')
    expect(print.text().match(/WF202611220001/g)).toHaveLength(1)
    expect(print.text()).toContain('¥ 6,666.00')
    expect(print.get('table:nth-of-type(2) tr:last-child td').attributes('colspan')).toBe('3')
    wrapper.unmount()
  })

  it('立项单据和打印都保留独立的开标日期、时间秒位和参标单位零值', async () => {
    const seconds = new Date(2028, 2, 15, 9, 30, 45).getTime() / 1000
    vi.mocked(processInstanceApi.getBizView).mockResolvedValueOnce({
      available: true,
      fields: [
        { label: '立项日期', value: '2028-02-29', format: 'DATE' },
        { label: '开标时间', value: String(seconds), format: 'DATETIME' },
        { label: '参标单位数', value: '0', format: 'INTEGER' }
      ]
    })
    const wrapper = await mountInstanceDetail()
    for (const selector of ['.bizview-card', '.flow-print-area table:nth-of-type(2)']) {
      const section = wrapper.get(selector)
      expect(section.text()).toContain('2028-02-29')
      expect(section.text()).toContain('2028-03-15 09:30:45')
      expect(section.get('tr:last-child td:last-child').text()).toBe('0')
    }
    wrapper.unmount()
  })

  it('存量立项的空字段显示占位符，日期不自动滚动到下个月', () => {
    for (const format of ['DATE', 'DATETIME', 'INTEGER'] as const) {
      expect(formatBizViewField({ label: '未填写', value: null, format })).toBe('-')
    }
    expect(formatBizViewField({ label: '立项日期', value: '2027-02-29', format: 'DATE' })).toBe('-')
  })

  it('编号、旧版字段和数字文本均保留原文，金额格式与标签无关', () => {
    expect(formatBizViewField({ label: '合同编号', value: '006666', format: 'TEXT' })).toBe('006666')
    expect(formatBizViewField({ label: '项目金额', value: '006666' })).toBe('006666')
    expect(formatBizViewField({ label: '预算', value: '6666', format: 'CNY' })).toBe('¥ 6,666.00')
  })

  it('列表和单据共用人民币格式，保留零值、分位与大额精度', () => {
    expect(formatCny(6666)).toBe('¥ 6,666.00')
    expect(formatCny('0.00')).toBe('¥ 0.00')
    expect(formatCny('12345678901234567890.01')).toBe('¥ 12,345,678,901,234,567,890.01')
    expect(formatCny('12.345')).toBe('¥ 12.35')
    for (const empty of [null, undefined, '  ', 'abc', NaN, Infinity]) {
      expect(formatCny(empty)).toBe('-')
    }
  })
})
