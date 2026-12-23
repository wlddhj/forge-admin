import { request } from '@/utils/request'

/** 模型管理页快照。手动值为 null 表示尚未迁移或记录异常。 */
export interface BusinessAiSetting {
  manualEnabled: boolean | null
  deploymentEnabled: boolean
  hasConfiguredTextModel: boolean
  businessAiEnabled: boolean
  canEdit: boolean
}

const base = '/ai/business-entry'

/** 已登录业务用户只读最终标识，超时或旧版后端不弹错。 */
export async function getBusinessAiStatus(signal: AbortSignal) {
  const { data } = await request.get<{ businessAiEnabled: boolean }>(base + '/status', {
    silent: true, timeout: 4000, signal
  })
  return data?.businessAiEnabled === true
}

/** 仅模型查询用户可以查看开关未生效的原因。 */
export async function getBusinessAiSetting() {
  return (await request.get<BusinessAiSetting>(base + '/setting', { silent: true, timeout: 5000 })).data
}

/** 提交全平台变更，旧值过期时由调用方重新读取。 */
export async function saveBusinessAiSetting(expectedEnabled: boolean, manualEnabled: boolean) {
  return (await request.put<BusinessAiSetting>(base + '/setting', { expectedEnabled, manualEnabled })).data
}
