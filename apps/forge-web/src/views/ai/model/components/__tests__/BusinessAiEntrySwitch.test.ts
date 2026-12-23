import { mount, flushPromises } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import ElementPlus, { ElMessageBox } from 'element-plus'
import { useBusinessAiStore } from '@/stores/businessAi'
import BusinessAiEntrySwitch from '../BusinessAiEntrySwitch.vue'

// Element Plus 复用 prompt 的交叉返回类型，确认框在运行时返回操作名。
const confirmed = 'confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>
const api = vi.hoisted(() => ({
  getBusinessAiSetting: vi.fn(), saveBusinessAiSetting: vi.fn(), getBusinessAiStatus: vi.fn()
}))
vi.mock('@/api/ai/businessEntry', () => api)
const state = {
  manualEnabled: true, businessAiEnabled: false, canEdit: true, deploymentEnabled: true, hasConfiguredTextModel: false
}

beforeEach(() => {
  vi.resetAllMocks()
  setActivePinia(createPinia())
  api.getBusinessAiSetting.mockResolvedValue(state)
})
afterEach(() => { vi.restoreAllMocks() })

it('未配置模型时可以先保存手动意愿，旧值冲突后重读，不自动重放', async () => {
  vi.spyOn(ElMessageBox, 'confirm').mockResolvedValue(confirmed)
  api.saveBusinessAiSetting.mockRejectedValue(new Error('409'))
  const wrapper = mount(BusinessAiEntrySwitch, { global: { plugins: [ElementPlus] } })
  await flushPromises()
  expect(wrapper.text()).toContain('未生效')
  expect(wrapper.get('.el-switch').classes()).toContain('is-checked')
  api.getBusinessAiSetting.mockResolvedValue({ ...state, manualEnabled: false, canEdit: false })
  await wrapper.get('.el-switch').trigger('click')
  await flushPromises()
  expect(api.saveBusinessAiSetting).toHaveBeenCalledOnce()
  expect(api.saveBusinessAiSetting).toHaveBeenCalledWith(true, false)
  expect(wrapper.text()).toContain('已手动关闭')
  expect(wrapper.get('.el-switch').classes()).toContain('is-disabled')
  wrapper.unmount()
})

it('旧账号确认框不能在身份变化后写入平台设置', async () => {
  let confirm!: () => void
  vi.spyOn(ElMessageBox, 'confirm').mockImplementation(() => new Promise(resolve => {
    confirm = () => resolve(confirmed)
  }))
  const wrapper = mount(BusinessAiEntrySwitch, { global: { plugins: [ElementPlus] } })
  await flushPromises()
  await wrapper.get('.el-switch').trigger('click')
  const store = useBusinessAiStore()
  store.sessionVersion++
  confirm()
  await flushPromises()
  expect(api.saveBusinessAiSetting).not.toHaveBeenCalled()
  wrapper.unmount()
})
