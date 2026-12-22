import { request, PageResult } from '@/utils/request'
import type { DictType } from '@/types/system'
import type { AxiosRequestConfig } from 'axios'
import type {
  User, UserQuery, UserRequest,
  Role, RoleQuery, RoleRequest,
  Menu, MenuTree, MenuRequest,
  Dept, DeptTree, DeptRequest,
  OperationLog, OperationLogQuery,
  DictData, DictDataQuery, Config, ConfigQuery, ConfigRequest,
  Position, PositionQuery, PositionRequest,
  Attachment, AttachmentQuery,
  Job, JobQuery, JobRequest,
  JobLog, JobLogQuery
} from '@/types/system'

// ==================== 用户管理 ====================

export function getUserList(params: UserQuery) {
  return request.get<PageResult<User>>('/system/user/list', { params }).then(res => res.data)
}

export function getUser(id: number) {
  return request.get<User>(`/system/user/${id}`).then(res => res.data)
}

export interface UserSimple {
  id: number
  nickname: string
}

export function getAllUsersSimple() {
  return request.get<UserSimple[]>('/system/user/simple-list').then(res => res.data)
}

export function addUser(data: UserRequest) {
  return request.post('/system/user', data)
}

export function updateUser(data: UserRequest) {
  return request.put('/system/user', data)
}

export function deleteUser(ids: number[]) {
  return request.delete(`/system/user/${ids.join(',')}`)
}

export function updateUserStatus(id: number, status: number) {
  return request.put(`/system/user/${id}/status`, null, { params: { status } })
}

export function resetPassword(id: number) {
  return request.put(`/system/user/${id}/reset-password`)
}

export function unlockUser(id: number) {
  return request.put(`/system/user/${id}/unlock`)
}

export function getUserRoles(id: number) {
  return request.get<number[]>(`/system/user/${id}/roles`).then(res => res.data)
}

export function assignUserRoles(id: number, roleIds: number[]) {
  return request.put(`/system/user/${id}/roles`, roleIds)
}

export function batchAssignUserRoles(userIds: number[], roleIds: number[]) {
  return request.put('/system/user/batch-assign-roles', { userIds, roleIds })
}

// ==================== 企业IM绑定（审批消息推送企微/钉钉） ====================

export interface CorpBinding {
  userId: number
  weworkUserid: string | null
  dingtalkUserid: string | null
  /** 既有钉钉扫码绑定是否含 unionId（存在则推送时自动转换为 userid） */
  dingtalkUnionIdPresent: boolean
}

export interface CorpBindingRequest {
  /** 企业微信 userid（空=解绑） */
  weworkUserid?: string
  /** 钉钉 userid（空=解绑） */
  dingtalkUserid?: string
}

export function getUserCorpBinding(id: number) {
  return request.get<CorpBinding>(`/system/user/${id}/corp-binding`).then(res => res.data)
}

export function saveUserCorpBinding(id: number, data: CorpBindingRequest) {
  return request.put(`/system/user/${id}/corp-binding`, data)
}

export function exportUsers(params: UserQuery) {
  return request.getBlob('/system/user/export', { params, responseType: 'blob' }).then(res => {
    const blob = new Blob([res], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = '用户列表.xlsx'
    link.click()
    URL.revokeObjectURL(link.href)
  })
}

export function downloadImportTemplate() {
  return request.getBlob('/system/user/import-template', { responseType: 'blob' }).then(res => {
    const blob = new Blob([res], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = '用户导入模板.xlsx'
    link.click()
    URL.revokeObjectURL(link.href)
  })
}

export interface UserImportResult {
  createUsernames: string[]
  updateUsernames: string[]
  failureUsernames: Record<string, string>
}

export function importUsers(file: File, updateSupport: boolean = false) {
  const formData = new FormData()
  formData.append('file', file)
  formData.append('updateSupport', String(updateSupport))
  return request.post<UserImportResult>('/system/user/import', formData, {
    headers: { 'Content-Type': 'multipart/form-data' }
  }).then(res => res.data)
}

// ==================== 角色管理 ====================

export function getRoleList(params: RoleQuery) {
  return request.get<PageResult<Role>>('/system/role/list', { params }).then(res => res.data)
}

export function getAllRoles() {
  return request.get<Role[]>('/system/role/all').then(res => res.data)
}

export function getRole(id: number) {
  return request.get<Role>(`/system/role/${id}`).then(res => res.data)
}

export function addRole(data: RoleRequest) {
  return request.post('/system/role', data)
}

export function updateRole(data: RoleRequest) {
  return request.put('/system/role', data)
}

export function deleteRole(ids: number[]) {
  return request.delete(`/system/role/${ids.join(',')}`)
}

export function updateRoleStatus(id: number, status: number) {
  return request.put(`/system/role/${id}/status`, null, { params: { status } })
}

/** 获取角色已分配的菜单和按钮 ID，旧数据可能缺少半选目录。 */
export function getRoleMenus(id: number) {
  return request.get<number[]>(`/system/role/${id}/menus`).then(res => res.data)
}

/** 全量替换角色的菜单授权，调用方需合并半选的纯目录 ID。 */
export function assignRoleMenus(id: number, menuIds: number[]) {
  return request.put(`/system/role/${id}/menus`, menuIds)
}

export function getRoleUserIds(id: number) {
  return request.get<number[]>(`/system/role/${id}/user-ids`).then(res => res.data)
}

export function assignRoleUsers(id: number, userIds: number[]) {
  return request.put(`/system/role/${id}/users`, userIds)
}

export function exportRoles(params: RoleQuery) {
  return request.getBlob('/system/role/export', { params, responseType: 'blob' }).then(res => {
    const blob = new Blob([res], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = '角色列表.xlsx'
    link.click()
    URL.revokeObjectURL(link.href)
  })
}

// ==================== 菜单管理 ====================

/** 按名称和状态查询平铺菜单，包含列表和编辑表单所需的打开方式。 */
export function getMenuList(params?: { menuName?: string; status?: number }) {
  return request.get<Menu[]>('/system/menu/list', { params }).then(res => res.data)
}

/** 获取可选的上级菜单和授权节点。 */
export function getMenuTree() {
  return request.get<MenuTree[]>('/system/menu/tree').then(res => res.data)
}

/** 查询指定菜单的完整配置。 */
export function getMenu(id: number) {
  return request.get<Menu>(`/system/menu/${id}`).then(res => res.data)
}

/** 新增菜单，未指定打开方式的站内菜单在当前窗口打开。 */
export function addMenu(data: MenuRequest) {
  return request.post('/system/menu', data)
}

/** 编辑已有菜单，data.id 为菜单 ID，显式传 isNewWindow 为 0 可关闭新窗口。 */
export function updateMenu(data: MenuRequest) {
  return request.put('/system/menu', data)
}

export function deleteMenu(id: number) {
  return request.delete(`/system/menu/${id}`)
}

export function refreshMenuCache() {
  return request.delete('/system/menu/cache')
}

// ==================== 部门管理 ====================

export function getDeptList(params?: { deptName?: string; status?: number }) {
  return request.get<Dept[]>('/system/dept/list', { params }).then(res => res.data)
}

export function getDeptTree() {
  return request.get<DeptTree[]>('/system/dept/tree').then(res => res.data)
}

export function getDept(id: number) {
  return request.get<Dept>(`/system/dept/${id}`).then(res => res.data)
}

export function addDept(data: DeptRequest) {
  return request.post('/system/dept', data)
}

export function updateDept(data: DeptRequest) {
  return request.put('/system/dept', data)
}

export function deleteDept(id: number) {
  return request.delete(`/system/dept/${id}`)
}

// ==================== 操作日志 ====================

export function getOperationLogList(params: OperationLogQuery) {
  return request.get<PageResult<OperationLog>>('/system/operation-log/list', { params }).then(res => res.data)
}

export function getOperationLog(id: number) {
  return request.get<OperationLog>(`/system/operation-log/${id}`).then(res => res.data)
}

export function clearOperationLogs() {
  return request.delete('/system/operation-log/clear')
}

export function exportOperationLogs(params: OperationLogQuery) {
  return request.getBlob('/system/operation-log/export', { params, responseType: 'blob' }).then(res => {
    const blob = new Blob([res], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = '操作日志.xlsx'
    link.click()
    URL.revokeObjectURL(link.href)
  })
}

// ==================== 字典管理 ====================

export function getDictTypeList(params: { dictName?: string; dictType?: string; status?: number; pageNum: number; pageSize: number }) {
  return request.get<PageResult<DictType>>('/system/dict-type/list', { params }).then(res => res.data)
}

export function getAllDictTypes() {
  return request.get<DictType[]>('/system/dict-type/all').then(res => res.data)
}

export function getDictType(id: number) {
  return request.get<DictType>(`/system/dict-type/${id}`).then(res => res.data)
}

export function addDictType(data: { dictName: string; dictType: string; status?: number; remark?: string }) {
  return request.post('/system/dict-type', data)
}

export function updateDictType(data: { id: number; dictName: string; dictType: string; status?: number; remark?: string }) {
  return request.put('/system/dict-type', data)
}

export function deleteDictType(ids: number[]) {
  return request.delete(`/system/dict-type/${ids.join(',')}`)
}

export function refreshDictCache() {
  return request.delete('/system/dict-type/cache')
}

export function getDictDataByType(dictType: string) {
  return request.get<DictData[]>(`/system/dict-data/type/${dictType}`).then(res => res.data)
}

export function getDictDataList(params: DictDataQuery) {
  return request.get<PageResult<DictData>>('/system/dict-data/list', { params }).then(res => res.data)
}

export function addDictData(data: { dictType: string; dictLabel: string; dictValue: string; dictSort?: number; status?: number; remark?: string }) {
  return request.post('/system/dict-data', data)
}

export function updateDictData(data: { id: number; dictType: string; dictLabel: string; dictValue: string; dictSort?: number; status?: number; remark?: string }) {
  return request.put('/system/dict-data', data)
}

export function deleteDictData(ids: number[]) {
  return request.delete(`/system/dict-data/${ids.join(',')}`)
}

export interface DictDataBatchSaveRequest {
  dictType: string
  dataList: Array<Partial<DictData>>
}

export function batchSaveDictData(data: DictDataBatchSaveRequest) {
  return request.post('/system/dict-data/batch-save', data)
}

// ==================== 系统配置 ====================

export function getConfigList(params: ConfigQuery) {
  return request.get<PageResult<Config>>('/system/config/list', { params }).then(res => res.data)
}

export function getConfigGroups() {
  return request.get<string[]>('/system/config/groups').then(res => res.data)
}

export function getConfigByKey(key: string) {
  return request.get<string>(`/system/config/key/${key}`).then(res => res.data)
}

export function addConfig(data: ConfigRequest) {
  return request.post('/system/config', data)
}

export function updateConfig(data: ConfigRequest) {
  return request.put('/system/config', data)
}

export function deleteConfig(ids: number[]) {
  return request.delete(`/system/config/${ids.join(',')}`)
}

// ==================== 岗位管理 ====================

export function getPositionList(params: PositionQuery) {
  return request.get<PageResult<Position>>('/system/position/list', { params }).then(res => res.data)
}

export function getAllPositions() {
  return request.get<Position[]>('/system/position/all').then(res => res.data)
}

export function getPosition(id: number) {
  return request.get<Position>(`/system/position/${id}`).then(res => res.data)
}

export function addPosition(data: PositionRequest) {
  return request.post('/system/position', data)
}

export function updatePosition(data: PositionRequest) {
  return request.put('/system/position', data)
}

export function deletePosition(ids: number[]) {
  return request.delete(`/system/position/${ids.join(',')}`)
}

export function updatePositionStatus(id: number, status: number) {
  return request.put(`/system/position/${id}/status`, null, { params: { status } })
}

// ==================== 附件管理 ====================

export function getAttachmentList(params: AttachmentQuery) {
  return request.get<PageResult<Attachment>>('/system/attachment/list', { params }).then(res => res.data)
}

export function getAttachment(id: number, config?: AxiosRequestConfig & { silent?: boolean }) {
  return request.get<Attachment>(`/system/attachment/${id}`, config).then(res => res.data)
}

export function getAttachmentListByBiz(bizType: string, bizId: number) {
  return request.get<Attachment[]>('/system/attachment/list-by-biz', { params: { bizType, bizId } }).then(res => res.data)
}

export function uploadAttachment(
  file: File | Blob,
  bizType?: string,
  bizId?: number,
  onProgress?: (percent: number) => void
) {
  const formData = new FormData()
  formData.append('file', file)
  if (bizType) formData.append('bizType', bizType)
  if (bizId !== undefined && bizId !== null) formData.append('bizId', String(bizId))
  return request
    .post<Attachment>('/system/attachment/upload', formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      onUploadProgress: (e) => {
        if (onProgress && e.total) onProgress(Math.round((e.loaded / e.total) * 100))
      }
    })
    .then(res => res.data)
}

export function deleteAttachment(ids: number[]) {
  return request.delete(`/system/attachment/${ids.join(',')}`)
}

/** 下载经业务授权的附件内容 */
export function downloadAttachmentById(id: number | string) {
  return request.getBlob(`/system/attachment/${id}/download`)
}

/** 上传头像（登录即可，走专用端点并落附件表） */
export function uploadAvatarFile(file: File) {
  const formData = new FormData()
  formData.append('file', file)
  return request
    .post<Attachment>('/system/attachment/avatar', formData, {
      headers: { 'Content-Type': 'multipart/form-data' }
    })
    .then(res => res.data)
}

// ==================== Dashboard ====================

export function getDashboardStats() {
  return request.get<DashboardStats>('/system/dashboard/stats').then(res => res.data)
}

export interface DashboardStats {
  userCount: number
  roleCount: number
  menuCount: number
  logCount: number
  deptCount: number
  positionCount: number
  dictCount: number
  configCount: number
}

// ==================== 登录日志 ====================

export interface LoginLog {
  id: number
  username: string
  loginIp: string
  loginLocation: string
  browser: string
  os: string
  status: number
  msg: string
  loginTime: string
}

export interface LoginLogQuery {
  pageNum: number
  pageSize: number
  username?: string
  loginIp?: string
  status?: number
  startTime?: string
  endTime?: string
}

export function getLoginLogList(params: LoginLogQuery) {
  return request.get<PageResult<LoginLog>>('/system/login-log/list', { params }).then(res => res.data)
}

export function clearLoginLogs() {
  return request.delete('/system/login-log/clear')
}

export function exportLoginLogs(params: LoginLogQuery) {
  return request.getBlob('/system/login-log/export', { params, responseType: 'blob' }).then(res => {
    const blob = new Blob([res], { type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet' })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(blob)
    link.download = '登录日志.xlsx'
    link.click()
    URL.revokeObjectURL(link.href)
  })
}

// ==================== 在线用户 ====================

export interface OnlineUser {
  tokenId: string
  userId: number
  username: string
  nickname: string
  loginIp: string
  loginLocation: string
  browser: string
  os: string
  loginTime: number
  lastActiveTime: number
  ttl: number
  status: 'online' | 'idle'
}

export function getOnlineUsers() {
  return request.get<OnlineUser[]>('/system/online-user/list').then(res => res.data)
}

export function forceLogout(tokenId: string) {
  return request.delete(`/system/online-user/${tokenId}`)
}

// ==================== 定时任务 ====================

export function getJobList(params: JobQuery) {
  return request.get<PageResult<Job>>('/system/job/list', { params }).then(res => res.data)
}

export function getJob(id: number) {
  return request.get<Job>(`/system/job/${id}`).then(res => res.data)
}

export function addJob(data: JobRequest) {
  return request.post('/system/job', data)
}

export function updateJob(data: JobRequest) {
  return request.put('/system/job', data)
}

export function deleteJob(ids: number[]) {
  return request.delete(`/system/job/${ids.join(',')}`)
}

export function changeJobStatus(id: number, status: number) {
  return request.put(`/system/job/${id}/status`, null, { params: { status } })
}

export function runJobOnce(id: number) {
  return request.post(`/system/job/${id}/run`)
}

// ==================== 任务日志 ====================

export function getJobLogList(params: JobLogQuery) {
  return request.get<PageResult<JobLog>>('/system/job-log/list', { params }).then(res => res.data)
}

export function getJobLog(id: number) {
  return request.get<JobLog>(`/system/job-log/${id}`).then(res => res.data)
}

export function clearJobLogs(jobId?: number) {
  return request.delete('/system/job-log/clear', { params: { jobId } })
}

// ==================== 通知公告 ====================

export interface Notice {
  id: number
  noticeTitle: string
  noticeType: number
  noticeContent: string
  status: number
  createByName: string
  createTime: string
  updateTime: string
  remark: string
  attachments?: Attachment[]
}

export interface NoticeQuery {
  pageNum: number
  pageSize: number
  noticeTitle?: string
  noticeType?: number
  status?: number
}

export interface NoticeRequest {
  id?: number
  noticeTitle: string
  noticeType: number
  noticeContent: string
  status?: number
  remark?: string
  attachmentIds?: number[]
}

export function getNoticeList(params: NoticeQuery) {
  return request.get<PageResult<Notice>>('/system/notice/list', { params }).then(res => res.data)
}

export function getLatestNotices(limit?: number) {
  return request.get<Notice[]>('/system/notice/latest', { params: { limit } }).then(res => res.data)
}

export function getNotice(id: number) {
  return request.get<Notice>(`/system/notice/${id}`).then(res => res.data)
}

export function addNotice(data: NoticeRequest) {
  return request.post('/system/notice', data)
}

export function updateNotice(data: NoticeRequest) {
  return request.put('/system/notice', data)
}

export function deleteNotice(ids: number[]) {
  return request.delete(`/system/notice/${ids.join(',')}`)
}

// ==================== 序列号生成器 ====================

export interface KeySequence {
  id: number
  keyCategory: string
  keyPrefix: string
  dateRule: string
  maxValue: number
  seqLength: number
  lastDateVal: string
  remark: string
  createTime: string
  updateTime: string
}

export interface KeySequenceQuery {
  pageNum: number
  pageSize: number
  keyCategory?: string
}

export interface KeySequenceRequest {
  id?: number
  keyCategory: string
  keyPrefix: string
  dateRule: string
  seqLength: number
  remark: string
}

export function getKeySequenceList(params: KeySequenceQuery) {
  return request.get<PageResult<KeySequence>>('/system/key-sequence/list', { params }).then(res => res.data)
}

export function getKeySequence(id: number) {
  return request.get<KeySequence>(`/system/key-sequence/${id}`).then(res => res.data)
}

export function addKeySequence(data: KeySequenceRequest) {
  return request.post('/system/key-sequence', data)
}

export function updateKeySequence(data: KeySequenceRequest) {
  return request.put('/system/key-sequence', data)
}

export function deleteKeySequence(ids: number[]) {
  return request.delete(`/system/key-sequence/${ids.join(',')}`)
}

export async function saveAttachmentById(id: number | string, name: string) {
  const blob = await downloadAttachmentById(id)
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = name
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
