import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { VxeColumn, VxeTable } from 'vxe-table'
import ConversationList from '../index.vue'

const api = vi.hoisted(() => ({
  remove: vi.fn(), confirm: vi.fn(), messages: vi.fn(), canDelete: true
}))
vi.mock('@/api/ai/chat', () => ({
  getConversationList: async ({ pageNum }: { pageNum: number }) => ({
    list: [1, 2, 3].map(id => ({ id: pageNum * 10 + id, title: '对话' + id })), total: 13
  }),
  deleteConversation: api.remove,
  getConversationMessages: api.messages
}))
vi.mock('@/api/ai/model', () => ({ getModelList: async () => [], AI_MODEL_TYPE_TEXT: 'text' }))
vi.mock('@/directives/permission', () => ({ hasPermission: () => api.canDelete }))
vi.mock('@/composables/useTableHeight', () => ({ useTableHeight: () => ({ tableHeight: 'auto' }) }))
vi.mock('element-plus', async original => ({
  ...await original<typeof import('element-plus')>(),
  ElMessageBox: { confirm: api.confirm }, ElMessage: { success: vi.fn() }
}))

const slot = { template: '<div><slot /></div>' }
function openList() {
  return mount(ConversationList, {
    global: {
      components: { VxeTable, VxeColumn },
      directives: { permission: () => {} },
      stubs: {
        ElCard: slot, ElForm: slot, ElFormItem: slot, ElSelect: true, ElOption: true, ElTag: slot,
        ElInput: true, ElIcon: true, Delete: true, ElDrawer: true, MarkdownRenderer: true, VxeButton: true,
        ElButton: { template: '<button><slot /></button>' },
        VxeToolbar: { template: '<div class="tools"><slot name="buttons" /></div>', methods: { syncUpdate() {} } },
        TablePagination: { template: `<button class="next" @click="$emit('update:pageNum', 2); $emit('change')" />` }
      }
    }
  })
}

describe('对话管理的当前行与批量勾选', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    api.canDelete = true
    api.confirm.mockResolvedValue('confirm')
    api.messages.mockResolvedValue([])
  })

  it('行操作保留当前行，批量删除只提交两页中勾选的对话', async () => {
    const wrapper = openList()
    try {
      await flushPromises()
      const batch = wrapper.get('.tools button')
      const rows = () => wrapper.findAll('.vxe-table--main-wrapper .vxe-body--row')
      await rows()[0].get('td:nth-child(3)').trigger('click')
      expect(batch.attributes('disabled')).toBeDefined()
      await rows()[1].get('.vxe-cell--checkbox').trigger('click')
      await rows()[2].get('button').trigger('click')
      expect(api.messages).toHaveBeenCalledWith(13)
      expect(rows()[0].classes()).toContain('row--current')
      expect(rows()[1].classes()).not.toContain('row--checked')

      await wrapper.get('.next').trigger('click')
      await flushPromises()
      expect(wrapper.find('.row--current').exists()).toBe(false)
      const all = wrapper.get('.vxe-table--main-wrapper .vxe-header--row .vxe-cell--checkbox')
      await all.trigger('click')
      expect(batch.text()).toContain('4')
      await all.trigger('click')
      expect(batch.text()).toContain('1')
      await rows()[2].get('.vxe-cell--checkbox').trigger('click')
      await batch.trigger('click')
      await flushPromises()
      expect(api.remove.mock.calls.map(([id]) => id).sort()).toEqual([12, 23])
      expect(batch.attributes('disabled')).toBeDefined()
    } finally {
      wrapper.unmount()
    }
  })

  it('无删除权限时隐藏勾选列和批量操作', async () => {
    api.canDelete = false
    const wrapper = openList()
    try {
      await flushPromises()
      expect(wrapper.find('.vxe-cell--checkbox').exists()).toBe(false)
      expect(wrapper.find('.tools button').exists()).toBe(false)
    } finally {
      wrapper.unmount()
    }
  })
})
