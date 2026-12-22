import { flushPromises, mount, shallowMount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter, routerKey } from 'vue-router'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import * as icons from '@element-plus/icons-vue'
import { buildCategories, filterByKeyword } from '@/composables/useFullscreenMenuData'
import { useMenuNavigation } from '@/composables/useMenuNavigation'
import { usePermissionStore } from '@/stores/permission'
import type { MenuTree } from '@/types/system'
import Dashboard from '@/views/dashboard/index.vue'
import SidebarMenuItem from '../SidebarMenuItem.vue'

vi.mock('@/stores/user', () => ({ useUserStore: () => ({ menus: [aiMenu] }) }))
vi.mock('@/router/constants', () => ({
  loadComponent: () => ({ template: '<div />' }),
  LAYOUT_COMPONENT: { template: '<div />' }
}))
vi.mock('@/views/dashboard/components/TodoTaskCard.vue', () => ({ default: { template: '<div />' } }))
vi.mock('@/api/system', () => ({
  getDashboardStats: async () => ({}),
  getLatestNotices: async () => []
}))

const aiMenu = {
  id: 300, menuName: 'AI管理', menuType: 0, routePath: '/ai',
  children: [
    { id: 301, menuName: '智能对话', menuType: 1, routePath: 'chat', isNewWindow: 1 },
    { id: 336, menuName: '人工待办', menuType: 1, routePath: '/ai/agent/todo' },
    {
      id: 380, menuName: '智能体与自动化', menuType: 0, routePath: '/ai/automation',
      children: [
        { id: 346, menuName: '定时任务', menuType: 1, routePath: '/ai/agent/job' },
        { id: 367, menuName: 'BOT 巡检', menuType: 1, routePath: '/ai/bot', status: 0 }
      ]
    },
    {
      id: 381, menuName: '知识与技能', menuType: 0, routePath: '/ai/knowledge',
      children: [
        { id: 310, menuName: '文档管理', menuType: 1, routePath: '/ai/document', visible: 0 },
        { id: 311, menuName: '删除', menuType: 2 }
      ]
    },
    { id: 382, menuName: '运行监控', menuType: 0, routePath: '/ai/monitor', children: [] }
  ]
} as MenuTree

function renderMenu(menu: MenuTree) {
  return mount(SidebarMenuItem, {
    props: { menu },
    global: {
      stubs: {
        ElSubMenu: { template: '<section><h3><slot name="title" /></h3><slot /></section>' },
        ElMenuItem: { template: '<a><slot /></a>' }
      }
    }
  })
}

describe('分组菜单', () => {
  it('共用导航只展示可用分组，快捷入口和三级页面保留绝对路径', () => {
    const wrapper = renderMenu(aiMenu)
    expect(wrapper.findAll('h3').map(node => node.text())).toEqual(['AI管理', '智能体与自动化'])
    expect(wrapper.findAll('a').map(node => node.attributes('index'))).toEqual([
      '/ai/chat', '/ai/agent/todo', '/ai/agent/job'
    ])
  })

  it('全屏菜单仅计入可见页面，搜索分组可以直达原页面', () => {
    const categories = buildCategories([aiMenu])
    expect(categories[0].count).toBe(3)
    expect(filterByKeyword(categories, '自动化')[0].groups[0].items)
      .toMatchObject([{ id: 346, fullPath: '/ai/agent/job' }])
    expect(filterByKeyword(categories, '文档')).toEqual([])
    expect(filterByKeyword(categories, '对话')[0].groups[0].items)
      .toMatchObject([{ fullPath: '/ai/chat', isNewWindow: 1 }])
  })

  it('递归菜单按入口新开，保留原窗口高亮，站内相对路径可在新窗口直接匹配', async () => {
    const menu = {
      id: 1, menuType: 0, menuName: '系统管理', routePath: '/system/',
      children: [
        { id: 2, menuType: 1, menuName: '用户', routePath: 'user', componentPath: 'user', isNewWindow: 1 },
        { id: 3, menuType: 1, menuName: '手册', routePath: 'HTTPS://example.org/docs', componentPath: 'docs', isNewWindow: 0 },
        { id: 4, menuType: 1, menuName: '角色', routePath: '/system/role', componentPath: 'role' }
      ]
    } as MenuTree
    const permission = usePermissionStore(createPinia())
    permission.setRoutes([menu])
    const router = createRouter({ history: createMemoryHistory('/admin'), routes: permission.routes })
    expect(router.resolve('/system/user').name).toBe('menu_2')
    expect(router.hasRoute('menu_3')).toBe(false)
    await router.push('/dashboard')
    const open = vi.spyOn(window, 'open').mockReturnValue(null)
    const wrapper = mount({
      components: { SidebarMenuItem },
      setup: () => ({ menu, ...useMenuNavigation() }),
      template: `<el-menu ref="menuRef" default-active="/dashboard">
        <el-menu-item index="/dashboard">首页</el-menu-item>
        <SidebarMenuItem :menu="menu" @navigate="navigate" />
      </el-menu>`
    }, { global: { plugins: [ElementPlus], provide: { [routerKey]: router } } })
    try {
      const items = wrapper.findAll('.el-menu-item')
      await items[1].trigger('click')
      expect(open).toHaveBeenCalledWith('/admin/system/user', '_blank', 'noopener')
      await items[2].trigger('click')
      expect(open).toHaveBeenLastCalledWith('HTTPS://example.org/docs', '_blank', 'noopener')
      expect(router.currentRoute.value.path).toBe('/dashboard')
      expect(items[0].classes()).toContain('is-active')
      await items[3].trigger('click')
      await flushPromises()
      expect(router.currentRoute.value.path).toBe('/system/role')
      expect(open).toHaveBeenCalledTimes(2)
    } finally {
      wrapper.unmount()
      open.mockRestore()
    }
  })

  it('仅剩空目录时隐藏整个模块，保留原树供隐藏路由注册', () => {
    const empty = { ...aiMenu, children: aiMenu.children!.slice(3) }
    expect(renderMenu(empty).text()).toBe('')
    expect(buildCategories([empty])).toEqual([])
    expect(empty.children[0].children?.map(child => child.id)).toEqual([310, 311])
  })

  it('首页沿用旧收藏编号，编辑时能找到分组内页面且排除隐藏项', async () => {
    localStorage.setItem('dashboard-favorites', '["346","301"]')
    const push = vi.fn()
    const open = vi.spyOn(window, 'open').mockReturnValue(null)
    const router = { push, currentRoute: { value: { path: '/dashboard' } }, resolve: (href: string) => ({ href }) }
    const wrapper = shallowMount(Dashboard, {
      global: {
        plugins: [ElementPlus], components: icons, renderStubDefaultSlot: true,
        provide: { [routerKey]: router }
      }
    })
    try {
      await flushPromises()
      expect(wrapper.get('.favorite-label').text()).toBe('定时任务')
      await wrapper.get('.favorite-item').trigger('click')
      expect(push).toHaveBeenCalledWith('/ai/agent/job')
      await wrapper.findAll('.favorite-item')[1].trigger('click')
      expect(open).toHaveBeenCalledWith('/ai/chat', '_blank', 'noopener')
      expect(push).toHaveBeenCalledTimes(1)
      expect(wrapper.findAll('.function-item .item-label').map(node => node.text()))
        .toEqual(['智能对话', '人工待办', '定时任务'])
    } finally {
      wrapper.unmount()
      open.mockRestore()
      localStorage.removeItem('dashboard-favorites')
    }
  })
})
