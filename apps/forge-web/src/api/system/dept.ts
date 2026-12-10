import { request } from '@/utils/request'

/** 当前租户的启用账号，可作为部门负责人。 */
export interface DeptLeaderOption {
  id: number
  username: string
  nickname: string | null
}

/** 获取新增或编辑部门时的负责人单选项。 */
export function listDeptLeaderOptions() {
  return request.get<DeptLeaderOption[]>('/system/dept/leader-options').then(res => res.data)
}

/** 附带原 Excel 行号（从 1 开始）的部门导入错误。 */
export interface DeptImportRowError {
  rowNumber: number
  field: string
  message: string
}

/** 部门导入批次结果，预校验或校验失败时 createdCount 为 0。 */
export interface DeptImportResult {
  tenantId: number | string
  totalRows: number
  validRows: number
  createdCount: number
  errors: DeptImportRowError[]
}

/** 下载部门导入模板，第一张表用于填写，第二张表展示示例。 */
export function downloadDeptImportTemplate() {
  return request.getBlob('/system/dept/import-template')
}

/** 校验 .xlsx 工作簿并返回当前操作租户及原始行错误，不写入部门。 */
export function validateDeptImport(file: File) {
  const data = new FormData()
  data.append('file', file)
  return request.post<DeptImportResult>('/system/dept/import/validate', data).then(res => res.data)
}

/** 重验此前选中的文件，在校验租户与操作租户一致且全批通过后新增部门。 */
export function importDepartments(file: File, expectedTenantId: DeptImportResult['tenantId']) {
  const data = new FormData()
  data.append('file', file)
  data.append('expectedTenantId', String(expectedTenantId))
  return request.post<DeptImportResult>('/system/dept/import', data).then(res => res.data)
}
