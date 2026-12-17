import { effectScope, nextTick, ref, shallowRef } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import { useTableCurrentRow } from '../useTableCurrentRow'

describe('管理表格当前行', () => {
  it('桌面操作保留当前行，刷新、切换布局和收起手机底栏只清除当前行', async () => {
    const scope = effectScope()
    const table = { clearCurrentRow: vi.fn(), clearCheckboxRow: vi.fn() }
    const isMobile = ref(false)
    const selection = scope.run(() => useTableCurrentRow<{ id: number }>(shallowRef(table), isMobile))!
    try {
      const a = { id: 1 }
      selection.handleCurrentChange({ row: a })
      selection.closeMobileActions()
      expect(selection.selectedRow.value).toBe(a)
      expect(table.clearCurrentRow).not.toHaveBeenCalled()

      selection.clearCurrentRow()
      expect(selection.selectedRow.value).toBeNull()
      selection.handleCurrentChange({ row: a })
      isMobile.value = true
      await nextTick()
      expect(selection.selectedRow.value).toBeNull()

      selection.handleCurrentChange({ row: a })
      selection.closeMobileActions()
      expect(selection.selectedRow.value).toBeNull()
      expect(table.clearCurrentRow).toHaveBeenCalledTimes(3)
      expect(table.clearCheckboxRow).not.toHaveBeenCalled()
    } finally {
      scope.stop()
    }
  })
})
