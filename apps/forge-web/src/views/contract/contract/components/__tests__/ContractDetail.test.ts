import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, expect, it, vi } from 'vitest'
import ContractDetail from '../ContractDetail.vue'
import ContractPdfPreviewDrawer from '../ContractPdfPreviewDrawer.vue'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const { detail } = vi.hoisted(() => ({ detail: vi.fn() }))
vi.mock('@/api/contract/contract', () => ({ contractApi: { detail } }))
vi.mock('@/api/system', () => ({}))
vi.mock('@/directives/permission', () => ({ hasAllPermissions: () => true }))

async function render() {
  const wrapper = mount(ContractDetail, {
    props: { contractId: '42', modelValue: true },
    global: {
      plugins: [ElementPlus],
      directives: { permission: () => {} },
      stubs: {
        ElDialog: { name: 'ElDialog', props: ['modelValue'], template: '<div v-if="modelValue"><slot /></div>' },
        DictValue: true, PrintDialog: true
      }
    }
  })
  wrapper.getComponent({ name: 'ElDialog' }).vm.$emit('opened')
  await flushPromises()
  return wrapper
}

it('详情点击审批编号提交当前绑定，重提后传递新实例并保留合同编号', async () => {
  const first = { id: '42', contractNo: 'HT-42', processInstanceId: '111', processNo: 'SP-111' }
  const second = { ...first, processInstanceId: '222', processNo: 'SP-222' }
  detail.mockResolvedValueOnce(first).mockResolvedValueOnce(second)
  const wrapper = await render()
  expect(wrapper.get('.el-descriptions button').text()).toBe('SP-111')
  await wrapper.get('.el-descriptions button').trigger('click')
  await wrapper.vm.loadDetail()
  expect(wrapper.text()).toContain('HT-42')
  expect(wrapper.get('.el-descriptions button').text()).toBe('SP-222')
  await wrapper.get('.el-descriptions button').trigger('click')
  expect(wrapper.emitted('approval')).toEqual([[first], [second]])
  wrapper.unmount()
})

it('按变量键匹配模板显示名，并保留缺少定义的历史变量', async () => {
  detail.mockResolvedValue({
    fieldValues: { company_name: '示例公司', penalty_amount: 0, legacy_field: '原值' },
    fieldDefs: [
      { key: 'penalty_amount', label: '违约金' },
      { key: 'company_name', label: '公司名称' }
    ]
  })
  const wrapper = await render()

  const variables = wrapper.findAll('.el-descriptions')[1]
  expect(variables.findAll('td').map(cell => cell.text())).toEqual([
    '公司名称', '示例公司', '违约金', '0', 'legacy_field', '原值'
  ])
  wrapper.unmount()
})

it.each([[390, '100%'], [1280, '50%']] as const)('合同 PDF 在 %ipx 窗口使用 %s 宽度', (width, size) => {
  vi.stubGlobal('innerWidth', width)
  try {
    const wrapper = mount(ContractPdfPreviewDrawer, {
      props: { modelValue: true, pdfUrl: 'blob:contract' },
      global: { plugins: [ElementPlus], stubs: { teleport: true } }
    })
    expect(wrapper.getComponent({ name: 'ElDrawer' }).props('size')).toBe(size)
    wrapper.unmount()
  } finally {
    vi.unstubAllGlobals()
  }
})
