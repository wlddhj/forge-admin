import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount } from '@vue/test-utils'
import { ElDrawer } from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { TemplateDraftPreview, TemplateItem } from '@/types/contract'
import TemplateAiDraftDialog from '../TemplateAiDraftDialog.vue'
import TemplateCheckDialog from '../TemplateCheckDialog.vue'
import TemplateEditor from '../TemplateEditor.vue'
import TemplateVersionCompareDialog from '../TemplateVersionCompareDialog.vue'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const { getVersion, pageVersions, saveVersion, updatePaper } = vi.hoisted(() => ({
  getVersion: vi.fn(), pageVersions: vi.fn(), saveVersion: vi.fn(), updatePaper: vi.fn()
}))
vi.mock('@/api/contract/template', () => ({ templateApi: { getVersion, pageVersions, saveVersion, updatePaper } }))
vi.mock('@/api/system', () => ({ uploadAttachment: vi.fn() }))
vi.mock('@/directives/permission', () => ({
  hasAllPermissions: (permissions: string[]) => permissions.every(permission => permission === 'contract:template:version')
}))

const template: TemplateItem = {
  id: '32', categoryId: '17', name: '采购模板', status: 1, currentVersionId: '19',
  currentVersionNo: 2, paperSize: 'A4', paperOrientation: 'LANDSCAPE'
}
const editorStubs = {
  TemplateAiDraftDialog: true,
  ElDrawer: { props: ['title'], template: '<section :aria-label="title"><slot /></section>' },
  ElDialog: { props: ['title', 'modelValue'], template: '<section v-if="modelValue" :aria-label="title"><slot /><slot name="footer" /></section>' },
  ElButton: { template: '<button><slot /></button>' },
  ElCard: { template: '<div><slot name="header" /><slot /></div>' },
  ElSelect: { props: ['modelValue'], emits: ['update:modelValue'], template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>' },
  ElOption: { props: ['value', 'label', 'disabled'], template: '<option :value="value" :disabled="disabled">{{ label }}</option>' },
  ElTag: { template: '<span><slot /></span>' },
  ElDropdown: true, ElFormItem: true, ElIcon: true, ElInput: true, ElInputNumber: true,
  ElRadioButton: true, ElRadioGroup: true, ElCheckbox: true, ElEmpty: true, ElTooltip: true,
  RefreshLeft: true, RefreshRight: true, Brush: true, Grid: true, Picture: true, Minus: true, MagicStick: true
}

describe('TemplateEditor', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  /** 用实际富文本编辑器验证回填与手动保存，防止正文、变量和纸张跨操作串写。 */
  it('确认回填后保留模板信息，仅手动保存才写入新版本', async () => {
    getVersion.mockResolvedValue({ contentHtml: '<h1>现有版本</h1>', fieldDefs: [] })
    saveVersion.mockResolvedValue('20')
    const wrapper = mount(TemplateEditor, {
      props: { modelValue: true, template },
      global: { stubs: editorStubs }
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

  /** 从真实编辑器进入检查与对比，不需先保存正文。 */
  it('对比未保存草稿和历史版本，检查自动补齐的变量与签署区', async () => {
    const latest = { id: '19', templateId: '32', versionNo: 2, contentHtml: '<h2>验收</h2><p>5 日内完成验收。</p>', fieldDefs: [] }
    const earlier = { ...latest, id: '18', versionNo: 1, contentHtml: '<h2>验收</h2><p>3 日内完成验收。</p>' }
    pageVersions.mockResolvedValue({ list: [latest, earlier], total: 2 })
    getVersion.mockImplementation((id: string) => Promise.resolve(id === '19' ? latest : earlier))
    const wrapper = mount(TemplateEditor, { props: { modelValue: true, template }, global: { stubs: editorStubs } })
    try {
      wrapper.getComponent(ElDrawer).vm.$emit('opened')
      await flushPromises()
      wrapper.getComponent(TemplateAiDraftDialog).vm.$emit('applyDraft', {
        name: '采购合同',
        contentHtml: '<h2>验收</h2><p>7 日内完成验收。</p><p><span data-field="buyer">采购方</span> {{delivery_day}}</p>',
        fieldDefs: []
      })
      await flushPromises()
      const button = (label: string) => wrapper.findAll('button').find(item => item.text() === label)!
      await button('版本对比').trigger('click')
      await flushPromises()
      const comparison = wrapper.getComponent(TemplateVersionCompareDialog)
      expect(comparison.text()).toContain('5 日内完成验收。')
      expect(comparison.text()).toContain('7 日内完成验收。')
      expect(comparison.get('.added-text').text()).toBe('7')
      const target = comparison.findAll('select')[1]!
      await target.setValue('18')
      await flushPromises()
      expect(comparison.text()).toContain('3 日内完成验收。')
      expect(comparison.text()).not.toContain('7 日内完成验收。')
      comparison.vm.$emit('update:modelValue', false)
      await button('模板检查').trigger('click')
      await flushPromises()
      const check = wrapper.getComponent(TemplateCheckDialog)
      expect(check.text()).toContain('未转换为变量芯片')
      expect(check.text()).toContain('delivery_day')
      expect(check.text()).toContain('默认配置补齐 buyer')
      expect(check.text()).toContain('未识别到独立签署区')
      expect(saveVersion).not.toHaveBeenCalled()
    } finally {
      wrapper.unmount()
    }
  })
})
