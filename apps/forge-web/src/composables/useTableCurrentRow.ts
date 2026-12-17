import { shallowRef, watch, type Ref } from 'vue'
import type { VxeTableInstance } from 'vxe-table'

/**
 * 维护管理列表的当前行，供单条操作和移动端底栏使用。批量勾选由页面按业务范围单独管理。
 * @param tableRef 当前列表的 vxe-table 实例，挂载前可为空
 * @param isMobile 当前响应式布局。跨端切换时清除旧行，避免底栏误操作桌面选中的记录
 * @returns 绑定 current-change 的处理函数、当前行，以及重查列表和收起底栏时使用的清理方法
 */
export function useTableCurrentRow<T>(
  tableRef: Readonly<Ref<Pick<VxeTableInstance, 'clearCurrentRow'> | null | undefined>>,
  isMobile: Readonly<Ref<boolean>>
) {
  const selectedRow = shallowRef<T | null>(null)

  function handleCurrentChange({ row }: { row: T | null }) {
    selectedRow.value = row
  }

  function clearCurrentRow() {
    selectedRow.value = null
    tableRef.value?.clearCurrentRow()
  }

  // 行内按钮直接操作传入的 row，打开弹窗时保留桌面端已有的当前行。
  function closeMobileActions() {
    if (isMobile.value) clearCurrentRow()
  }

  watch(isMobile, clearCurrentRow)
  return { selectedRow, handleCurrentChange, clearCurrentRow, closeMobileActions }
}
