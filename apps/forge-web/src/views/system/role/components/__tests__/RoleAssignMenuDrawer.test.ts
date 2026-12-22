import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Role } from '@/types/system'
import RoleAssignMenuDrawer from '../RoleAssignMenuDrawer.vue'

const api = vi.hoisted(() => ({
  getMenuTree: vi.fn(), getRoleMenus: vi.fn(), assignRoleMenus: vi.fn()
}))
vi.mock('@/api/system', () => api)
enableAutoUnmount(afterEach)

function menuTree(parent = { menuType: 0, permission: '' }) {
  return [
    { id: 1, menuName: '系统管理', menuType: 0, children: [
      { id: 2, menuName: '权限管理', ...parent, children: [
        { id: 3, menuName: '用户管理', menuType: 1, children: [
          { id: 31, menuName: '新增', menuType: 2 }
        ] },
        { id: 4, menuName: '角色管理', menuType: 1 }
      ] }
    ] }
  ]
}

async function openDrawer(ids: number[]) {
  api.getRoleMenus.mockResolvedValue(ids)
  const wrapper = mount(RoleAssignMenuDrawer, {
    props: { modelValue: true, role: { id: 9 } as Role },
    global: {
      plugins: [ElementPlus],
      stubs: { ElDrawer: { template: '<div><slot /><footer><slot name="footer" /></footer></div>' } }
    }
  })
  await flushPromises()
  return wrapper
}

type Drawer = Awaited<ReturnType<typeof openDrawer>>
const checkbox = (wrapper: Drawer, label: string) => wrapper.findAll('.el-tree-node__content')
  .find(row => row.get('.menu-node-label').text() === label)!
  .get<HTMLInputElement>('.el-checkbox input')

async function submit(wrapper: Drawer) {
  await wrapper.get('footer button.el-button--primary').trigger('click')
  await flushPromises()
  expect(api.assignRoleMenus).toHaveBeenCalledTimes(1)
  const [roleId, ids] = api.assignRoleMenus.mock.calls[0]
  expect(roleId).toBe(9)
  expect(wrapper.emitted('success')).toHaveLength(1)
  return [...ids].sort((a, b) => a - b)
}

describe('角色分配菜单', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getMenuTree.mockResolvedValue(menuTree())
  })

  it('勾选一个子菜单时同时提交按钮和每一级半选目录', async () => {
    const wrapper = await openDrawer([])
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    await checkbox(wrapper, '用户管理').setValue(true)
    await flushPromises()
    expect(await submit(wrapper)).toEqual([1, 2, 3, 31])
  })

  it('旧角色缺少父目录时，无需重新勾选即可补齐', async () => {
    const wrapper = await openDrawer([3, 31])
    expect(await submit(wrapper)).toEqual([1, 2, 3, 31])
  })

  it('全选后取消一个子菜单，父目录仍保留且只提交一次', async () => {
    const wrapper = await openDrawer([1, 2, 3, 4, 31])
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    await checkbox(wrapper, '角色管理').setValue(false)
    await flushPromises()
    expect(await submit(wrapper)).toEqual([1, 2, 3, 31])
  })

  it('回显已有的半选目录不会选中兄弟菜单，重复保存不产生重复 ID', async () => {
    const wrapper = await openDrawer([1, 2, 3, 31])
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    expect(checkbox(wrapper, '用户管理').element.checked).toBe(true)
    expect(checkbox(wrapper, '角色管理').element.checked).toBe(false)
    expect(await submit(wrapper)).toEqual([1, 2, 3, 31])
  })

  it.each([
    { menuType: 1, permission: '' },
    { menuType: 0, permission: 'system:user:list' }
  ])('跳过半选的非纯目录（menuType=$menuType，permission=$permission），仍补齐上级纯目录', async (parent) => {
    api.getMenuTree.mockResolvedValue(menuTree(parent))
    const wrapper = await openDrawer([3])
    expect(await submit(wrapper)).toEqual([1, 3])
  })

  it('取消最后一个子菜单后不再提交父目录或按钮', async () => {
    const wrapper = await openDrawer([1, 2, 3, 31])
    await wrapper.get('.menu-assign-toolbar button').trigger('click')
    await checkbox(wrapper, '用户管理').setValue(false)
    await flushPromises()
    expect(await submit(wrapper)).toEqual([])
  })

  it('读取角色授权失败时禁止提交，防止意外清空权限', async () => {
    const log = vi.spyOn(console, 'error').mockImplementation(() => {})
    try {
      api.getRoleMenus.mockRejectedValueOnce(new Error('加载失败'))
      const wrapper = await openDrawer([])
      expect(wrapper.get<HTMLButtonElement>('footer button.el-button--primary').element.disabled).toBe(true)
      expect(api.assignRoleMenus).not.toHaveBeenCalled()
    } finally {
      log.mockRestore()
    }
  })
})
