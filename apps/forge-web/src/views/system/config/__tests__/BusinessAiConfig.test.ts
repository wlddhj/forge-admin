import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, expect, it, vi } from 'vitest'
import ConfigPage from '../index.vue'

const api = vi.hoisted(() => ({
  list: vi.fn(), push: vi.fn(), routes: vi.fn(), permission: vi.fn(), mobile: false
}))
vi.mock('@/api/system', () => ({
  getConfigList: api.list,
  getConfigGroups: async () => [],
  getDictDataByType: async (type: string) => type === 'sys_normal_disable' ? [
    { dictValue: '1', dictLabel: '启用', listClass: 'success' },
    { dictValue: '0', dictLabel: '禁用', listClass: 'danger' }
  ] : type === 'sys_config_type' ? [
    { dictValue: 'boolean', dictLabel: '布尔', listClass: 'info' },
    { dictValue: 'number', dictLabel: '数字', listClass: 'success' },
    { dictValue: 'text', dictLabel: '文本', listClass: 'primary' }
  ] : []
}))
vi.mock('vue-router', () => ({ useRouter: () => ({ push: api.push, getRoutes: api.routes }) }))
vi.mock('@/directives/permission', () => ({ hasPermission: api.permission }))
vi.mock('@/composables/useResponsive', async () => {
  const { ref } = await import('vue')
  return { useResponsive: () => ({ isMobile: ref(api.mobile) }) }
})

const entry = { id: 1, configName: '业务 AI 入口', configKey: 'ai.business.entry.enabled', configType: 'boolean', isSystem: 1 }
const regular = { id: 2, configName: '普通配置', configKey: 'regular', configType: 'text', configValue: '原值', isSystem: 0 }

async function render(value: string | null, { mobile = false, query = true, menu = true } = {}) {
  api.mobile = mobile
  api.permission.mockImplementation((key: string) => query && key === 'ai:model:query')
  api.routes.mockReturnValue(menu ? [{ path: '/ai/model' }] : [])
  const list = [
    { ...entry, configValue: value },
    regular,
    { id: 3, configName: '验证码开关', configKey: 'sys.captcha.enabled', configType: 'boolean', configValue: value },
    { id: 4, configName: '天数', configKey: 'days', configType: 'number', configValue: '0' }
  ]
  api.list.mockResolvedValue({ list, total: list.length })
  const wrapper = mount(ConfigPage, {
    global: {
      plugins: [ElementPlus],
      directives: { permission: () => {} },
      stubs: {
        MobileSearchDrawer: true, MobileSearchButton: true, TablePagination: true,
        VxeToolbar: true, VxeButton: true, Plus: true,
        // 只模拟表格的行插槽和选中事件，状态、权限分支和底栏走真实页面。
        VxeTable: {
          props: ['data'], methods: { connect() {}, clearCurrentRow() {} },
          template: '<div class="table" @click="$emit(\'current-change\', { row: data[0] })"><slot /></div>'
        },
        VxeColumn: {
          props: ['title'],
          template: '<div :data-col="title"><div v-for="row in $parent.data" :key="row.id" :data-id="row.id"><slot :row="row" /></div></div>'
        }
      }
    }
  })
  await flushPromises()
  return wrapper
}

afterEach(() => { vi.clearAllMocks() })

it('列表在配置值前用字典展示配置类型', async () => {
  const wrapper = await render('true')
  const columns = wrapper.findAll('[data-col]').map(column => column.attributes('data-col'))
  expect(columns.indexOf('配置类型')).toBe(columns.indexOf('配置值') - 1)
  expect(wrapper.get('[data-col="配置类型"] [data-id="1"]').text()).toBe('布尔')
  expect(wrapper.get('[data-col="配置类型"] [data-id="2"]').text()).toBe('文本')
  wrapper.unmount()
})

it.each([['true', '启用'], ['false', '禁用'], ['invalid', '配置异常']])('普通布尔配置值 %s 显示开关字典，数字 0 保持原值', async (value, label) => {
  const wrapper = await render(value)
  expect(wrapper.get('[data-col="配置值"] [data-id="3"]').text()).toBe(label)
  expect(wrapper.get('[data-col="配置值"] [data-id="4"]').text()).toBe('0')
  wrapper.unmount()
})

it('业务 AI 展示手动开关，只能跳转模型配置，普通配置保留原值和操作', async () => {
  const wrapper = await render('true')
  expect(wrapper.get('[data-col="配置值"] [data-id="1"]').text()).toBe('启用')
  expect(wrapper.get('[data-col="配置值"] [data-id="2"]').text()).toBe('原值')
  const actions = wrapper.get('[data-col="操作"] [data-id="1"]').findAll('button')
  expect(actions.map(button => button.text())).toEqual(['前往模型配置', '删除'])
  expect(actions[1].element.disabled).toBe(true)
  await actions[0].trigger('click')
  expect(api.push).toHaveBeenCalledWith('/ai/model')
  const regularActions = wrapper.get('[data-col="操作"] [data-id="2"]').findAll('button')
  expect(regularActions.map(button => button.text())).toEqual(['编辑', '删除'])
  expect(regularActions.every(button => !button.element.disabled)).toBe(true)
  wrapper.unmount()
})

it('移动端在名称旁展示关闭状态，选中后从底栏跳转并收起底栏', async () => {
  const wrapper = await render('false', { mobile: true })
  expect(wrapper.get('[data-col="配置类型"] [data-id="1"]').text()).toBe('布尔')
  expect(wrapper.get('[data-col="配置名称"] [data-id="1"]').text()).toContain('禁用')
  expect(wrapper.get('[data-col="配置名称"] [data-id="3"]').text()).toContain('禁用')
  await wrapper.get('.table').trigger('click')
  const button = wrapper.get('.mobile-bottom-actions button')
  expect(button.text()).toBe('前往模型配置')
  await button.trigger('click')
  expect(api.push).toHaveBeenCalledWith('/ai/model')
  expect(wrapper.find('.mobile-bottom-actions').exists()).toBe(false)
  wrapper.unmount()
})

it.each([{ query: false }, { menu: false }])('缺少目标权限或菜单时仅可查看，异常值不按关闭展示 %o', async options => {
  const wrapper = await render(null, options)
  expect(wrapper.get('[data-col="配置值"] [data-id="1"]').text()).toBe('配置异常')
  const actions = wrapper.get('[data-col="操作"] [data-id="1"]')
  expect(actions.text()).toContain('只读')
  expect(actions.text()).not.toMatch(/前往模型配置|编辑/)
  wrapper.unmount()
})
