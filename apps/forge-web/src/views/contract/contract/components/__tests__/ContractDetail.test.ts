import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { expect, it, vi } from 'vitest'
import ContractDetail from '../ContractDetail.vue'

const { detail } = vi.hoisted(() => ({ detail: vi.fn() }))
vi.mock('@/api/contract/contract', () => ({ contractApi: { detail } }))
vi.mock('@/api/system', () => ({}))
vi.mock('@/views/workflow/instance/components/InstanceDetailDrawer.vue', () => ({ default: {} }))

it('按变量键匹配模板显示名，并保留缺少定义的历史变量', async () => {
  detail.mockResolvedValue({
    fieldValues: { company_name: '示例公司', penalty_amount: 0, legacy_field: '原值' },
    fieldDefs: [
      { key: 'penalty_amount', label: '违约金' },
      { key: 'company_name', label: '公司名称' }
    ]
  })
  const wrapper = mount(ContractDetail, {
    props: { contractId: '42', modelValue: true },
    global: {
      plugins: [ElementPlus],
      directives: { permission: () => {} },
      stubs: {
        ElDialog: { name: 'ElDialog', props: ['modelValue'], template: '<div v-if="modelValue"><slot /></div>' },
        DictValue: true, InstanceDetailDrawer: true, PrintDialog: true
      }
    }
  })
  wrapper.getComponent({ name: 'ElDialog' }).vm.$emit('opened')
  await flushPromises()

  const variables = wrapper.findAll('.el-descriptions')[1]
  expect(variables.findAll('td').map(cell => cell.text())).toEqual([
    '公司名称', '示例公司', '违约金', '0', 'legacy_field', '原值'
  ])
  wrapper.unmount()
})
