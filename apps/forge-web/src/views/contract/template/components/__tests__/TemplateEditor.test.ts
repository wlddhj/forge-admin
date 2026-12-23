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
import TemplateVersionPreviewDialog from '../TemplateVersionPreviewDialog.vue'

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

  it('同一版本在编辑器和只读预览中使用相同的纸张和富文本结构', async () => {
    const version = { id: '19', templateId: template.id, versionNo: 2 }
    getVersion.mockResolvedValue({
      ...version,
      contentHtml: '<h1>采购合同</h1><h2>合同双方</h2><p>买方：<span data-field="buyer">采购方</span></p>'
        + '<p></p><ol><li>验收</li></ol><p style="text-align: right"><span style="font-size: 14pt">签署</span></p>'
        + '<table><tbody><tr><th>甲方</th><th>乙方</th></tr><tr><td>签字</td><td>签字</td></tr></tbody></table>'
    })
    const editor = mount(TemplateEditor, { props: { modelValue: true, template }, global: { stubs: editorStubs } })
    const preview = mount(TemplateVersionPreviewDialog, {
      props: { modelValue: true, template, version },
      global: { stubs: editorStubs, directives: { loading: () => {} } }
    })
    try {
      editor.getComponent(ElDrawer).vm.$emit('opened')
      await flushPromises()
      const paper = preview.get<HTMLElement>('.editor-paper').element
      expect(paper.style.width).toBe('1123px')
      expect(paper.style.padding).toBe('96px 120px')
      expect(paper.style.cssText).toBe(editor.get<HTMLElement>('.editor-paper').element.style.cssText)
      expect(preview.get('.tiptap').attributes('contenteditable')).toBe('false')
      expect(preview.get('.tiptap').element.innerHTML).toBe(editor.get('.tiptap').element.innerHTML)
      expect(preview.get('.ct-var[data-field="buyer"]').text()).toBe('采购方')
      expect(preview.findAll('table th')).toHaveLength(2)
      expect(saveVersion).not.toHaveBeenCalled()
    } finally {
      preview.unmount()
      editor.unmount()
    }
  })

  it('重新打开预览时只展示选中的历史版本，忽略关闭前的延迟响应', async () => {
    const version = { id: '18', templateId: template.id, versionNo: 1 }
    let resolveFirst!: (value: { contentHtml: string }) => void
    getVersion.mockReturnValueOnce(new Promise(resolve => { resolveFirst = resolve }))
      .mockResolvedValueOnce({ contentHtml: '<h1>第二版</h1>' })
    const preview = mount(TemplateVersionPreviewDialog, {
      props: { modelValue: true, template, version },
      global: { stubs: editorStubs, directives: { loading: () => {} } }
    })
    try {
      expect(getVersion).toHaveBeenCalledWith('18')
      await preview.setProps({ modelValue: false })
      await preview.setProps({ modelValue: true, version: { ...version, id: '19', versionNo: 2 } })
      await flushPromises()
      resolveFirst({ contentHtml: '<h1>第一版</h1>' })
      await flushPromises()
      expect(preview.get('h1').text()).toBe('第二版')
      expect(preview.findAll('.tiptap')).toHaveLength(1)
    } finally {
      preview.unmount()
    }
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
