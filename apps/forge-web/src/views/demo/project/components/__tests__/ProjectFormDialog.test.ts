import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElDatePicker, ElDialog, ElInputNumber } from 'element-plus'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { projectApi } from '@/api/demo/project'
import ProjectFormDialog from '../ProjectFormDialog.vue'

vi.mock('@/api/demo/project', () => ({ projectApi: { submit: vi.fn(async () => '42') } }))

async function openForm() {
  const wrapper = mount(ProjectFormDialog, {
    props: { modelValue: true },
    global: { plugins: [ElementPlus], stubs: { teleport: true } }
  })
  await flushPromises()
  await wrapper.get('input[placeholder="请输入项目名称"]').setValue('智慧园区一期')
  return wrapper
}

describe('项目立项表单', () => {
  beforeEach(() => { vi.clearAllMocks() })

  it('立项日期保留日历日，开标日期时间精确到秒，零家参标正常提交', async () => {
    const wrapper = await openForm()
    const [projectDate, opening] = wrapper.findAllComponents(ElDatePicker)
    expect(projectDate.props()).toMatchObject({ type: 'date', valueFormat: 'YYYY-MM-DD' })
    expect(opening.props()).toMatchObject({ type: 'datetime', format: 'YYYY-MM-DD HH:mm:ss' })
    const count = wrapper.findAllComponents(ElInputNumber)[1]
    expect(count.props()).toMatchObject({ min: 0, max: 2147483647, precision: 0, step: 1 })
    const dateTime = new Date(2028, 2, 15, 9, 30, 45)
    projectDate.vm.$emit('update:modelValue', '2028-02-29')
    opening.vm.$emit('update:modelValue', dateTime)
    count.vm.$emit('update:modelValue', 0)
    await wrapper.get('button.el-button--primary').trigger('click')
    await flushPromises()

    expect(projectApi.submit).toHaveBeenCalledWith(expect.objectContaining({
      projectDate: '2028-02-29', bidOpeningTime: dateTime.getTime() / 1000, bidderCount: 0
    }))
    expect(wrapper.emitted('success')).toHaveLength(1)
    await wrapper.setProps({ modelValue: false })
    wrapper.getComponent(ElDialog).vm.$emit('closed')
    await wrapper.setProps({ modelValue: true })
    await flushPromises()
    const [nextDate, nextOpening] = wrapper.findAllComponents(ElDatePicker)
    expect(nextDate.props('modelValue')).toBeFalsy()
    expect(nextOpening.props('modelValue')).toBeFalsy()
    expect(wrapper.findAllComponents(ElInputNumber)[1].props('modelValue')).toBeUndefined()
    wrapper.unmount()
  })

  it('只填写项目名称仍可提交，未填写的参标单位数不会默认成零', async () => {
    const wrapper = await openForm()
    await wrapper.get('button.el-button--primary').trigger('click')
    await flushPromises()
    const [data] = vi.mocked(projectApi.submit).mock.calls[0]
    expect(data.projectDate).toBeUndefined()
    expect(data.bidOpeningTime).toBeUndefined()
    expect(data.bidderCount).toBeUndefined()
    wrapper.unmount()
  })
})
