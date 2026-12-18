import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { McpService, McpTool } from '@/api/ai/mcp'
import McpToolsDialog from '../components/McpToolsDialog.vue'

const { grant, permission } = vi.hoisted(() => ({ grant: vi.fn(), permission: vi.fn() }))
vi.mock('@/api/ai/mcp', () => ({ mcpApi: { grant } }))
vi.mock('@/directives/permission', () => ({ hasPermission: permission }))

const disabled = (name: string, reason = '暂未适配'): McpTool => ({ name, title: '其他 GitHub 工具', reason })
const commits: McpTool = {
  name: 'list_commits', title: '提交记录', reason: null,
  form: { github: true, repository: 'github/github-mcp-server', agentCode: 'mcp_commits', schema: { properties: {}, required: [] } }
}
let wrapper: VueWrapper

async function openDialog(tools: McpTool[], grants: string[], manage = true, online = true, publicRead?: boolean, adapter?: string) {
  permission.mockReturnValue(manage)
  const row: McpService = {
    id: '2', name: 'GitHub Repos', code: 'GITHUB_REPOS', checkedAt: 100, revision: 3,
    endpoint: null, callbackId: null, tools, grants, publicRead, adapter
  }
  wrapper = mount(McpToolsDialog, {
    props: { modelValue: true, row, online },
    global: { plugins: [ElementPlus], stubs: { teleport: true } }
  })
  await flushPromises()
  return row
}

afterEach(() => {
  wrapper.unmount()
  ElMessage.closeAll()
  vi.resetAllMocks()
})

describe('MCP 工具授权弹窗', () => {
  it('优先展示可授权工具，相同的不可用原因只出现一次', async () => {
    await openDialog([disabled('get_commit'), commits, disabled('get_tag'), disabled('push_files', '存在写入风险')], [commits.name])
    expect(wrapper.get('.tool').text()).toContain('提交记录')
    expect(wrapper.text()).toContain('已选 1 / 1')
    const details = wrapper.get('details')
    expect(details.attributes('open')).toBeUndefined()
    expect(details.get('summary').text()).toContain('不可授权的工具（3）')
    expect(details.text().match(/暂未适配/g)).toHaveLength(1)
    expect(details.text()).toContain('存在写入风险')
    expect(details.findAll('input:disabled')).toHaveLength(3)
  })

  it('没有可授权工具时展开原因，仅提供关闭操作', async () => {
    await openDialog([disabled('get_file_contents')], [])
    expect(wrapper.get('details').attributes('open')).toBeDefined()
    expect(wrapper.text()).toContain('get_file_contents')
    expect(wrapper.get('.el-dialog__footer').text()).toBe('关闭')
  })

  it('长列表支持搜索，保存仍提交被筛选隐藏的勾选项', async () => {
    const tools = Array.from({ length: 8 }, (_, i) => ({ name: 'get_item_' + i, title: '商品 ' + i, reason: null }))
    const row = await openDialog(tools, ['get_item_6'])
    expect(wrapper.get('.tool').text()).toContain('商品 6')
    const search = wrapper.get('input[aria-label="搜索只读工具"]')
    await search.setValue('GET_ITEM_2')
    await wrapper.get('.tool input').setValue(true)
    await search.setValue('没有匹配项')
    expect(wrapper.text()).toContain('已选 2 / 8')
    expect(wrapper.find('.tool').exists()).toBe(false)
    await wrapper.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(grant).toHaveBeenCalledWith(row, ['get_item_6', 'get_item_2'])
  })

  it('查看权限只能核对仓库和授权，不能编辑或保存', async () => {
    await openDialog([commits], [commits.name], false, true, true)
    expect(wrapper.text()).toContain('已授权 1 / 1')
    expect(wrapper.get('#mcp-repository').attributes('disabled')).toBeDefined()
    expect(wrapper.get('.tool input').attributes('disabled')).toBeDefined()
    expect(wrapper.get('.public-read input').attributes('disabled')).toBeDefined()
    expect(wrapper.get('.el-dialog__footer').text()).toBe('关闭')
  })

  it('根据后端适配标识显示仓库入口，登记地址只对登记人员可见', async () => {
    const row = await openDialog([commits], [commits.name], true, true, false, 'github')
    expect(row.endpoint).toBeNull()
    expect(wrapper.find('#mcp-repository').exists()).toBe(true)
    expect(wrapper.find('.public-read').exists()).toBe(true)
  })

  it.each(['generic', 'unknown'])('明确指定 %s 适配时不会从旧表单推断 GitHub 权限', async adapter => {
    await openDialog([commits], [commits.name], true, true, false, adapter)
    expect(wrapper.find('#mcp-repository').exists()).toBe(false)
    expect(wrapper.find('.public-read').exists()).toBe(false)
  })

  it('公开仓库默认关闭，明确申请后核验失败保留表单供修改', async () => {
    const row = await openDialog([commits], [commits.name], true, true, false)
    const box = wrapper.get('.public-read input')
    expect((box.element as HTMLInputElement).checked).toBe(false)
    await box.setValue(true)
    expect(wrapper.text()).toContain('匿名向 GitHub 核验仓库')
    grant.mockRejectedValueOnce(new Error('暂时无法核验'))
    await wrapper.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(grant).toHaveBeenCalledWith(row, [commits.name], 'github/github-mcp-server', true)
    expect(wrapper.emitted('success')).toBeUndefined()
    expect(wrapper.emitted('update:modelValue')).toBeUndefined()
    await wrapper.get('#mcp-repository').setValue('octocat/Hello-World')
    await flushPromises()
    expect((wrapper.get('.public-read input').element as HTMLInputElement).checked).toBe(false)
    await wrapper.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(grant).toHaveBeenLastCalledWith(row, [commits.name], 'octocat/Hello-World', false)
  })

  it('服务停用后可只撤销部分工具，保留原仓库其他工具的免审批资格', async () => {
    const issues = { ...commits, name: 'list_issues', title: 'Issue 列表' }
    const row = await openDialog([commits, issues], [commits.name, issues.name], true, false, true)
    await wrapper.get('.tool input').setValue(false)
    expect(wrapper.text()).toContain('仅撤销未选工具，无需联网')
    await wrapper.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(grant).toHaveBeenCalledWith(row, [issues.name], 'github/github-mcp-server', true)
  })

  it('服务停用后允许关闭免审批，并提示旧绑定将失效', async () => {
    const row = await openDialog([commits], [commits.name], true, false, true)
    await wrapper.get('.public-read input').setValue(false)
    expect(wrapper.text()).toContain('旧工具绑定将失效')
    await wrapper.get('.el-button--primary').trigger('click')
    await flushPromises()
    expect(grant).toHaveBeenCalledWith(row, [commits.name], 'github/github-mcp-server', false)
  })

  it('保存期间锁定工具和仓库，避免提交后继续修改选择', async () => {
    await openDialog([commits], [commits.name])
    let finish!: () => void
    grant.mockReturnValueOnce(new Promise<void>(resolve => { finish = resolve }))
    await wrapper.get('#mcp-repository').setValue('octocat/Hello-World')
    await wrapper.get('.el-button--primary').trigger('click')
    expect(wrapper.get('.tool input').attributes('disabled')).toBeDefined()
    expect(wrapper.get('#mcp-repository').attributes('disabled')).toBeDefined()
    finish()
    await flushPromises()
    expect(wrapper.emitted('success')).toHaveLength(1)
  })

  it('停用时仍可撤销已有授权，不能勾选新工具', async () => {
    const row = await openDialog([commits, { name: 'list_issues', title: 'Issue 列表', reason: null }], [commits.name], true, false)
    const boxes = wrapper.findAll('.tool input')
    expect(boxes[1].attributes('disabled')).toBeDefined()
    await boxes[0].setValue(false)
    await wrapper.get('.el-button--danger').trigger('click')
    await flushPromises()
    expect(grant).toHaveBeenCalledWith(row, [])
  })
})
