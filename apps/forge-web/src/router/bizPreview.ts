import type { Component } from 'vue'
import type { RouteRecordRaw } from 'vue-router'

/** 只登记能以 preview 模式独立展示的业务详情正文，管理页布局、弹窗外壳和操作栏留在业务入口。 */
export interface PreviewPage {
  bizType: string
  path: string
  title: string
  load: () => Promise<{ default: Component }>
}

// 仅扫描业务模块主动声明的入口。登记文件只含元数据和导入函数，详情代码仍按需加载。
const pages = Object.values(import.meta.glob<PreviewPage>('/src/views/**/workflowPreview.ts', {
  eager: true,
  import: 'default'
}))

/** 预览链接可在已登录的管理端独立打开。页面固定只读，查询参数不能覆盖预览模式。 */
export const bizPreviewRoutes: RouteRecordRaw[] = pages.map(page => ({
  path: `${page.path}/:bizId(\\d+)/:instanceId(\\d+)`,
  component: page.load,
  props: route => ({ bizId: route.params.bizId, instanceId: route.params.instanceId, preview: true }),
  meta: { title: page.title, hidden: true }
}))

/** 抽屉和独立路由复用同一份登记。只接受当前业务、单据和实例完全匹配的站内地址。 */
export function resolveBizPreviewPage(url: string, bizType: string, bizId: string, instanceId: string) {
  if (!/^\d+$/.test(bizId) || !/^\d+$/.test(instanceId)) return
  return pages.find(page => page.bizType === bizType && url === `${page.path}/${bizId}/${instanceId}`)?.load
}
