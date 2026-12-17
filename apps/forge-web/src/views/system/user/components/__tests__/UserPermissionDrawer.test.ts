import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { VxeColumn, VxeTable } from 'vxe-table'
import type { User } from '@/types/system'
import UserPermissionDrawer from '../UserPermissionDrawer.vue'

const api = vi.hoisted(() => ({
  diagnoseUser: vi.fn(), retireLegacyAdmin: vi.fn(), confirm: vi.fn(), success: vi.fn(), history: vi.fn()
}))
const store = reactive({ tenantId: 1, userInfo: { userId: 1, accountType: 2, roles: [] as string[], permissions: [] as string[] } })
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/api/system/permissionDiagnosis', () => api)
vi.mock('@/api/system', () => ({ getOperationLogList: api.history }))
vi.mock('element-plus', async importOriginal => ({
  ...await importOriginal<typeof import('element-plus')>(),
  ElMessageBox: { confirm: api.confirm },
  ElMessage: { success: api.success }
}))

const result = {
  userId: 12, username: '张三', tenantId: 1, accountType: 1, enabled: true, tenantAdmin: true,
  tenantAdminRole: false, dataScope: '5', departmentIds: [], permissions: ['example:job:list'],
  roles: [{ id: 7, name: '值班员', code: 'SHIFT', active: true, scope: '5' }],
  sources: [
    { menuId: 8, roleId: 7, menuName: '任务列表', permission: 'example:job:list' },
    { menuId: 9, roleId: 7, menuName: '任务详情', permission: 'example:job:query', reason: '租户套餐未包含' }
  ]
}
const row = { id: 12 } as User
const slot = { template: '<div><slot /></div>' }
function open() {
  return mount(UserPermissionDrawer, {
    props: { modelValue: true, row },
    global: {
      components: { VxeTable, VxeColumn },
      directives: { loading: () => {} },
      stubs: {
        ElDrawer: slot, ElDescriptions: slot, ElDescriptionsItem: slot, ElAlert: true, ElTabPane: slot,
        ElTabs: { template: `<div>
          <button v-for="name in ['sources', 'roles', 'history']" :key="name" :class="name" @click="$emit('update:modelValue', name)" />
          <slot />
        </div>` },
        ElButton: { template: '<button><slot /></button>' }, ElEmpty: true, DictValue: true,
        ElInput: { template: '<input @input="$emit(\'update:modelValue\', $event.target.value)" />' },
        ElCheckbox: { template: '<input type="checkbox" @change="$emit(\'update:modelValue\', $event.target.checked)" />' },
        TablePagination: true
      }
    }
  })
}

describe('用户权限诊断', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    store.tenantId = 1
    store.userInfo.accountType = 2
    store.userInfo.permissions = ['system:user:query', 'system:user:diagnose', 'system:user:edit']
    api.diagnoseUser.mockResolvedValue(result)
  })

  it('检查身份与权限码，撤权后清除展示并忽略晚到结果', async () => {
    store.userInfo.permissions = ['system:user:query']
    const denied = open()
    await flushPromises()
    expect(api.diagnoseUser).not.toHaveBeenCalled()
    denied.unmount()
    store.userInfo.permissions.push('system:user:diagnose')
    let finish!: (value: unknown) => void
    api.diagnoseUser.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = open()
    store.userInfo.accountType = 0
    await flushPromises()
    finish(result)
    await flushPromises()
    expect(wrapper.text()).not.toContain('张三')
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
    wrapper.unmount()
  })

  it('可以按权限码或角色筛选来源，切换用户后不回显前一次请求', async () => {
    let finish!: (value: unknown) => void
    api.diagnoseUser.mockImplementationOnce(() => new Promise(resolve => { finish = resolve }))
    const wrapper = open()
    api.diagnoseUser.mockResolvedValue({ ...result, userId: 13, username: '李四' })
    await wrapper.setProps({ row: { id: 13 } as User })
    finish(result)
    await flushPromises()
    expect(wrapper.text()).toContain('李四')
    expect(wrapper.text()).not.toContain('张三')
    await wrapper.get('input').setValue('QUERY')
    expect(wrapper.text()).toContain('租户套餐未包含')
    expect(wrapper.text()).not.toContain('任务列表')
    await wrapper.get('input').setValue('值班员')
    expect(wrapper.text()).toContain('任务列表')
    store.tenantId = 2
    await flushPromises()
    expect(wrapper.text()).not.toContain('李四')
    wrapper.unmount()
  })

  it('权限来源逐行展示同码的不同角色，切换角色表后保留筛选条件', async () => {
    api.diagnoseUser.mockResolvedValue({
      ...result,
      roles: [...result.roles, { id: 11, name: '访客', code: 'GUEST', active: false }],
      sources: [result.sources[0], { ...result.sources[0], roleId: 11, reason: '角色已停用' }]
    })
    const wrapper = open()
    await flushPromises()
    expect(wrapper.findAll('.vxe-body--row')).toHaveLength(2)
    expect(wrapper.text()).toContain('已生效')
    await wrapper.get('input[type="checkbox"]').setValue(true)
    await flushPromises()
    expect(wrapper.findAll('.vxe-body--row')).toHaveLength(1)
    expect(wrapper.get('.vxe-body--row').text()).toContain('角色已停用')
    await wrapper.get('button.roles').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('角色编码')
    expect(wrapper.findAll('.vxe-body--row')).toHaveLength(2)
    expect(wrapper.text()).toContain('GUEST')
    await wrapper.get('button.sources').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('.vxe-body--row')).toHaveLength(1)
    expect(api.history).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('转换须明确确认，操作成功后重新诊断并刷新列表', async () => {
    const wrapper = open()
    await flushPromises()
    const action = wrapper.get('.legacy button')
    api.confirm.mockRejectedValueOnce('cancel')
    await action.trigger('click')
    await flushPromises()
    expect(api.retireLegacyAdmin).not.toHaveBeenCalled()
    api.confirm.mockResolvedValueOnce('confirm')
    api.diagnoseUser.mockResolvedValue({ ...result, accountType: 0, tenantAdmin: false })
    await action.trigger('click')
    await flushPromises()
    expect(api.retireLegacyAdmin).toHaveBeenCalledWith(12, false)
    expect(api.diagnoseUser).toHaveBeenCalledTimes(2)
    expect(wrapper.emitted('success')).toHaveLength(1)
    expect(wrapper.text()).toContain('普通用户')
    expect(wrapper.find('.legacy').exists()).toBe(false)
    wrapper.unmount()
  })

  it('非平台账号不能转换，日志按权限延迟加载且只展示白名单字段', async () => {
    store.userInfo.accountType = 1
    const wrapper = open()
    await flushPromises()
    expect(wrapper.find('.legacy button').exists()).toBe(false)
    await wrapper.get('button.history').trigger('click')
    expect(api.history).not.toHaveBeenCalled()
    api.history.mockResolvedValue({ total: 2, list: [{
      id: 8, title: '授权变更[用户#12] 角色', operatorName: '操作人',
      requestParam: '{"移除角色ID":[5]}', jsonResult: '{"新增角色ID":[7],"其他":"不可见字段"}'
    }, {
      id: 7, title: '授权变更[用户#12] 账号', operatorName: '操作人',
      requestParam: '{"账户类型":1,"部门ID":2}', jsonResult: '{"账户类型":0,"部门ID":3}'
    }] })
    store.userInfo.permissions.push('system:log:list', 'system:log:query')
    await flushPromises()
    expect(api.history).toHaveBeenCalledWith(expect.objectContaining({ title: '授权变更[用户#12]', businessType: 'GRANT' }))
    const rows = wrapper.findAll('.vxe-body--row')
    expect(rows).toHaveLength(2)
    expect(rows[1].text()).toContain('历史管理员 → 角色授权账号')
    expect(rows[1].text()).toContain('2 → 3')
    expect(wrapper.text()).toContain('#5 → #7')
    expect(wrapper.text()).not.toContain('不可见字段')
    wrapper.unmount()
  })
})
