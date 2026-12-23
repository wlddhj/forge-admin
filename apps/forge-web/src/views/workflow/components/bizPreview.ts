import type { Component } from 'vue'
import { resolveBizPreviewPage } from '@/router/bizPreview'
import type { BizViewData } from '@/types/workflow'

/** 单据只有一个预览入口。业务详情自行加载数据，PDF 只读实例指定的文件。 */
export type BizPreview = { title?: string } & (
  | { kind: 'detail'; bizId: string; load: () => Promise<{ default: Component }> }
  | { kind: 'pdf'; attachmentId?: string }
)

/** 地址仅用于匹配已注册的组件或实例代理。禁止直接导航、拼接组件导入路径或向任意 URL 携带凭据。 */
export function buildBizPreview(data: BizViewData, instanceId: string): BizPreview | undefined {
  const { title, bizType, bizId, previewUrl } = data
  if (!data.available || !/^\d+$/.test(instanceId)) return
  if (previewUrl && bizType && bizId) {
    const load = resolveBizPreviewPage(previewUrl, bizType, bizId, instanceId)
    if (load) return { kind: 'detail', title, bizId, load }
  }

  if (!data.previewEnabled || (data.previewContentType && data.previewContentType !== 'application/pdf')) return
  const base = `/workflow/instance/${instanceId}`
  // 兼容只声明 previewEnabled 的旧 PDF 提供方。未知地址不回退到其他文件。
  if (!previewUrl || previewUrl === `${base}/biz-preview`) return { kind: 'pdf', title }
  const target = data.attachments?.find(item => /^\d+$/.test(String(item.id))
    && previewUrl === `${base}/biz-attachment/${item.id}`)
  if (target) return { kind: 'pdf', title, attachmentId: String(target.id) }
}
