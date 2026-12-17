import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { describe, expect, it, vi } from 'vitest'
import type { SkillDetail } from '@/api/ai/skill'
import TablePagination from '@/components/TablePagination.vue'
import SkillHistoryTable from '../SkillHistoryTable.vue'

vi.mock('@/composables/useDict', () => ({ useDict: () => ({ getDictLabel: (key: string) => key }) }))

// 保留真实的筛选与分页组件，只替换需要浏览器布局测量的表格。
const history: SkillDetail['history'] = Array.from({ length: 30 }, (_, index) => ({
  action: index % 2 ? 'EDIT' : 'TRIAL', revision: 30 - index, operatorId: '9007199254740993',
  fingerprint: '76d5d456a192', createTime: 1797480780 - index
}))
const open = () => mount(SkillHistoryTable, {
  props: { history },
  global: {
    plugins: [ElementPlus],
    components: { TablePagination },
    stubs: {
      VxeToolbar: { template: '<div><slot name="buttons" /><slot name="tools" /></div>' },
      VxeTable: { name: 'VxeTable', props: ['data'], template: '<div />', methods: { clearCurrentRow() {}, connect() {} } },
      VxeColumn: true
    }
  }
})

describe('技能操作记录表格', () => {
  it('保留接口顺序，切换筛选回到首页，筛选后仍可按每页 10 条翻页', async () => {
    const wrapper = open()
    const rows = () => wrapper.getComponent({ name: 'VxeTable' }).props('data')
    const pager = wrapper.getComponent(TablePagination)
    expect(rows()).toEqual(history.slice(0, 20))
    pager.vm.$emit('update:pageSize', 10)
    await flushPromises()
    pager.vm.$emit('update:pageNum', 3)
    await flushPromises()
    expect(rows()).toEqual(history.slice(20))
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'TRIAL')
    await flushPromises()
    const trials = history.filter(item => item.action === 'TRIAL')
    expect(pager.props('total')).toBe(15)
    expect(rows()).toEqual(trials.slice(0, 10))
    pager.vm.$emit('update:pageNum', 2)
    await flushPromises()
    expect(rows()).toEqual(trials.slice(10))
    wrapper.unmount()
  })

  it('更换技能时清空筛选，单条与空记录不展示无效选项', async () => {
    const wrapper = open()
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('update:modelValue', 'EDIT')
    await flushPromises()
    await wrapper.setProps({ history: [history[0]] })
    expect(wrapper.findComponent({ name: 'ElSelect' }).exists()).toBe(false)
    expect(wrapper.findComponent(TablePagination).exists()).toBe(false)
    expect(wrapper.getComponent({ name: 'VxeTable' }).props('data')).toEqual([history[0]])
    await wrapper.setProps({ history: [] })
    expect(wrapper.getComponent({ name: 'VxeTable' }).props('data')).toEqual([])
    wrapper.unmount()
  })
})
