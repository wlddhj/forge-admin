import { flushPromises, mount } from '@vue/test-utils'
import { reactive, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import TenantSwitcher from '../TenantSwitcher.vue'

const api = vi.hoisted(() => ({ get: vi.fn() }))
const enabled = ref(false)
const userStore = reactive({
  tenantId: 1,
  userInfo: { userId: 10, accountType: 0, roles: ['TENANT_ADMIN'], permissions: ['system:tenant:list'] }
})

vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('@/composables/useTenantConfig', () => ({ useTenantConfig: () => ({ enabled }) }))
vi.mock('@/utils/request', () => ({ default: api }))

describe('平台租户切换器', () => {
  it('身份和权限码同时满足时才查询租户，撤权后拒绝迟到的数据', async () => {
    let finish!: (response: unknown) => void
    api.get.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    api.get.mockResolvedValue({ data: { list: [{ id: 1, name: '当前租户', code: 'A' }] } })
    const wrapper = mount(TenantSwitcher, { global: { stubs: {
      ElDropdown: { template: '<div><slot /></div>' }, ElDropdownMenu: true, ElDropdownItem: true,
      ElIcon: true, ElTag: true
    } } })
    enabled.value = true
    await flushPromises()
    expect(api.get).not.toHaveBeenCalled()
    userStore.userInfo.accountType = 2
    userStore.userInfo.permissions = []
    await flushPromises()
    expect(wrapper.find('.tenant-switcher').exists()).toBe(false)
    userStore.userInfo.permissions = ['system:tenant:list']
    await flushPromises()
    expect(api.get).toHaveBeenCalledTimes(1)
    userStore.userInfo.accountType = 0
    await flushPromises()
    expect(wrapper.find('.tenant-switcher').exists()).toBe(false)
    userStore.userInfo.accountType = 2
    await flushPromises()
    finish({ data: { list: [{ id: 1, name: '旧租户', code: 'B' }] } })
    await flushPromises()
    expect(wrapper.get('.tenant-name').text()).toBe('当前租户')
    wrapper.unmount()
  })
})
