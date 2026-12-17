import { request } from '@/utils/request'

/** 可用应用的展示投影。key 由来源类型和稳定标识组成，不能直接作为路径使用。 */
export interface ApplicationEntry {
  key: string
  category: string
  name: string
  description: string | null
}

/** 收藏按加入顺序排列，最近使用最多六项。两者都只引用当前 entries 中的 key。 */
export interface ApplicationDirectory {
  entries: ApplicationEntry[]
  favorites: string[]
  recent: string[]
}

const base = '/ai/application'

/** 身份和操作租户由服务端确定，目录和个人偏好共享同一授权范围。 */
export const applicationApi = {
  /** 读取当前可用目录。调用方负责显示加载失败或失效提示。 */
  list: () => request.get<ApplicationDirectory>(base + '/list', { silent: true }).then(r => r.data),
  /** 设置当前账号的应用收藏，重复设置不会重排。 */
  favorite: (key: string, favorite: boolean) => request.put(base + '/favorite', { key, favorite }, { silent: true }),
  /** 目标页确认已打开后登记，不创建会话、待办或任务。 */
  visit: (key: string) => request.post(base + '/visit', { key }, { silent: true })
}
