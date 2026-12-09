import { flushPromises, mount } from '@vue/test-utils'
import { ElDrawer } from 'element-plus'
import { describe, expect, it, vi } from 'vitest'
import type { TemplateDraftPreview } from '@/types/contract'
import TemplateAiDraftDialog from '../TemplateAiDraftDialog.vue'
import TemplateEditor from '../TemplateEditor.vue'

const { getVersion, saveVersion, updatePaper } = vi.hoisted(() => ({
  getVersion: vi.fn(), saveVersion: vi.fn(), updatePaper: vi.fn()
}))
vi.mock('@/api/contract/template', () => ({ templateApi: { getVersion, saveVersion, updatePaper } }))
vi.mock('@/api/system', () => ({ uploadAttachment: vi.fn() }))
vi.mock('@/directives/permission', () => ({
  hasAllPermissions: (permissions: string[]) => permissions.every(permission => permission === 'contract:template:version')
}))

describe('TemplateEditor', () => {
  /** 用实际富文本编辑器验证回填与手动保存，防止正文、变量和纸张跨操作串写。 */
  it('确认回填后保留模板信息，仅手动保存才写入新版本', async () => {
    getVersion.mockResolvedValue({ contentHtml: '<h1>现有版本</h1>', fieldDefs: [] })
    saveVersion.mockResolvedValue('20')
    const wrapper = mount(TemplateEditor, {
      props: {
        modelValue: true,
        template: {
          id: '32', categoryId: '17', name: '采购模板', status: 1, currentVersionId: '19',
          paperSize: 'A4', paperOrientation: 'LANDSCAPE'
        }
      },
      global: {
        stubs: {
          TemplateAiDraftDialog: true,
          ElDrawer: { props: ['title'], template: '<section :aria-label="title"><slot /></section>' },
          ElButton: { template: '<button><slot /></button>' },
          ElCard: { template: '<div><slot name="header" /><slot /></div>' },
          ElDropdown: true, ElFormItem: true, ElIcon: true, ElInput: true, ElInputNumber: true,
          ElOption: true, ElRadioButton: true, ElRadioGroup: true, ElSelect: true, ElTag: true,
          ElCheckbox: true, ElEmpty: true, ElTooltip: true,
          RefreshLeft: true, RefreshRight: true, Brush: true, Grid: true, Picture: true, Minus: true, MagicStick: true
        }
      }
    })
    try {
      wrapper.getComponent(ElDrawer).vm.$emit('opened')
      await flushPromises()
      expect(wrapper.get('.tiptap').text()).toContain('现有版本')
      const paperWidth = wrapper.get('.editor-paper').element.getAttribute('style')

      const button = (label: string) => wrapper.findAll('button').find(item => item.text() === label)!
      await button('AI 起草').trigger('click')
      const dialog = wrapper.getComponent(TemplateAiDraftDialog)
      expect(dialog.props('modelValue')).toBe(true)
      expect(dialog.props('editorTarget')).toEqual({ id: '32', name: '采购模板', categoryName: undefined })
      expect(wrapper.get('.tiptap').text()).toContain('现有版本')
      const preview: TemplateDraftPreview = {
        name: 'AI 草拟名称',
        contentHtml: '<h1>AI 正文</h1><p>交货地点为<span data-field="delivery_place" class="ct-var">交付地点</span>。</p>',
        fieldDefs: [{ key: 'delivery_place', label: '交付地点', type: 'text', required: true }]
      }

      dialog.vm.$emit('applyDraft', preview)
      await flushPromises()
      expect(wrapper.get('.tiptap').text()).toContain('AI 正文')
      expect(wrapper.get('.tiptap [data-field="delivery_place"]').text()).toBe('交付地点')
      expect(wrapper.attributes('aria-label')).toBe('编辑模板：采购模板')
      expect(wrapper.get('.editor-paper').element.getAttribute('style')).toBe(paperWidth)
      expect(saveVersion).not.toHaveBeenCalled()

      await button('保存为新版本').trigger('click')
      await flushPromises()
      expect(saveVersion).toHaveBeenCalledWith('32', expect.objectContaining({
        contentHtml: expect.stringContaining('AI 正文'), fieldDefs: preview.fieldDefs
      }))
      expect(updatePaper).not.toHaveBeenCalled()
    } finally {
      wrapper.unmount()
    }
  })
})
