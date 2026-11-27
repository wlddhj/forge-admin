import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import PositionFormDialog from '../PositionFormDialog.vue'
import type { Position } from '@/types/system'

const { mockGetDeptTree, mockAddPosition, mockUpdatePosition } = vi.hoisted(() => ({
  mockGetDeptTree: vi.fn(),
  mockAddPosition: vi.fn(),
  mockUpdatePosition: vi.fn()
}))

vi.mock('@/api/system', () => ({
  getDeptTree: mockGetDeptTree,
  addPosition: mockAddPosition,
  updatePosition: mockUpdatePosition
}))

const row: Position = {
  id: 6,
  positionName: '开发工程师',
  positionCode: 'DEV',
  deptId: 2,
  deptName: '研发部',
  sortOrder: 3,
  status: 1,
  createTime: '2026-11-27 18:00'
}

type DialogVm = {
  formData: Record<string, unknown>
  title: string
  handleSubmit: () => Promise<void>
}

const mountDialog = async (props: { modelValue: boolean; row?: Position | null }) => {
  const wrapper = mount(PositionFormDialog, {
    props,
    attachTo: document.body,
    global: { plugins: [ElementPlus], stubs: { transition: false } }
  })
  await flushPromises()
  return wrapper
}

const state = (wrapper: Awaited<ReturnType<typeof mountDialog>>) => {
  const vm = wrapper.vm as unknown as DialogVm
  return { title: vm.title, ...JSON.parse(JSON.stringify(vm.formData)) }
}

const blank = { title: '新增岗位', positionName: '', positionCode: '', sortOrder: 0, status: 1 }

describe('PositionFormDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mockGetDeptTree.mockResolvedValue([{ id: 2, deptName: '研发部', children: [] }])
    mockAddPosition.mockResolvedValue(undefined)
    mockUpdatePosition.mockResolvedValue(undefined)
  })

  it('新增：打开后表单为空，并拉取部门树', async () => {
    const wrapper = await mountDialog({ modelValue: false })

    await wrapper.setProps({ modelValue: true })
    await flushPromises()

    expect(state(wrapper)).toEqual(blank)
    expect(mockGetDeptTree).toHaveBeenCalledTimes(1)
  })

  it('编辑：回显行数据（含所属部门）', async () => {
    const wrapper = await mountDialog({ modelValue: true, row })

    expect(state(wrapper)).toEqual({
      title: '编辑岗位',
      id: 6,
      positionName: '开发工程师',
      positionCode: 'DEV',
      deptId: 2,
      sortOrder: 3,
      status: 1
    })
  })

  it('编辑后再新增：不沿用上一条的 id 与部门', async () => {
    const wrapper = await mountDialog({ modelValue: true, row })

    await wrapper.setProps({ modelValue: false, row: null })
    await flushPromises()
    await wrapper.setProps({ modelValue: true })
    await flushPromises()

    expect(state(wrapper)).toEqual(blank)
  })

  it('弹窗已打开时切到新增：标题与表单同步重置', async () => {
    const wrapper = await mountDialog({ modelValue: true, row })

    await wrapper.setProps({ row: null })
    await flushPromises()

    expect(state(wrapper)).toEqual(blank)
  })

  it('提交只带接口字段：更新不夹带 deptName / createTime', async () => {
    const wrapper = await mountDialog({ modelValue: true, row })
    ;(wrapper.vm as unknown as DialogVm).handleSubmit()
    await flushPromises()

    expect(mockUpdatePosition).toHaveBeenCalledTimes(1)
    expect(JSON.parse(JSON.stringify(mockUpdatePosition.mock.calls[0][0]))).toEqual({
      id: 6,
      positionName: '开发工程师',
      positionCode: 'DEV',
      deptId: 2,
      sortOrder: 3,
      status: 1
    })
    expect(wrapper.emitted('success')).toHaveLength(1)
  })

  it('部门树加载失败：弹窗仍可打开，所属部门留空', async () => {
    mockGetDeptTree.mockRejectedValue(new Error('network'))
    const wrapper = await mountDialog({ modelValue: false })

    await wrapper.setProps({ modelValue: true })
    await flushPromises()

    expect(state(wrapper)).toEqual(blank)
  })
})
