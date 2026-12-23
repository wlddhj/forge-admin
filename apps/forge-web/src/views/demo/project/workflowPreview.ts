import type { PreviewPage } from '@/router/bizPreview'

/** 立项单据只登记业务详情正文，列表、提交表单和操作栏不会进入工作流预览。 */
export default {
  bizType: 'project',
  path: '/demo/project/preview',
  title: '立项详情',
  load: () => import('./components/ProjectDetail.vue')
} satisfies PreviewPage
