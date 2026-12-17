import { describe, expect, it } from 'vitest'
import { currentMonth, money, percent, unpriced, validCharge, validDimension } from '../cost'
import type { CostCall, BudgetRow } from '@/api/ai/cost'

describe('成本与预算', () => {
  it('按上海自然月切换，保留最小单价和零费用的区别', () => {
    expect(currentMonth(new Date('2026-12-31T16:00:00Z'))).toBe('2027-01-01')
    expect(money(null)).toBe('—')
    expect(money(0)).toBe('¥0.00')
    expect(money(0.000000001)).toBe('¥0.000000001')
  })

  it('预留参与占用，核对后的未定价单不再提醒', () => {
    expect(percent({ spent: 8, reserved: 3, amount: 10 } as BudgetRow)).toBe(110)
    expect(unpriced({ state: 'PENDING', inputPrice: 0, outputPrice: 1 } as CostCall)).toBe(true)
    expect(unpriced({ state: 'ADJUSTED', inputPrice: 0, outputPrice: 1 } as CostCall)).toBe(false)
  })

  it('拒绝不合法的编号和金额，允许系统身份及精确技能版本', () => {
    expect(validDimension('userId', '0')).toBe(true)
    expect(validDimension('runId', '0')).toBe(false)
    expect(validDimension('batchId', '9223372036854775808')).toBe(false)
    expect(validDimension('skill', 'tenant:summary@3')).toBe(true)
    expect(validDimension('skill', 'a|b')).toBe(false)
    for (const value of ['0', '2.000000001', '0.000000001']) expect(validCharge(value)).toBe(true)
    for (const value of ['', '-1', '1e-9', '0.1234567891']) expect(validCharge(value)).toBe(false)
  })
})
