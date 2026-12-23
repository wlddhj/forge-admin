import type { BizViewField } from '@/types/workflow'
import { formatCny } from '@/utils/amountFormat'
import { formatDate, formatDateTime } from '@/utils/dateFormat'

/** 审批办理、详情与打印共用。只按明确声明的格式转换，未识别的格式保留原文。 */
export function formatBizViewField(field: BizViewField): string {
  if (field.format === 'CNY') return formatCny(field.value)
  if (field.format === 'DATE') return formatDate(field.value)
  if (field.format === 'DATETIME') return formatDateTime(Number(field.value), true)
  if (field.format === 'INTEGER') return field.value != null && /^-?\d+$/.test(field.value) ? field.value : '-'
  return field.value ?? '-'
}
