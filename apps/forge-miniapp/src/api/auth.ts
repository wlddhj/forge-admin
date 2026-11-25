import { TENANT_CODE } from '@/config'
import { request } from './request'

export const authApi = {
  wxLogin: (code: string) =>
    request<{ accessToken: string; refreshToken: string; userInfo: any }>({
      url: '/auth/wx-login',
      method: 'POST',
      data: { tenantCode: TENANT_CODE, code }
    }),

  logout: () =>
    request<void>({
      url: '/auth/logout',
      method: 'POST',
      header: { 'X-Refresh-Token': uni.getStorageSync('refreshToken') || '' }
    })
}