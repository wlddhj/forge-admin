import type { MenuTree } from '@/types/system'

/**
 * 只在当前用户可通过新中心访问相同来源时折叠旧导航。保留节点和路由，兼容收藏和应用中心预选。
 * 不修改服务端菜单树、角色与套餐。未升级、未授权或自定义的菜单保持原显示方式。
 */
export function automationMenus(tree: MenuTree[], permissions: string[]): MenuTree[] {
  if (!permissions.includes('ai:automation:query')) return tree
  return tree.map(node => {
    if (!node.children?.length) return node
    if (node.routePath !== '/ai/automation') return { ...node, children: automationMenus(node.children, permissions) }
    const center = node.children.some(item => item.visible === 1 && item.permission === 'ai:automation:query'
      && item.routePath === '/ai/automation-center' && item.componentPath === '/views/ai/automation-center/index')
    if (!center) return node
    const children = node.children.map(item => {
      const job = item.routePath === '/ai/agent/job' && item.componentPath === '/views/ai/agent/job/index'
        && item.permission === 'ai:agent:job:list' && permissions.includes('ai:agent:query')
      const bot = item.routePath === '/ai/bot' && item.componentPath === '/views/ai/bot/index'
        && item.permission === 'ai:bot:query'
      return (job || bot) && permissions.includes(item.permission) ? { ...item, visible: 0 } : item
    })
    return { ...node, children }
  })
}
