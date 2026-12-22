import type { MenuTree } from '@/types/system'

/** 只有完整的 HTTP(S) 地址才是外链，兼容旧菜单未维护 isExternal 的情况。 */
export function isExternalPath(path?: string): boolean {
  return !!path && /^https?:\/\//i.test(path)
}

/** 站内菜单支持绝对或相对路由，禁止将双斜杠开头的跨站地址当作站内路径。 */
export function isInternalMenuPath(path: string): boolean {
  return /^(?!\/\/)[\w/-]+$/.test(path)
}

/** 注册路由与各导航入口共用路径规则。绝对路径和外链直接使用，相对路径从父目录开始拼接。 */
export function joinPath(parent = '', path = ''): string {
  if (!path) return parent
  if (isExternalPath(path) || path.startsWith('/')) return path
  const base = (parent || '').replace(/^\/+|\/+$/g, '')
  return base ? `/${base}/${path}` : `/${path}`
}

/**
 * 判断菜单是否有可展示的导航入口。角色与套餐取交集后，目录可能只剩隐藏页面或按钮。
 * 只在展示时过滤，保留注册隐藏路由和回显权限所需的原始菜单树。
 */
export function isNavNode(menu: MenuTree): boolean {
  if (menu.menuType === 2 || menu.visible === 0 || menu.status === 0) return false
  // 菜单管理允许直接用外链作为一级入口，外链无需子页面。
  return menu.menuType !== 0 || isExternalPath(menu.routePath) || !!menu.children?.some(isNavNode)
}
