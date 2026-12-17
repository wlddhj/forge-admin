import type { BudgetRow, CostCall, Dimension } from '@/api/ai/cost'

/** 不舍弃千分单价带来的微小金额。没有价格的调用独立标记。 */
export function money(value: number | null | undefined) {
  return value == null ? '—' : '¥' + Number(value).toLocaleString('zh-CN', {
    minimumFractionDigits: 2, maximumFractionDigits: 9
  })
}

/** 预留后可用的额度用于比较阈值，进度条最大显示 100%，文字保留实际占比。 */
export function percent(row: BudgetRow) {
  return row.amount ? Math.round((Number(row.spent) + Number(row.reserved)) * 1000 / row.amount) / 10 : 0
}

/** 默认月份与后端账期保持一致，不随浏览器时区切换。 */
export function currentMonth(now = new Date()) {
  const parts = new Intl.DateTimeFormat('en', { timeZone: 'Asia/Shanghai', year: 'numeric', month: '2-digit' }).formatToParts(now)
  return parts.find(p => p.type === 'year')!.value + '-' + parts.find(p => p.type === 'month')!.value + '-01'
}

export function priced(row: Pick<CostCall, 'inputPrice' | 'outputPrice'>) {
  return Number(row.inputPrice) > 0 && Number(row.outputPrice) > 0
}

/** 仅在未核对的已发出请求上提示缺单价，已释放的预留没有欠费。 */
export function unpriced(row: CostCall) {
  return !priced(row) && ['SENT', 'PENDING'].includes(row.state)
}

/** 精确匹配单一维度。系统任务可按执行人 0 搜索，技能允许完整版本引用。 */
export function validDimension(field: Dimension, value: string) {
  if (!value) return true
  if (field === 'skill') return !value.includes('|') && value.length <= 160
  if (field === 'userId' && value === '0') return true
  return /^[1-9]\d{0,18}$/.test(value) && BigInt(value) <= 9223372036854775807n
}

/** 拒绝空白、指数、超精度或负金额，传给后端的金额保留原始小数。 */
export function validCharge(value: string) {
  return /^(0|[1-9]\d{0,14})(\.\d{1,9})?$/.test(value)
}
