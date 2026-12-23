import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElSelect } from 'element-plus'
import { afterEach, expect, it, vi } from 'vitest'
import { addConfig, updateConfig } from '@/api/system'
import type { Config } from '@/types/system'
import ConfigFormDialog from '../components/ConfigFormDialog.vue'

vi.mock('@/api/system', () => ({
  addConfig: vi.fn(),
  updateConfig: vi.fn(),
  getDictDataByType: async () => [
    { dictValue: 'text', dictLabel: '文本' },
    { dictValue: 'number', dictLabel: '数字' },
    { dictValue: 'boolean', dictLabel: '布尔' },
    { dictValue: 'json', dictLabel: 'JSON' }
  ]
}))

const entry: Config = {
  id: 5, configName: '模型故障转移', configKey: 'ai.model.fallback-enabled',
  configType: 'boolean', configValue: 'true', configGroup: 'ai', remark: '', isSystem: 1, createTime: ''
}

async function openForm(row: Config | null) {
  const wrapper = mount(ConfigFormDialog, {
    props: { modelValue: true, row },
    global: { plugins: [ElementPlus] }
  })
  await flushPromises()
  async function selectType(type: string) {
    const select = wrapper.getComponent(ElSelect)
    select.vm.$emit('update:modelValue', type)
    select.vm.$emit('change', type)
    await flushPromises()
  }
  async function submit() {
    await wrapper.get('button.el-button--primary').trigger('click')
    await flushPromises()
  }
  return { wrapper, selectType, submit }
}

afterEach(() => { vi.clearAllMocks() })

it.each([
  ['1', 'true', 'false'], ['0', 'false', 'true'],
  ['true', 'true', 'false'], ['false', 'false', 'true']
])('布尔值 %s 正确回显，切换后统一保存为 true 或 false', async (configValue, checked, expected) => {
  const row = { ...entry, configValue }
  const { wrapper, submit } = await openForm(row)
  expect(wrapper.get('[role="switch"]').attributes('aria-checked')).toBe(checked)
  await wrapper.get('.el-switch').trigger('click')
  expect(row.configValue).toBe(configValue)
  await submit()
  expect(updateConfig).toHaveBeenCalledWith(expect.objectContaining({ id: row.id, configValue: expected }))
  expect(wrapper.emitted('success')).toHaveLength(1)
  wrapper.unmount()
})

it.each(['0', '-2.5', ''])('数字框回显后输入「%s」，以字符串保存', async (input) => {
  const { wrapper, submit } = await openForm({ ...entry, configType: 'number', configValue: '30' })
  const field = wrapper.get<HTMLInputElement>('[role="spinbutton"]')
  expect(field.element.value).toBe('30')
  await field.setValue(input)
  await submit()
  expect(updateConfig).toHaveBeenCalledWith(expect.objectContaining({ configType: 'number', configValue: input }))
  wrapper.unmount()
})

it('新增时先选类型再输入值，切换控件不提交不兼容的旧值', async () => {
  const { wrapper, selectType, submit } = await openForm(null)
  const labels = wrapper.findAll('.el-form-item__label').map(label => label.text())
  expect(labels.slice(2, 4)).toEqual(['配置类型', '配置值'])
  await wrapper.get('input[placeholder="请输入配置名称"]').setValue('开关')
  await wrapper.get('input[placeholder="请输入配置键"]').setValue('test.enabled')
  const text = 'textarea[placeholder="请输入配置值"]'
  await wrapper.get(text).setValue('{"key": 1}')
  await selectType('json')
  expect(wrapper.get<HTMLTextAreaElement>(text).element.value).toBe('{"key": 1}')
  await selectType('number')
  expect(wrapper.get<HTMLInputElement>('[role="spinbutton"]').element.value).toBe('')
  await selectType('boolean')
  expect(wrapper.get('[role="switch"]').attributes('aria-checked')).toBe('false')
  await submit()
  expect(addConfig).toHaveBeenCalledWith({
    configName: '开关', configKey: 'test.enabled', configGroup: 'system', configType: 'boolean', configValue: 'false', remark: ''
  })
  wrapper.unmount()
})
