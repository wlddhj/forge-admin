import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { TenantPackageEntity } from '@/api/system/tenant-package'
import MenuAssignTree from '@/components/MenuAssignTree.vue'
import PackageFormDrawer from '../PackageFormDrawer.vue'

const api = vi.hoisted(() => ({
  getMenuTree: vi.fn(), getDictDataByType: async () => [],
  getTenantPackageDetail: vi.fn(), addTenantPackage: vi.fn(), updateTenantPackage: vi.fn()
}))
vi.mock('@/api/system', () => api)
vi.mock('@/api/system/tenant-package', () => api)
enableAutoUnmount(afterEach)

const tree = [
  { id: 1, menuName: '系统管理', menuType: 0, children: [
    { id: 2, menuName: '权限管理', menuType: 0, children: [
      { id: 3, menuName: '用户管理', menuType: 1, children: [
        { id: 31, menuName: '新增', menuType: 2 },
        { id: 32, menuName: '编辑', menuType: 2 }
      ] },
      { id: 4, menuName: '角色管理', menuType: 1 }
    ] }
  ] }
]

async function openDrawer(menuIds?: number[]) {
  const row: TenantPackageEntity | null = menuIds
    ? { id: 9, name: '标准版', code: 'standard', status: 1, remark: null, menuIds, createTime: '' }
    : null
  api.getTenantPackageDetail.mockResolvedValue(row)
  const wrapper = mount(PackageFormDrawer, {
    props: { modelValue: true, row },
    global: {
      plugins: [ElementPlus],
      stubs: { ElDrawer: { template: '<div><slot /><footer><slot name="footer" /></footer></div>' } }
    }
  })
  await flushPromises()
  return wrapper
}

type Drawer = Awaited<ReturnType<typeof openDrawer>>
const confirmButton = (wrapper: Drawer) => wrapper.get<HTMLButtonElement>('footer button.el-button--primary')
const checkbox = (wrapper: Drawer, label: string) => wrapper.findAll('.el-tree-node__content')
  .find(row => row.get('.menu-node-label').text() === label)!
  .get<HTMLInputElement>('.el-checkbox input')

async function submit(wrapper: Drawer) {
  await confirmButton(wrapper).trigger('click')
  await flushPromises()
  const editing = !!wrapper.props('row')
  const save = editing ? api.updateTenantPackage : api.addTenantPackage
  expect(save).toHaveBeenCalledTimes(1)
  expect(wrapper.emitted('success')).toHaveLength(1)
  const [payload] = save.mock.calls[0]
  expect(payload).toMatchObject({ name: '标准版', code: 'standard', id: editing ? 9 : undefined })
  return [...payload.menuIds].sort((a, b) => a - b)
}

describe('租户套餐关联菜单', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getMenuTree.mockResolvedValue(tree)
  })

  it('新增时补齐多级半选目录，保留菜单和按钮，不回写表单勾选集', async () => {
    const wrapper = await openDrawer()
    await wrapper.get('input[placeholder="请输入套餐名称"]').setValue('标准版')
    await wrapper.get('input[placeholder^="请输入套餐编码"]').setValue('standard')
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    await checkbox(wrapper, '用户管理').setValue(true)
    await flushPromises()
    expect(await submit(wrapper)).toEqual([1, 2, 3, 31, 32])
    expect(wrapper.getComponent(MenuAssignTree).props('modelValue')).toEqual([3, 31, 32])
  })

  it('旧套餐直接保存时补齐缺失目录，跳过半选的菜单和带权限标识的目录', async () => {
    api.getMenuTree.mockResolvedValueOnce([
      ...tree,
      { id: 5, menuType: 1, children: [{ id: 6, menuType: 1 }, { id: 7, menuType: 1 }] },
      { id: 8, menuType: 0, permission: 'system:role:list', children: [
        { id: 9, menuType: 1 }, { id: 10, menuType: 1 }
      ] }
    ])
    const wrapper = await openDrawer([3, 31, 6, 9])
    expect(await submit(wrapper)).toEqual([1, 2, 3, 6, 9, 31])
  })

  it('回显半选目录不勾选兄弟菜单，直接保存不重复提交目录', async () => {
    const wrapper = await openDrawer([1, 2, 3, 31])
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    expect(checkbox(wrapper, '用户管理').element.checked).toBe(true)
    expect(checkbox(wrapper, '角色管理').element.checked).toBe(false)
    expect(await submit(wrapper)).toEqual([1, 2, 3, 31])
  })

  it('仅取消一个按钮后保留半选目录和其他按钮', async () => {
    const wrapper = await openDrawer([1, 2, 3, 31, 32])
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    await wrapper.get('.menu-node-button input').setValue(false)
    await flushPromises()
    expect(await submit(wrapper)).toEqual([1, 2, 3, 32])
  })

  it('取消最后一个子菜单后提交空集合', async () => {
    const wrapper = await openDrawer([1, 2, 3, 31])
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    await checkbox(wrapper, '用户管理').setValue(false)
    await flushPromises()
    expect(await submit(wrapper)).toEqual([])
  })

  it('等待菜单树加载完成后才允许提交，加载失败时禁止保存', async () => {
    let rejectTree!: (error: Error) => void
    api.getMenuTree.mockReturnValueOnce(new Promise((_, reject) => { rejectTree = reject }))
    const wrapper = await openDrawer([3])
    expect(confirmButton(wrapper).element.disabled).toBe(true)
    rejectTree(new Error('菜单加载失败'))
    await flushPromises()
    expect(confirmButton(wrapper).element.disabled).toBe(true)
    expect(wrapper.text()).toContain('菜单加载失败，请重新打开')
    expect(api.updateTenantPackage).not.toHaveBeenCalled()
  })
})
