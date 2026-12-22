import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { MenuTree } from '@/types/system'
import MenuFormDialog from '../MenuFormDialog.vue'

const api = vi.hoisted(() => ({
  addMenu: vi.fn(), updateMenu: vi.fn(), getMenuTree: async () => [], getDictDataByType: async () => []
}))
vi.mock('@/api/system', () => api)

async function openForm(row?: MenuTree) {
  const wrapper = mount(MenuFormDialog, {
    props: { modelValue: true, row, parentId: 10 },
    global: {
      plugins: [ElementPlus],
      stubs: {
        ElDialog: { template: '<div><slot /><slot name="footer" /></div>' },
        IconPicker: true, ElTreeSelect: true
      }
    }
  })
  await flushPromises()
  return wrapper
}

const row = {
  id: 11, parentId: 10, menuName: '报表', menuType: 1, routePath: '/data/report', isNewWindow: 1
} as MenuTree

describe('菜单打开方式', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('新增子菜单默认关闭，开启后提交站内地址和独立标识', async () => {
    const wrapper = await openForm()
    try {
      expect(wrapper.get('.el-switch').classes()).not.toContain('is-checked')
      await wrapper.get('input[placeholder="请输入菜单名称"]').setValue('报表')
      await wrapper.get('input[placeholder^="请输入站内"]').setValue('report')
      await wrapper.get('.el-switch').trigger('click')
      await wrapper.get('button.el-button--primary').trigger('click')
      await flushPromises()
      expect(api.addMenu).toHaveBeenCalledWith(expect.objectContaining({
        parentId: 10, routePath: 'report', isExternal: 0, isNewWindow: 1
      }))
      expect(wrapper.emitted('success')).toHaveLength(1)
    } finally {
      wrapper.unmount()
    }
  })

  it('编辑回显开关，切换外链后隐藏并清除站内开关', async () => {
    const wrapper = await openForm(row)
    try {
      expect(wrapper.get('.el-switch').classes()).toContain('is-checked')
      await wrapper.get('input[placeholder^="请输入站内"]').setValue(' https://example.org/report ')
      expect(wrapper.find('.el-switch').exists()).toBe(false)
      expect(wrapper.text()).toContain('外链始终在新窗口打开')
      await wrapper.get('button.el-button--primary').trigger('click')
      await flushPromises()
      expect(api.updateMenu).toHaveBeenCalledWith(expect.objectContaining({
        id: 11, routePath: 'https://example.org/report', isExternal: 1, isNewWindow: 0
      }))
    } finally {
      wrapper.unmount()
    }
  })

  it.each([0, 2])('菜单类型 %i 不显示新窗口开关', async (menuType) => {
    const wrapper = await openForm({ ...row, menuType })
    try {
      expect(wrapper.find('.el-switch').exists()).toBe(false)
      await wrapper.get('button.el-button--primary').trigger('click')
      await flushPromises()
      expect(api.updateMenu).toHaveBeenCalledWith(expect.objectContaining({ menuType, isNewWindow: 0 }))
    } finally {
      wrapper.unmount()
    }
  })
})
