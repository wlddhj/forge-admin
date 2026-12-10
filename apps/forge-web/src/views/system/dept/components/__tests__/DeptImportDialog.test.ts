import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElButton, ElUpload } from 'element-plus'
import type { DeptImportResult } from '@/api/system/dept'
import { useUserStore } from '@/stores/user'
import DeptImportDialog from '../DeptImportDialog.vue'

const api = vi.hoisted(() => ({
  downloadDeptImportTemplate: vi.fn(),
  validateDeptImport: vi.fn(),
  importDepartments: vi.fn()
}))
vi.mock('@/api/system/dept', () => api)
vi.mock('@/stores/user', async () => {
  const { reactive } = await import('vue')
  const store = reactive({ tenantId: 1 })
  return { useUserStore: () => store }
})

const successfulCheck: DeptImportResult = { tenantId: 1, totalRows: 2, validRows: 2, createdCount: 0, errors: [] }

describe('DeptImportDialog', () => {
  let wrapper: ReturnType<typeof mount<typeof DeptImportDialog>>

  beforeEach(async () => {
    vi.resetAllMocks()
    useUserStore().tenantId = 1
    wrapper = mount(DeptImportDialog, {
      props: { modelValue: true },
      attachTo: document.body,
      global: { plugins: [ElementPlus], stubs: { transition: false } }
    })
    await flushPromises()
  })

  afterEach(() => wrapper.unmount())

  function button(label: string) {
    const button = wrapper.findAllComponents(ElButton).find(item => item.text() === label)
    if (!button) throw new Error(`缺少按钮 ${label}`)
    return button
  }

  async function select(file: File) {
    wrapper.getComponent(ElUpload).vm.$emit('update:fileList', [{ name: file.name, raw: file }])
    await flushPromises()
  }

  it('要求先校验，并使用校验的文件和租户提交', async () => {
    api.validateDeptImport.mockResolvedValue(successfulCheck)
    api.importDepartments.mockResolvedValue({ ...successfulCheck, createdCount: 2 })
    const file = new File(['workbook'], '部门.xlsx')

    await select(file)
    expect(button('确认导入').props('disabled')).toBe(true)
    await button('上传校验').trigger('click')
    await flushPromises()
    expect(button('确认导入').props('disabled')).toBe(false)

    await button('确认导入').trigger('click')
    await flushPromises()
    expect(api.importDepartments).toHaveBeenCalledWith(file, 1)
    expect(wrapper.emitted('success')).toHaveLength(1)
  })

  it('显示原始错误行，并禁止确认导入', async () => {
    api.validateDeptImport.mockResolvedValue({
      ...successfulCheck,
      validRows: 1,
      errors: [{ rowNumber: 7, field: '上级部门路径', message: '上级部门不存在' }]
    })
    await select(new File(['workbook'], '部门.xlsx'))
    await button('上传校验').trigger('click')
    await flushPromises()

    expect(wrapper.get('tbody tr').text()).toContain('7')
    expect(wrapper.get('tbody tr').text()).toContain('上级部门不存在')
    expect(button('确认导入').props('disabled')).toBe(true)
  })

  it('切换租户会作废正在返回的校验结果', async () => {
    let finish!: (result: DeptImportResult) => void
    api.validateDeptImport.mockReturnValue(new Promise<DeptImportResult>(resolve => { finish = resolve }))
    await select(new File(['workbook'], '部门.xlsx'))
    await button('上传校验').trigger('click')
    useUserStore().tenantId = 2
    finish(successfulCheck)
    await flushPromises()

    expect(button('确认导入').props('disabled')).toBe(true)
    expect(api.importDepartments).not.toHaveBeenCalled()
  })
})
