import type { BizViewAttachment, BizViewData, BizViewSection } from '@/types/workflow'

/** 同一实例的只读预览内容。正文由业务模块生成，与附件列表相互独立。 */
export interface BizPreview {
  title?: string
  sections: BizViewSection[]
  attachments: BizViewAttachment[]
  hasDocument: boolean
}

const imageTypes = new Set(['image/png', 'image/jpeg', 'image/gif', 'image/webp'])

/** 根据文件名筛选候选项。下载后还须校验响应类型，不能把 HTML、SVG 等直接放进同源 iframe。 */
function canPreviewAttachment(attachment: BizViewAttachment) {
  const extension = attachment.extension || attachment.name?.split('.').pop()
  return !!extension && /^\.?(pdf|png|jpe?g|gif|webp)$/i.test(extension)
}

/** 旧模块直接使用已有字段预览。没有任何可展示内容时隐藏入口，附件下载仍保留。 */
export function buildBizPreview(data: BizViewData): BizPreview | undefined {
  if (!data.available) return
  const sections: BizViewSection[] = []
  if (data.fields?.length) sections.push({ title: '基本信息', fields: data.fields })
  sections.push(...(data.detailSections || []).filter(section => section.fields?.length))
  const attachments = (data.attachments || []).filter(canPreviewAttachment)
  if (!sections.length && !attachments.length && !data.previewEnabled) return
  return { title: data.title, sections, attachments, hasDocument: !!data.previewEnabled }
}

/** 只有 PDF 可嵌入文档阅读器，常见位图用图片元素展示，其余内容仅允许下载。 */
export function previewFileKind(file: Blob) {
  if (!file.size) return
  const type = file.type.split(';')[0].trim().toLowerCase()
  if (type === 'application/pdf') return 'pdf'
  if (imageTypes.has(type)) return 'image'
}
