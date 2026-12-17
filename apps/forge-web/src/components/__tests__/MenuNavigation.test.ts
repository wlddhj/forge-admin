import { flushPromises, mount, shallowMount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import ElementPlus from 'element-plus'
import * as icons from '@element-plus/icons-vue'
import { buildCategories, filterByKeyword } from '@/composables/useFullscreenMenuData'
import type { MenuTree } from '@/types/system'
import Dashboard from '@/views/dashboard/index.vue'
import SidebarMenuItem from '../SidebarMenuItem.vue'

vi.mock('@/stores/user', () => ({ useUserStore: () => ({ menus: [aiMenu] }) }))
vi.mock('@/stores/permission', () => ({}))
vi.mock('@/views/dashboard/components/TodoTaskCard.vue', () => ({ default: { template: '<div />' } }))
vi.mock('@/api/system', () => ({
  getDashboardStats: async () => ({}),
  getLatestNotices: async () => []
}))

const aiMenu = {
  id: 300, menuName: 'AI管理', menuType: 0, routePath: '/ai',
  children: [
    { id: 301, menuName: '智能对话', menuType: 1, routePath: '/ai/chat' },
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
  })

  it('仅剩空目录时隐藏整个模块，保留原树供隐藏路由注册', () => {
    const empty = { ...aiMenu, children: aiMenu.children!.slice(3) }
    expect(renderMenu(empty).text()).toBe('')
    expect(buildCategories([empty])).toEqual([])
    expect(empty.children[0].children?.map(child => child.id)).toEqual([310, 311])
  })

  it('首页沿用旧收藏编号，编辑时能找到分组内页面且排除隐藏项', async () => {
    localStorage.setItem('dashboard-favorites', '["346"]')
    const push = vi.fn()
    const wrapper = shallowMount(Dashboard, {
      global: {
        plugins: [ElementPlus], components: icons, renderStubDefaultSlot: true,
        mocks: { $router: { push } }
      }
    })
    try {
      await flushPromises()
      expect(wrapper.get('.favorite-label').text()).toBe('定时任务')
      await wrapper.get('.favorite-item').trigger('click')
      expect(push).toHaveBeenCalledWith('/ai/agent/job')
      expect(wrapper.findAll('.function-item .item-label').map(node => node.text()))
        .toEqual(['智能对话', '人工待办', '定时任务'])
    } finally {
      wrapper.unmount()
      localStorage.removeItem('dashboard-favorites')
    }
  })
})
