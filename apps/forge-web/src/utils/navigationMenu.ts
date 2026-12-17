import type { MenuTree } from '@/types/system'

/**
 * 判断菜单是否有可展示的导航入口。角色与套餐取交集后，目录可能只剩隐藏页面或按钮。
 * 只在展示时过滤，保留注册隐藏路由和回显权限所需的原始菜单树。
 */
export function isNavNode(menu: MenuTree): boolean {
  if (menu.menuType === 2 || menu.visible === 0 || menu.status === 0) return false
  // 菜单管理允许直接用外链作为一级入口，外链无需子页面。
  return menu.menuType !== 0 || /^https?:\/\//i.test(menu.routePath) || !!menu.children?.some(isNavNode)
}
