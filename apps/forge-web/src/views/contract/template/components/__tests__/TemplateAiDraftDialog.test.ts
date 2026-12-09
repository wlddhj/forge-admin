import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { TemplateLongDraftEvent } from '@/api/contract/template'
import TemplateAiDraftDialog from '../TemplateAiDraftDialog.vue'

const { generateDraft, generateEditorDraft, generateLongDraft, treeAll } = vi.hoisted(() => ({
  generateDraft: vi.fn(), generateEditorDraft: vi.fn(), generateLongDraft: vi.fn(), treeAll: vi.fn()
}))
vi.mock('@/api/contract/template', () => ({ templateApi: { generateDraft, generateEditorDraft, generateLongDraft } }))
vi.mock('@/api/contract/category', () => ({ categoryApi: { treeAll } }))

const draft = { name: '采购合同', contentHtml: '<h1>采购合同</h1>', fieldDefs: [] }
const success = { status: 'SUCCEEDED', runId: '10', draft }

const openDialog = async (editorTarget?: InstanceType<typeof TemplateAiDraftDialog>['$props']['editorTarget']) => {
  const wrapper = mount(TemplateAiDraftDialog, {
    props: { modelValue: false, editorTarget },
    global: {
      stubs: {
        ElDialog: { props: ['modelValue'], template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>' },
        ElForm: { template: '<form><slot /></form>', methods: { validate: () => Promise.resolve(true) } },
        ElFormItem: { template: '<div><slot /></div>' },
        ElTreeSelect: { template: '<button class="category" @click="$emit(\'update:modelValue\', \'17\')" />' },
        ElInput: { props: ['modelValue'], template: '<textarea :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />' },
        ElInputNumber: { props: ['modelValue'], template: '<input type="number" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.valueAsNumber)" />' },
        ElRadioGroup: { template: '<button class="select-long" @click="$emit(\'update:modelValue\', \'long\')">分章起草</button>' },
        ElProgress: { props: ['percentage'], template: '<span>{{ percentage }}%</span>' },
        ElButton: { template: '<button><slot /></button>' },
        ElTag: { template: '<span><slot /></span>' }
      }
    }
  })
  await wrapper.setProps({ modelValue: true })
  await flushPromises()
  if (!editorTarget) await wrapper.get('.category').trigger('click')
  await wrapper.get('textarea').setValue('  起草办公用品采购合同  ')
  return wrapper
}

/** 校验生成只把预览交给编辑器，并丢弃已关闭弹窗的返回。 */
describe('TemplateAiDraftDialog', () => {
  beforeEach(() => {
    generateDraft.mockReset()
    generateEditorDraft.mockReset()
    generateLongDraft.mockReset()
    treeAll.mockReset().mockResolvedValue([{ id: '17', categoryName: '采购合同', leaf: true, status: 1 }])
  })

  it('使用选择的分类生成并将草稿交给编辑器', async () => {
    generateDraft.mockResolvedValue(success)
    const wrapper = await openDialog()
    await wrapper.findAll('button').find(button => button.text() === '生成初稿')!.trigger('click')
    await flushPromises()

    expect(generateDraft).toHaveBeenCalledOnce()
    expect(generateDraft).toHaveBeenCalledWith({ categoryId: '17', requirements: '起草办公用品采购合同' })
    expect(wrapper.emitted('draftReady')).toEqual([[{ ...draft, categoryId: '17' }]])
    expect(wrapper.emitted('update:modelValue')).toEqual([[false]])
    wrapper.unmount()
  })

  it('关闭后返回的旧请求不会打开编辑器', async () => {
    let resolve!: (result: typeof success) => void
    generateDraft.mockReturnValue(new Promise<typeof success>(done => { resolve = done }))
    const wrapper = await openDialog()
    await wrapper.findAll('button').find(button => button.text() === '生成初稿')!.trigger('click')
    await flushPromises()
    expect(generateDraft).toHaveBeenCalledOnce()

    await wrapper.setProps({ modelValue: false })
    resolve(success)
    await flushPromises()
    expect(wrapper.emitted('draftReady')).toBeUndefined()
    wrapper.unmount()
  })

  it('编辑已有模板时按模板 ID 生成，仅确认后回填正文', async () => {
    generateEditorDraft.mockResolvedValue(success)
    const wrapper = await openDialog({ id: '32', name: '当前模板', categoryName: '采购合同' })
    const button = (label: string) => wrapper.findAll('button').find(item => item.text() === label)!
    expect(treeAll).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('当前模板')

    await button('生成初稿').trigger('click')
    await flushPromises()

    expect(generateEditorDraft).toHaveBeenCalledWith('32', { requirements: '起草办公用品采购合同' })
    expect(generateDraft).not.toHaveBeenCalled()
    expect(wrapper.get('.draft-preview h1').text()).toBe('采购合同')
    expect(wrapper.emitted('applyDraft')).toBeUndefined()

    await button('返回修改需求').trigger('click')
    expect(wrapper.get('textarea').element.value.trim()).toBe('起草办公用品采购合同')
    await button('生成初稿').trigger('click')
    await flushPromises()
    await button('应用到编辑器').trigger('click')
    expect(wrapper.emitted('applyDraft')).toEqual([[draft]])
    expect(wrapper.emitted('draftReady')).toBeUndefined()
    wrapper.unmount()
  })

  it('编辑未保存草稿时沿用分类，取消预览后不回填', async () => {
    generateDraft.mockResolvedValue(success)
    const wrapper = await openDialog({ categoryId: '48', name: '未保存的草稿' })
    await wrapper.findAll('button').find(button => button.text() === '生成初稿')!.trigger('click')
    await flushPromises()
    expect(generateDraft).toHaveBeenCalledWith({ categoryId: '48', requirements: '起草办公用品采购合同' })
    expect(generateEditorDraft).not.toHaveBeenCalled()
    expect(treeAll).not.toHaveBeenCalled()

    await wrapper.findAll('button').find(button => button.text() === '取消')!.trigger('click')
    expect(wrapper.emitted('applyDraft')).toBeUndefined()
    expect(wrapper.emitted('draftReady')).toBeUndefined()
    wrapper.unmount()
  })

  it('编辑已有模板时显示分章进度，完整初稿须确认后回填', async () => {
    let finish!: (event: TemplateLongDraftEvent) => void
    const response = new Promise<TemplateLongDraftEvent>(resolve => { finish = resolve })
    generateLongDraft.mockImplementation((_data, progress: (event: TemplateLongDraftEvent) => void) => {
      progress({ stage: 'CHAPTER', completedChapters: 2, totalChapters: 8, message: '正在起草第 3 章' })
      return { result: response, cancel: vi.fn() }
    })
    const wrapper = await openDialog({ id: '32', name: '当前模板' })
    const button = (label: string) => wrapper.findAll('button').find(item => item.text() === label)!
    await wrapper.get('.select-long').trigger('click')
    await wrapper.get('input[type="number"]').setValue('8')
    await button('生成初稿').trigger('click')
    await flushPromises()
    expect(generateLongDraft).toHaveBeenCalledWith({ templateId: '32', chapterCount: 8, requirements: '起草办公用品采购合同' }, expect.any(Function))
    expect(wrapper.get('[role="status"]').text()).toContain('正在起草第 3 章25%')
    expect(wrapper.find('.draft-preview').exists()).toBe(false)

    finish({ stage: 'SUCCEEDED', completedChapters: 8, totalChapters: 8, draft })
    await flushPromises()
    expect(wrapper.get('.draft-preview h1').text()).toBe('采购合同')
    expect(wrapper.emitted('applyDraft')).toBeUndefined()
    await button('应用到编辑器').trigger('click')
    expect(wrapper.emitted('applyDraft')).toEqual([[draft]])
    wrapper.unmount()
  })

  it('关闭起草弹窗时取消分章连接，忽略之后返回的长稿', async () => {
    let finish!: (event: TemplateLongDraftEvent) => void
    const cancel = vi.fn()
    generateLongDraft.mockReturnValue({ result: new Promise<TemplateLongDraftEvent>(resolve => { finish = resolve }), cancel })
    const wrapper = await openDialog()
    await wrapper.get('.select-long').trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '生成初稿')!.trigger('click')
    await flushPromises()
    expect(generateLongDraft).toHaveBeenCalledWith({ categoryId: '17', chapterCount: 6, requirements: '起草办公用品采购合同' }, expect.any(Function))

    await wrapper.setProps({ modelValue: false })
    expect(cancel).toHaveBeenCalledOnce()
    finish({ stage: 'SUCCEEDED', completedChapters: 6, totalChapters: 6, draft })
    await flushPromises()
    expect(wrapper.emitted('draftReady')).toBeUndefined()
    wrapper.unmount()
  })
})
