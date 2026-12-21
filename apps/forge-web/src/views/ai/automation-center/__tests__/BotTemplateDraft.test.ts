import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage, ElMessageBox } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { DraftInput, DraftPage } from '@/api/ai/botTemplateDraft'
import AutomationCreateDialog from '../components/AutomationCreateDialog.vue'

const api = vi.hoisted(() => ({
  templates: vi.fn(), list: vi.fn(), detail: vi.fn(), save: vi.fn(), remove: vi.fn(), hasPermission: vi.fn()
}))
vi.mock('@/directives/permission', () => ({ hasPermission: api.hasPermission }))
vi.mock('@/api/ai/bot', () => ({ botApi: api }))
vi.mock('@/api/ai/botTemplateDraft', () => ({ draftApi: api }))

const key = '9007199254740999'
const original = { code: 'local', name: '流程积压巡检', toolName: '积压统计', description: '查询排名',
  capabilities: { serviceIdentity: false, reportable: true } }
const input: DraftInput = {
  name: '重点巡检', sourceCode: 'local', description: '关注超限', revision: 7,
  rules: { topN: 5, tools: [], attention: 20, critical: 50, focus: '核对积压首项', title: '日报',
    overview: true, details: false, advice: true }
}
const data: DraftPage = {
  sources: [
    { code: 'local', name: '积压统计', profile: { maxRank: 10, scope: '近七天', lists: [], example: '核对排名' } },
    { code: 'remote', name: 'GitHub', profile: { maxRank: 0, scope: '仅抽样', example: '核对列表',
      lists: [{ code: 'list_issues', label: 'Issue 列表' }, { code: 'list_commits', label: '提交记录' }] } }
  ],
  list: [{ id: key, name: input.name, description: input.description, sourceCode: input.sourceCode,
    revision: 7, updateTime: 1797897600 }], total: 1
}
let wrapper: VueWrapper
async function show(templatesOnly = true) {
  wrapper = mount(AutomationCreateDialog, {
    props: { modelValue: true, templatesOnly, canViewBots: true, canCreateJob: false },
    global: { plugins: [ElementPlus], stubs: {
      ElDialog: { props: ['modelValue'], template: '<div v-if="modelValue"><slot/><slot name="footer"/></div>' },
      TablePagination: true
    } }
  })
  await flushPromises()
}
async function click(label: string) {
  const button = wrapper.findAll('button').find(b => b.text().startsWith(label))
  if (!button) throw new Error('缺少按钮 ' + label)
  await button.trigger('click')
  await flushPromises()
}
beforeEach(() => {
  vi.resetAllMocks()
  api.hasPermission.mockReturnValue(true)
  api.templates.mockResolvedValue([original])
  api.list.mockResolvedValue(data)
  api.detail.mockImplementation(async () => structuredClone(input))
  api.save.mockResolvedValue('12')
})
afterEach(() => {
  wrapper?.unmount()
  vi.restoreAllMocks()
  ElMessage.closeAll()
})

describe('租户岗位模板草稿', () => {
  it('新建任务入口不加载草稿，普通岗位权限不能查看草稿', async () => {
    await show(false)
    expect(api.list).not.toHaveBeenCalled()
    await click('流程积压巡检')
    expect(wrapper.emitted('bot')?.[0][0]).toEqual({ code: 'local', templates: [original] })
    wrapper.unmount()
    api.hasPermission.mockImplementation((code: string) => !code.includes('bot-template'))
    await show()
    expect(wrapper.text()).not.toContain('租户草稿')
    expect(api.list).not.toHaveBeenCalled()
  })

  it('可从系统模板生成独立草稿，未选择栏目时不保存', async () => {
    await show()
    await click('复制为草稿')
    expect(wrapper.get('.wizard input').element).toHaveProperty('value', '流程积压巡检（副本）')
    await click('下一步')
    await click('下一步')
    expect(wrapper.get('.wizard textarea').element).toHaveProperty('value', '核对排名')
    await click('下一步')
    for (const field of wrapper.findAll('.fields input')) await field.setValue(false)
    await click('保存草稿')
    expect(api.save).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('请至少选择一个输出栏目')
    await wrapper.get('.fields input').setValue(true)
    await click('保存草稿')
    expect(api.save).toHaveBeenCalledWith(undefined, expect.objectContaining({ revision: 0, sourceCode: 'local',
      rules: expect.objectContaining({ topN: 10, tools: [], overview: true, details: false, advice: false }) }),
    expect.any(AbortSignal))
    expect(wrapper.emitted('bot')).toBeUndefined()
    expect(wrapper.text()).toContain('重点巡检')
  })

  it('复制租户草稿后切换来源，清除本地参数，空列表校验随输入恢复', async () => {
    await show()
    await click('租户草稿')
    await click('复制')
    expect(api.detail).toHaveBeenCalledWith(key, expect.any(AbortSignal))
    await click('下一步')
    await click('GitHub')
    await click('下一步')
    expect(wrapper.text()).toContain('请至少选择一个列表')
    await wrapper.get('.wizard .el-checkbox input').setValue(true)
    expect(wrapper.text()).not.toContain('请至少选择一个列表')
    await click('下一步')
    await click('下一步')
    await click('保存草稿')
    expect(api.save).toHaveBeenCalledWith(undefined, expect.objectContaining({ name: '重点巡检（副本）',
      revision: 0, sourceCode: 'remote', rules: expect.objectContaining({ tools: ['list_issues'],
        topN: null, attention: null, critical: null, focus: '核对列表' }) }), expect.any(AbortSignal))
  })

  it('编辑使用详情版本，冲突保留输入且不以新版本自动覆盖', async () => {
    api.save.mockRejectedValueOnce(new Error('草稿已变更'))
    api.detail.mockResolvedValueOnce({ ...input, revision: 8 })
    await show()
    await click('租户草稿')
    await click('编辑')
    await wrapper.get('.wizard input').setValue('修改后的标题')
    await click('下一步')
    await click('下一步')
    await click('下一步')
    await click('保存草稿')
    expect(api.save).toHaveBeenCalledTimes(1)
    expect(api.save).toHaveBeenCalledWith(key, expect.objectContaining({ revision: 8, name: '修改后的标题' }),
      expect.any(AbortSignal))
    expect(wrapper.get('.wizard').text()).toContain('草稿已变更')
    expect(wrapper.get('.review').text()).toContain('修改后的标题')
  })

  it('只读用户能查看详情，不能复制、修改、删除或用草稿建岗', async () => {
    api.hasPermission.mockImplementation((code: string) => code.endsWith(':query'))
    await show()
    await click('租户草稿')
    expect(wrapper.text()).not.toMatch(/新建模板|新建岗位|复制|编辑|删除/)
    await click('查看')
    expect(wrapper.text()).toContain('核对积压首项')
    expect(wrapper.text()).not.toContain('保存草稿')
    expect(wrapper.emitted('bot')).toBeUndefined()
  })

  it('切换租户销毁弹窗后，迟到的删除确认不能写入新租户', async () => {
    let confirm!: () => void
    vi.spyOn(ElMessageBox, 'confirm').mockImplementation(() => new Promise(resolve => {
      confirm = () => resolve('confirm' as Awaited<ReturnType<typeof ElMessageBox.confirm>>)
    }))
    await show()
    await click('租户草稿')
    await click('删除')
    await wrapper.setProps({ modelValue: false })
    confirm()
    await flushPromises()
    expect(api.remove).not.toHaveBeenCalled()
  })
})
