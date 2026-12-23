// 用户
export interface User {
  id: number
  username: string
  nickname: string
  phone: string
  email: string
  avatar: string
  deptId: number
  deptName: string
  positionIds: number[]
  positionNames: string[]
  accountType: number
  status: number
  lastLoginTime: string
  lastLoginIp: string
  /** 是否处于登录锁定状态（后端以 Redis 登录闸口为准） */
  locked?: boolean
  /** 账号锁定截止时间（毫秒时间戳） */
  lockTime?: string
  /** 连续登录失败次数 */
  passwordErrorCount?: number
  /** 锁定剩余秒数（未锁定为 0） */
  lockRemainSeconds?: number
  createTime: string
  roleIds: number[]
  roleNames: string[]
}

/** 用户分页和导出共用的筛选条件。 */
export interface UserQuery {
  /** 仅查询历史管理员（账户类型 1）。 */
  legacyOnly?: boolean
  pageNum: number
  pageSize: number
  username?: string
  nickname?: string
  phone?: string
  status?: number
  deptId?: number
}

// 用户请求
export interface UserRequest {
  id?: number
  username: string
  nickname: string
  password?: string
  phone?: string
  email?: string
  avatar?: string
  deptId?: number
  positionIds?: number[]
  /** 省略时保留原账户类型，普通用户表单不提交。 */
  accountType?: number
  status?: number
  roleIds?: number[]
}

// 角色
export interface Role {
  id: number
  roleName: string
  roleCode: string
  description: string
  isFixed: number
  status: number
  dataScope: string
  sortOrder: number
  deptIds?: number[]
  createTime: string
}

// 角色查询参数
export interface RoleQuery {
  pageNum: number
  pageSize: number
  roleName?: string
  roleCode?: string
  status?: number
}

// 角色请求
export interface RoleRequest {
  id?: number
  roleName: string
  roleCode: string
  description?: string
  isFixed?: number
  status?: number
  dataScope?: string
  deptIds?: number[]
  sortOrder?: number
}

// 数据权限范围枚举
export enum DataScope {
  ALL = '1',           // 全部数据权限
  CUSTOM = '2',        // 自定义数据权限
  DEPT = '3',          // 本部门数据权限
  DEPT_AND_CHILD = '4', // 本部门及以下数据权限
  SELF = '5'           // 仅本人数据权限
}

// 数据权限范围选项
export const DataScopeOptions = [
  { label: '全部数据权限', value: DataScope.ALL },
  { label: '自定义数据权限', value: DataScope.CUSTOM },
  { label: '本部门数据权限', value: DataScope.DEPT },
  { label: '本部门及以下数据权限', value: DataScope.DEPT_AND_CHILD },
  { label: '仅本人数据权限', value: DataScope.SELF }
]

/** 菜单管理列表和详情，旧缓存缺少新窗口开关时按当前窗口处理。 */
export interface Menu {
  id: number
  menuName: string
  parentId: number
  routePath: string
  componentPath: string
  redirectPath: string
  icon: string
  sortOrder: number
  menuType: number
  permission: string
  status: number
  visible: number
  isExternal: number
  /** 站内菜单 1 为新窗口，0 为当前窗口。HTTP(S) 外链始终新开。 */
  isNewWindow?: number
  isCached: number
  /** 归属插件编码（空=底座菜单） */
  pluginCode?: string | null
  /** 插件菜单节点键（插件菜单 diff 幂等键） */
  pluginMenuKey?: string | null
  createTime: string
}

/** 用户导航和菜单选择器使用的树节点。 */
export interface MenuTree extends Menu {
  children?: MenuTree[]
}

/** 新增或更新菜单，编辑时需携带原菜单 ID。 */
export interface MenuRequest {
  id?: number
  menuName: string
  parentId?: number
  routePath?: string
  componentPath?: string
  redirectPath?: string
  icon?: string
  sortOrder?: number
  menuType?: number
  permission?: string
  status?: number
  visible?: number
  isExternal?: number
  /** 仅站内菜单生效，1 为新窗口，0 为当前窗口。省略时新增默认 0，编辑保留原值。 */
  isNewWindow?: number
  isCached?: number
  pluginCode?: string | null
  pluginMenuKey?: string | null
}

// 部门
export interface Dept {
  id: number
  deptName: string
  parentId: number
  ancestors: string
  leader: string
  /** 负责人账号 ID，未关联时为空。 */
  leaderUserId?: number | null
  leaderName?: string | null
  leaderUsername?: string | null
  email: string
  phone: string
  status: number
  sortOrder: number
  createTime: string
}

// 部门树
export interface DeptTree extends Dept {
  children?: DeptTree[]
}

// 部门请求
export interface DeptRequest {
  id?: number
  deptName: string
  parentId?: number
  /** 明确传 null 清除负责人，编辑时省略则保留原值。 */
  leaderUserId?: number | null
  email?: string
  phone?: string
  status?: number
  sortOrder?: number
}

// 操作日志
export interface OperationLog {
  id: number
  title: string
  businessType: string
  requestMethod: string
  requestUrl: string
  operatorId: number
  operatorName: string
  deptName: string
  operateIp: string
  operateLocation: string
  requestParam: string
  jsonResult: string
  status: number
  errorMsg: string
  operateTime: string
  costTime: number
}

// 操作日志查询参数
export interface OperationLogQuery {
  pageNum: number
  pageSize: number
  title?: string
  operatorName?: string
  businessType?: string
  status?: number
  startTime?: string
  endTime?: string
}

// 字典类型
export interface DictType {
  id: number
  dictName: string
  dictType: string
  status: number
  isSystem: number
  remark: string
  createTime: string
  dataCount: number
}

// 字典数据
export interface DictData {
  id: number
  dictType: string
  dictLabel: string
  dictValue: string
  dictSort: number
  cssClass: string
  listClass: string
  status: number
  remark: string
  createTime: string
}

// 字典数据查询参数
export interface DictDataQuery {
  pageNum: number
  pageSize: number
  dictType?: string
  dictLabel?: string
  status?: number
}

// 岗位
export interface Position {
  id: number
  positionName: string
  positionCode: string
  /** 所属部门（选填；未绑定部门时后端不返回该键） */
  deptId?: number | null
  deptName?: string | null
  sortOrder: number
  status: number
  createTime: string
}

// 岗位查询参数
export interface PositionQuery {
  pageNum: number
  pageSize: number
  positionName?: string
  status?: number
  /** 所属部门（精确匹配，不含子部门） */
  deptId?: number
}

// 岗位请求
export interface PositionRequest {
  id?: number
  positionName: string
  positionCode: string
  deptId?: number
  sortOrder?: number
  status?: number
}

/** 系统配置列表项。 */
export interface Config {
  id: number
  configName: string
  configKey: string
  /** 业务 AI 入口仅返回手动开关的字符串值，参数异常时为空。 */
  configValue?: string | null
  configType: string
  configGroup: string
  isSystem: number
  remark: string
  createTime: string
}

// 系统配置查询参数
export interface ConfigQuery {
  pageNum: number
  pageSize: number
  configName?: string
  configKey?: string
  configGroup?: string
  status?: number
}

/** 系统配置新增、编辑请求。 */
export interface ConfigRequest {
  id?: number
  configName: string
  configKey: string
  /** 各类型均提交字符串，布尔值固定为 'true' 或 'false'。 */
  configValue?: string
  configType?: string
  configGroup?: string
  isSystem?: number
  remark?: string
}

// 附件
export interface Attachment {
  id: number
  fileName: string
  originalName: string
  filePath: string
  fileUrl: string
  fileSize: number
  fileType: string
  fileExtension: string
  storageType: string
  bizType: string
  bizId: number
  uploaderId: number
  uploaderName: string
  createTime: string
}

// 附件查询参数
export interface AttachmentQuery {
  pageNum: number
  pageSize: number
  fileName?: string
  fileType?: string
  storageType?: string
  uploaderName?: string
  startTime?: string
  endTime?: string
}

// 定时任务
export interface Job {
  id: number
  jobName: string
  jobGroup: string
  invokeTarget: string
  cronExpression: string
  status: number
  concurrent: number
  remark: string
  createTime: string
  nextValidTime?: string
}

// 定时任务查询参数
export interface JobQuery {
  pageNum: number
  pageSize: number
  jobName?: string
  jobGroup?: string
  status?: number
}

// 定时任务请求
export interface JobRequest {
  id?: number
  jobName: string
  jobGroup?: string
  invokeTarget: string
  cronExpression: string
  status?: number
  concurrent?: number
  remark?: string
}

// 任务执行日志
export interface JobLog {
  id: number
  jobId: number
  jobName: string
  jobGroup: string
  invokeTarget: string
  jobMessage: string
  status: number
  exceptionInfo: string
  startTime: string
  endTime: string
  duration: number
  createTime: string
}

// 任务日志查询参数
export interface JobLogQuery {
  pageNum: number
  pageSize: number
  jobId?: number
  jobName?: string
  status?: number
}

// 公告
export interface Notice {
  id: number
  noticeTitle: string
  noticeType: number
  noticeContent: string
  status: number
  isTop: number
  createTime: string
}

// 公告查询参数
export interface NoticeQuery {
  pageNum: number
  pageSize: number
  noticeTitle?: string
  noticeType?: number
  status?: number
}

// 公告请求
export interface NoticeRequest {
  id?: number
  noticeTitle: string
  noticeType: number
  noticeContent: string
  status?: number
  isTop?: number
}
