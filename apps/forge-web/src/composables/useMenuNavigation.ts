import { ref } from 'vue'
import { useRouter } from 'vue-router'
import type { MenuInstance } from 'element-plus'
import { isExternalPath, isInternalMenuPath } from '@/utils/navigationMenu'

/** 导航目标使用完整路径。开关跟随被点击的菜单，同一路由的不同入口可以独立设置。 */
export interface MenuTarget {
  fullPath: string
  /** 站内菜单为 1 时新开，缺省在当前窗口打开。 */
  isNewWindow?: number
}

/** 统一处理菜单和首页收藏的点击。使用 el-menu 的布局绑定 menuRef，以便新开时保持原页高亮。 */
export function useMenuNavigation() {
  const router = useRouter()
  const menuRef = ref<MenuInstance>()

  function navigate({ fullPath, isNewWindow }: MenuTarget) {
    const external = isExternalPath(fullPath)
    if (external || isNewWindow === 1) {
      // 旧缓存或手工录入的站内地址也需校验，解析后保留应用的部署前缀。
      if (!external && !isInternalMenuPath(fullPath)) return
      const href = external ? fullPath : router.resolve(fullPath).href
      window.open(href, '_blank', 'noopener')
      menuRef.value?.updateActiveIndex(router.currentRoute.value.path)
    } else if (fullPath && fullPath !== router.currentRoute.value.path) {
      router.push(fullPath)
    }
  }

  return { menuRef, navigate }
}
