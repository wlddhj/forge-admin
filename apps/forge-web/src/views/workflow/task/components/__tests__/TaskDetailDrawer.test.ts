import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import TaskDetailDrawer from '../TaskDetailDrawer.vue'
import WorkflowApprovalEntry from '@/views/workflow/components/WorkflowApprovalEntry.vue'

const task = vi.hoisted(() => ({ getById: vi.fn(), approve: vi.fn() }))
const instance = vi.hoisted(() => ({
  getById: vi.fn(), getComments: vi.fn(), getVariables: vi.fn(), getBizView: vi.fn(), getApprovalEntry: vi.fn()
}))
const definition = vi.hoisted(() => ({ getUserTaskNodes: vi.fn(), getById: vi.fn(), getXml: vi.fn() }))
const form = vi.hoisted(() => ({ getById: vi.fn() }))
vi.mock('@/api/workflow/task', () => ({ taskApi: task }))
vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: instance }))
vi.mock('@/api/workflow/process-definition', () => ({ processDefinitionApi: definition }))
vi.mock('@/api/workflow/form', () => ({ formApi: form }))
vi.mock('@/api/system', () => ({ saveAttachmentById: vi.fn(), getUserList: vi.fn() }))
vi.mock('@/directives/permission', () => ({ hasPermission: () => false }))
vi.mock('@/utils/formCreate', () => ({ decodeFieldsDisabled: vi.fn() }))

const currentTask = { id: '19', name: '经理审批', assignedToMe: true, processInstanceId: '12' }
const currentInstance = { id: '12', businessKey: 'project:42', processDefinitionId: '7' }

const globalOptions = {
  plugins: [ElementPlus],
  directives: { permission: () => {} },
  stubs: {
    ElDrawer: { props: ['modelValue'], template: '<div v-if="modelValue"><slot /></div>' },
    FileUpload: true, DictValue: true, SignCreateDialog: true, SignDeleteDialog: true,
    Back: true, Check: true, Close: true, Right: true, User: true, DocumentCopy: true,
    FlowDiagramDialog: true, BizViewCard: true, FormCreate: true, ElDialog: true
  }
}

function render() {
  return mount(TaskDetailDrawer, {
    props: { initialTaskId: '19', expectedInstanceId: '12', approvalBusinessKey: 'project:42' },
    global: globalOptions
  })
}

beforeEach(() => {
  vi.resetAllMocks()
  task.getById.mockResolvedValue(currentTask)
  instance.getById.mockResolvedValue(currentInstance)
  instance.getVariables.mockResolvedValue({ projectName: '智慧园区', __title: '系统变量' })
  instance.getComments.mockResolvedValue([])
  definition.getUserTaskNodes.mockResolvedValue([])
})
afterEach(() => { ElMessage.closeAll() })

describe('从审批编号进入任务抽屉', () => {
  it.each([
    [390, '100%'],
    [1366, 'min(800px, 100%)'],
    [1920, 'min(800px, 100%)']
  ] as const)('处理任务在 %ipx 窗口保持 %s 宽度', async (width, size) => {
    vi.stubGlobal('innerWidth', width)
    try {
      const wrapper = render()
      await flushPromises()
      const drawer = wrapper.get('.workflow-approval-drawer')
      expect(drawer.attributes('title')).toBe('处理任务')
      expect(drawer.attributes('size')).toBe(size)
      wrapper.unmount()
    } finally {
      vi.unstubAllGlobals()
    }
  })

  it('共享入口加载真实任务抽屉，办理一次后关闭并通知业务页刷新', async () => {
    instance.getApprovalEntry.mockResolvedValue({ instanceId: '12', tasks: [{ taskId: '19' }] })
    const wrapper = mount(WorkflowApprovalEntry, { props: { bizType: 'project' }, global: globalOptions })
    await wrapper.vm.open({ id: '42', processInstanceId: '12' })
    await vi.dynamicImportSettled()
    await flushPromises()
    expect(task.getById).toHaveBeenCalledWith('19')
    expect(task.approve).not.toHaveBeenCalled()
    await wrapper.get('.action-buttons button').trigger('click')
    await flushPromises()
    expect(task.approve).toHaveBeenCalledOnce()
    expect(wrapper.emitted('success')).toHaveLength(1)
    expect(wrapper.findComponent(TaskDetailDrawer).exists()).toBe(false)
    wrapper.unmount()
  })

  it('历史定义缺失时展示申请快照，提交带业务键和本次意见', async () => {
    const wrapper = render()
    await flushPromises()
    expect(wrapper.get('.snapshot-card').text()).toContain('智慧园区')
    expect(wrapper.get('.snapshot-card').text()).not.toContain('系统变量')
    expect(definition.getById).not.toHaveBeenCalled()
    expect(definition.getXml).not.toHaveBeenCalled()
    await wrapper.get('textarea').setValue('同意立项')
    await wrapper.get('.action-buttons button').trigger('click')
    await flushPromises()
    expect(task.approve).toHaveBeenCalledWith('19', expect.objectContaining({
      approvalBusinessKey: 'project:42', comment: '同意立项'
    }))
    expect(wrapper.emitted('success')).toHaveLength(1)
    wrapper.unmount()
  })

  it('按实例元数据取业务单据，缺少流程表单权限时不请求定义和表单', async () => {
    instance.getById.mockResolvedValue({ ...currentInstance, formType: 20, formId: '99' })
    instance.getBizView.mockResolvedValue({ available: true })
    const wrapper = render()
    await flushPromises()
    expect(instance.getBizView).toHaveBeenCalledWith('12')
    expect(form.getById).not.toHaveBeenCalled()
    expect(definition.getById).not.toHaveBeenCalled()
    expect(wrapper.find('.action-buttons').exists()).toBe(true)
    wrapper.unmount()
  })

  it.each([{ assignedToMe: false }, { endTime: '2026-12-01' }, { processInstanceId: '13' }])(
    '已转办、结束或实例不符时不展示审批动作 %o', async change => {
      task.getById.mockResolvedValue({ ...currentTask, ...change })
      const wrapper = render()
      await flushPromises()
      expect(wrapper.emitted('stale')).toHaveLength(1)
      expect(wrapper.find('.action-buttons').exists()).toBe(false)
      expect(instance.getById).not.toHaveBeenCalled()
      wrapper.unmount()
    }
  )

  it('提交时被抢先处理只重查归属，不重复提交', async () => {
    task.approve.mockRejectedValueOnce(new Error('已办'))
    instance.getApprovalEntry.mockResolvedValue({ tasks: [] })
    const wrapper = render()
    await flushPromises()
    await wrapper.get('.action-buttons button').trigger('click')
    await flushPromises()
    expect(instance.getApprovalEntry).toHaveBeenCalledWith('12', 'project:42')
    expect(task.approve).toHaveBeenCalledOnce()
    expect(wrapper.emitted('success')).toBeUndefined()
    expect(wrapper.emitted('stale')).toHaveLength(1)
    wrapper.unmount()
  })
})
