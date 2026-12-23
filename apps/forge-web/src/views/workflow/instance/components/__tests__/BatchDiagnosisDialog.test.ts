import { createPinia, setActivePinia } from 'pinia'
import { useBusinessAiStore } from '@/stores/businessAi'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { AgentTask } from '@/api/ai/agentTask'
import BatchDiagnosisDialog from '../BatchDiagnosisDialog.vue'

beforeEach(() => {
  setActivePinia(createPinia())
  useBusinessAiStore().enabled = true
})

const { list, retry, result, submitBatchDiagnosis } = vi.hoisted(() => ({
  list: vi.fn(), retry: vi.fn(), result: vi.fn(), submitBatchDiagnosis: vi.fn()
}))
vi.mock('@/api/ai/agentTask', () => ({ agentTaskApi: { list, retry, result } }))
vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: { submitBatchDiagnosis } }))

describe('BatchDiagnosisDialog', () => {
  it('提交所选实例，重开后通过共用任务入口获取完整诊断', async () => {
    const task: AgentTask = {
      id: '105', type: 'workflow-batch-diagnosis', scope: 'instances', subject: 'batch', title: '流程批量诊断',
      status: 'QUEUED', completed: 0, total: 2, message: '等待开始', createTime: 1796787452959
    }
    const done: AgentTask = { ...task, status: 'SUCCEEDED', completed: 2, message: '已完成' }
    list.mockResolvedValueOnce([]).mockResolvedValueOnce([task]).mockResolvedValueOnce([done])
    submitBatchDiagnosis.mockResolvedValue(task)
    result.mockResolvedValue({ items: [{ instance: { id: '42', title: '采购审批' }, diagnosis: { title: '已核验' } }] })
    const wrapper = mount(BatchDiagnosisDialog, {
      props: { modelValue: true, instanceIds: ['42', '43'] },
      global: {
        directives: { loading: () => {} },
        stubs: {
          ElDialog: { template: '<div><slot /><slot name="footer" /></div>' },
          ElButton: { template: '<button><slot /></button>' },
          ElCollapse: { template: '<div><slot /></div>' },
          ElCollapseItem: { template: '<div><slot name="title" /><slot /></div>' },
          ElAlert: true,
          ElEmpty: true,
          ElProgress: true,
          InstanceDiagnosisDetails: true
        }
      }
    })
    const button = (name: string) => wrapper.findAll('button').find(item => item.text() === name)!
    await flushPromises()
    await button('提交诊断').trigger('click')
    await flushPromises()
    expect(submitBatchDiagnosis).toHaveBeenCalledWith(['42', '43'])
    expect(wrapper.text()).toContain('等待开始')

    await wrapper.setProps({ modelValue: false })
    await wrapper.setProps({ modelValue: true, instanceIds: [] })
    await flushPromises()
    expect(list).toHaveBeenLastCalledWith({ type: 'workflow-batch-diagnosis', scope: 'instances' }, expect.any(AbortSignal))
    await button('查看结果').trigger('click')
    await flushPromises()
    expect(result).toHaveBeenCalledWith('105', expect.any(AbortSignal))
    expect(wrapper.text()).toContain('采购审批 · 已核验')
    wrapper.unmount()
  })
})
