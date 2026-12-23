// 当前 ES2020 类型声明只接受 number 和 bigint，Intl 也能直接格式化十进制字符串。
// 保留后端 BigDecimal 原文，避免大额数值先转 Number 再格式化时丢失分位。
const formatDecimal = new Intl.NumberFormat('zh-CN', {
  minimumFractionDigits: 2,
  maximumFractionDigits: 2
}).format as (value: number | string) => string

/** 以元为单位显示人民币金额，含千分位和两位小数。空值或无效输入显示占位符，零金额正常展示。 */
export function formatCny(value: string | number | null | undefined): string {
  if (value == null) return '-'
  if (typeof value === 'string') {
    value = value.trim()
    if (!/^[+-]?\d+(?:\.\d+)?$/.test(value)) return '-'
  } else if (!Number.isFinite(value)) {
    return '-'
  }
  return `¥ ${formatDecimal(value)}`
}
