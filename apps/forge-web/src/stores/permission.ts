import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { RouteRecordRaw } from 'vue-router'
import type { MenuTree } from '@/types/system'
import { loadComponent, LAYOUT_COMPONENT } from '@/router/constants'
import { isExternalPath, joinPath } from '@/utils/navigationMenu'

export const usePermissionStore = defineStore('permission', () => {
  const routes = ref<RouteRecordRaw[]>([])
  const isRoutesLoaded = ref(false)

  /** 注册有权限的站内页面。新窗口重新加载应用时也必须能匹配同一条路由。 */
  const setRoutes = (menus: MenuTree[]) => {
    const childrenRoutes: RouteRecordRaw[] = []

    // 1. 添加首页路由
    childrenRoutes.push({
      path: '/dashboard',
      name: 'Dashboard',
      component: loadComponent('/views/dashboard/index', 'Dashboard'),
      meta: { title: '首页', icon: 'HomeFilled', affix: true }
    } as RouteRecordRaw)

    // 2. 添加个人中心路由
    childrenRoutes.push({
      path: '/profile',
      name: 'Profile',
      component: loadComponent('/views/profile/index', 'Profile'),
      meta: { title: '个人中心', icon: 'User', hidden: true }
    } as RouteRecordRaw)

    // 3. 添加隐藏路由（没有对应菜单的页面）
    // 模型设计器（FlowLong）
    childrenRoutes.push({
      path: '/workflow/model/designer',
      name: 'FlowLongModelDesigner',
      component: loadComponent('/views/workflow/model/FlowLongModelDesigner', 'FlowLongModelDesigner'),
      meta: { title: '流程设计', hidden: true }
    } as RouteRecordRaw)

    // 4. 递归提取所有有组件路径的菜单，生成平级路由
    const extractRoutes = (menus: MenuTree[], parentPath = '') => {
      for (const menu of menus) {
        if (menu.menuType === 2 || isExternalPath(menu.routePath)) continue
        const fullPath = joinPath(parentPath, menu.routePath)

        // 只处理有组件路径的菜单（排除 Layout 类型）
        if (menu.componentPath && menu.componentPath !== 'Layout' && menu.componentPath !== 'Layouts') {
          const route: RouteRecordRaw = {
            path: fullPath,
            name: `menu_${menu.id}`,
            meta: {
              title: menu.menuName,
              icon: menu.icon || '',
              hidden: menu.visible !== 1,
              menuId: menu.id,
              menuType: menu.menuType,
              isNewWindow: menu.isNewWindow,
              keepAlive: menu.isCached === 1
            },
            component: loadComponent(menu.componentPath, `menu_${menu.id}`)
          }

          if (import.meta.env.DEV) {
            console.log(`[路由] 添加路由: ${menu.menuName} -> ${fullPath}`)
          }

          // 检查路由是否已存在，避免重复
          const exists = childrenRoutes.some(r => r.path === route.path)
          if (!exists) {
            childrenRoutes.push(route)
          }
        }

        // 递归处理子菜单
        if (menu.children?.length) {
          extractRoutes(menu.children, fullPath)
        }
      }
    }

    extractRoutes(menus)

    // 4. 主布局路由
    routes.value = [
      {
        path: '/',
        component: LAYOUT_COMPONENT,
        redirect: '/dashboard',
        children: childrenRoutes
      }
    ]

    isRoutesLoaded.value = true

    // 5. 打印路由信息（开发调试用）
    if (import.meta.env.DEV) {
      console.log('[路由] 已加载路由:', childrenRoutes.map(r => ({ path: r.path, name: r.name })))
    }
  }

  // 重置路由
  const resetRoutes = () => {
    routes.value = []
    isRoutesLoaded.value = false
  }

  return {
    routes,
    isRoutesLoaded,
    setRoutes,
    resetRoutes
  }
})
