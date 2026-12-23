import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { AgentTask } from '@/api/ai/agentTask'
import TemplateAiDraftDialog from '../TemplateAiDraftDialog.vue'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const { generateDraft, generateEditorDraft, submitLongDraftTask, listLongDraftTasks, retryLongDraftTask, getLongDraftPreview, treeAll } = vi.hoisted(() => ({
  generateDraft: vi.fn(), generateEditorDraft: vi.fn(), submitLongDraftTask: vi.fn(),
  listLongDraftTasks: vi.fn(), retryLongDraftTask: vi.fn(), getLongDraftPreview: vi.fn(), treeAll: vi.fn()
}))
vi.mock('@/api/contract/template', () => ({ templateApi: {
  generateDraft, generateEditorDraft, submitLongDraftTask
} }))
vi.mock('@/api/ai/agentTask', () => ({ agentTaskApi: {
  list: listLongDraftTasks, retry: retryLongDraftTask, result: getLongDraftPreview
} }))
vi.mock('@/api/contract/category', () => ({ categoryApi: { treeAll } }))

const draft = { name: '采购合同', contentHtml: '<h1>采购合同</h1>', fieldDefs: [] }
const success = { status: 'SUCCEEDED', runId: '10', draft }
const task: AgentTask = {
  id: '10', type: 'contract-template-long-draft', scope: 'template:32', subject: '17', title: '采购合同', status: 'RUNNING',
  completed: 2, total: 8, message: '正在起草第 3 章', createTime: 1796787452959
}

const openDialog = async (editorTarget?: InstanceType<typeof TemplateAiDraftDialog>['$props']['editorTarget']) => {
  const wrapper = mount(TemplateAiDraftDialog, {
    props: { modelValue: false, editorTarget },
    global: {
      directives: { loading: () => {} },
      stubs: {
        ElDialog: { props: ['modelValue'], template: '<section v-if="modelValue"><slot /><slot name="footer" /></section>' },
        ElForm: { template: '<form><slot /></form>', methods: { validate: () => Promise.resolve(true) } },
        ElFormItem: { template: '<div><slot /></div>' },
        ElTreeSelect: { template: '<button class="category" @click="$emit(\'update:modelValue\', \'17\')" />' },
        ElInput: { props: ['modelValue'], template: '<textarea :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />' },
        ElInputNumber: { props: ['modelValue'], template: '<input type="number" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.valueAsNumber)" />' },
        ElRadioGroup: { template: '<button class="select-long" @click="$emit(\'update:modelValue\', \'long\')">分章起草</button>' },
        ElProgress: { props: ['percentage'], template: '<span>{{ percentage }}%</span>' },
        ElButtonGroup: { template: '<div><slot /></div>' },
        ElEmpty: true, ElAlert: true,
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
    submitLongDraftTask.mockReset()
    listLongDraftTasks.mockReset()
    retryLongDraftTask.mockReset()
    getLongDraftPreview.mockReset()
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

  it('关闭后重开任务页可以查看完成的初稿，确认后才回填', async () => {
    submitLongDraftTask.mockResolvedValue(task)
    listLongDraftTasks.mockResolvedValueOnce([task]).mockResolvedValueOnce([
      { ...task, status: 'SUCCEEDED', completed: 8, message: '初稿已生成，可以预览' }
    ])
    getLongDraftPreview.mockResolvedValue(draft)
    const wrapper = await openDialog({ id: '32', name: '当前模板' })
    const button = (label: string) => wrapper.findAll('button').find(item => item.text() === label)!
    await wrapper.get('.select-long').trigger('click')
    await wrapper.get('input[type="number"]').setValue('8')
    await button('提交后台任务').trigger('click')
    await flushPromises()
    expect(submitLongDraftTask).toHaveBeenCalledWith({ templateId: '32', chapterCount: 8, requirements: '起草办公用品采购合同' })
    expect(listLongDraftTasks).toHaveBeenCalledWith({ type: 'contract-template-long-draft', scope: 'template:32' }, expect.any(AbortSignal))
    expect(wrapper.get('[role="status"]').text()).toContain('正在起草第 3 章')
    expect(wrapper.get('.agent-task-item').text()).toContain('25%')
    expect(wrapper.find('.draft-preview').exists()).toBe(false)

    await wrapper.setProps({ modelValue: false })
    await wrapper.setProps({ modelValue: true })
    await flushPromises()
    expect(listLongDraftTasks).toHaveBeenCalledTimes(2)
    expect(submitLongDraftTask).toHaveBeenCalledOnce()
    expect(wrapper.get('[role="status"]').text()).toContain('已完成')
    expect(wrapper.get('.agent-task-progress').text()).toBe('8/8 章')
    expect(wrapper.find('.draft-preview').exists()).toBe(false)
    await button('预览初稿').trigger('click')
    await flushPromises()
    expect(getLongDraftPreview).toHaveBeenCalledWith('10', expect.any(AbortSignal))
    expect(wrapper.get('.draft-preview h1').text()).toBe('采购合同')
    expect(wrapper.emitted('applyDraft')).toBeUndefined()
    await button('应用到编辑器').trigger('click')
    expect(wrapper.emitted('applyDraft')).toEqual([[draft]])
    wrapper.unmount()
  })

  it('从失败任务重试保留进度，并忽略返回较晚的失败状态', async () => {
    const failed = { ...task, status: 'FAILED' as const, message: '第 3 章生成失败', runId: '19' }
    const queued = { ...task, status: 'QUEUED' as const, message: '等待从第 3 章继续起草' }
    let finishStaleQuery!: (tasks: AgentTask[]) => void
    listLongDraftTasks.mockResolvedValueOnce([failed])
      .mockReturnValueOnce(new Promise<AgentTask[]>(resolve => { finishStaleQuery = resolve }))
      .mockResolvedValueOnce([queued])
    retryLongDraftTask.mockResolvedValue(queued)

    const wrapper = await openDialog({ id: '32', name: '当前模板' })
    const button = (label: string) => wrapper.findAll('button').find(item => item.text() === label)!
    await button('分章任务').trigger('click')
    await flushPromises()
    expect(wrapper.get('.agent-task-progress').text()).toBe('2/8 章')
    expect(wrapper.get('[role="status"]').text()).toContain('运行 #19')

    await button('刷新').trigger('click')
    await button('重试').trigger('click')
    await flushPromises()
    finishStaleQuery([failed])
    await flushPromises()

    expect(retryLongDraftTask).toHaveBeenCalledWith('10')
    expect(submitLongDraftTask).not.toHaveBeenCalled()
    expect(listLongDraftTasks.mock.calls[1][1].aborted).toBe(true)
    expect(wrapper.get('[role="status"]').text()).toContain('等待从第 3 章继续起草')
    expect(wrapper.get('.agent-task-item').text()).toContain('25%')
    expect(button('重试')).toBeUndefined()
    wrapper.unmount()
  })

  it('关闭弹窗只中断进度查询，已完成的分类任务可以进入新模板编辑器', async () => {
    let finish!: (tasks: AgentTask[]) => void
    const completed = { ...task, scope: 'new', status: 'SUCCEEDED' as const, completed: 8 }
    submitLongDraftTask.mockResolvedValue({ ...task, scope: 'new' })
    listLongDraftTasks.mockReturnValueOnce(new Promise<AgentTask[]>(resolve => { finish = resolve }))
      .mockResolvedValueOnce([completed])
    getLongDraftPreview.mockResolvedValue(draft)
    const wrapper = await openDialog()
    await wrapper.get('.select-long').trigger('click')
    await wrapper.findAll('button').find(button => button.text() === '提交后台任务')!.trigger('click')
    await flushPromises()
    expect(submitLongDraftTask).toHaveBeenCalledWith({ categoryId: '17', chapterCount: 6, requirements: '起草办公用品采购合同' })

    await wrapper.setProps({ modelValue: false })
    expect(listLongDraftTasks.mock.calls[0][1].aborted).toBe(true)
    finish([completed])
    await flushPromises()
    expect(wrapper.emitted('draftReady')).toBeUndefined()
    await wrapper.setProps({ modelValue: true })
    await flushPromises()
    await wrapper.findAll('button').find(button => button.text() === '预览初稿')!.trigger('click')
    await flushPromises()
    expect(wrapper.emitted('draftReady')).toEqual([[{ ...draft, categoryId: '17' }]])
    wrapper.unmount()
  })
})
