import { DOMWrapper, flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { McpService, McpTool } from '@/api/ai/mcp'
import McpServiceDialog from '../components/McpServiceDialog.vue'
import McpTrialDialog from '../components/McpTrialDialog.vue'
import { mcpOptionLabel } from '../adapters'
import { githubTrialRows } from '../githubTrial'

const api = vi.hoisted(() => ({ trial: vi.fn(), save: vi.fn() }))
vi.mock('@/api/ai/mcp', () => ({ mcpApi: api }))
vi.mock('@/api/workflow/callback', () => ({ callbackApi: { page: vi.fn() } }))
vi.mock('@/directives/permission', () => ({ hasPermission: (key: string) => key === 'ai:mcp:debug' }))

const global = { plugins: [ElementPlus] }
// 让 Element Plus 使用真实的弹窗传送目标，确保切换下拉框时仍在同一个页面内查找控件。
const page = new DOMWrapper(document.body)
const repository = 'acme/demo'
const perPage = { type: 'integer', default: 5, maximum: 20 } as const
const list: McpTool = {
  name: 'list_pull_requests', title: '拉取请求列表', reason: null,
  form: { github: true, repository, agentCode: 'mcp_list',
    schema: { required: [], properties: { base: { type: 'string' }, perPage } } }
}
const detail: McpTool = {
  name: 'pull_request_read', title: '拉取请求详情', reason: null,
  form: { github: true, repository, agentCode: 'mcp_read', schema: { required: ['method', 'pullNumber'],
    properties: { pullNumber: { type: 'integer', minimum: 1 }, method: { type: 'string', enum: ['get', 'get_commits'] },
      perPage, after: { type: 'string' } } } }
}
const commits: McpTool = {
  name: 'list_commits', title: '提交记录', reason: null,
  form: { github: true, repository, agentCode: 'mcp_commits', schema: { required: [], properties: {
    sha: { type: 'string' }, since: { type: 'string' }, until: { type: 'string' }, perPage
  } } }
}
const sha = '1234567890'.repeat(4)
const pulls = { success: true, message: JSON.stringify([{ number: 42, title: '<b>待评审</b>', repo: 'other' }]) }

let wrapper: VueWrapper
const button = (label: string) => page.findAll('button').find(item => item.text() === label)!
async function openTrial(tools: McpTool[], grants = tools.map(tool => tool.name)) {
  const row: McpService = {
    id: '1', code: 'GITHUB', name: 'GitHub', adapter: 'github', tools, grants, revision: 3,
    endpoint: null, callbackId: null, checkedAt: 100
  }
  wrapper = mount(McpTrialDialog, { props: { modelValue: true, row }, global })
  await flushPromises()
  return row
}
async function submit() {
  await button('开始试查').trigger('click')
  await flushPromises()
}

afterEach(() => {
  wrapper?.unmount()
  ElMessage.closeAll()
  vi.resetAllMocks()
})

describe('GitHub 只读服务预设与试查', () => {
  it.each([
    ['Issues', 'GITHUB_ISSUES', 'issues'],
    ['拉取请求（PR）', 'GITHUB_PULL_REQUESTS', 'pull_requests'],
    ['仓库提交', 'GITHUB_REPOS', 'repos']
  ])('只填入 %s 公开地址，填写令牌后禁用切换', async (label, code, path) => {
    wrapper = mount(McpServiceDialog, { props: { modelValue: true }, global })
    await flushPromises()
    await button(label).trigger('click')
    expect(page.text()).toContain('留空默认 20 秒')
    expect(api.save).not.toHaveBeenCalled()
    await page.get('input[type=password]').setValue('test-token')
    expect(page.findAll('.presets button:disabled')).toHaveLength(3)
    await button('保存服务').trigger('click')
    await flushPromises()
    expect(api.save).toHaveBeenCalledWith(undefined, expect.objectContaining({
      code, endpoint: 'https://api.githubcopilot.com/mcp/x/' + path + '/readonly', token: 'test-token', callbackId: null
    }))
  })

  it.each([['填入详情', 'get'], ['填入 PR 内提交', 'get_commits']])('%s 只回填允许的参数，确认前不查询', async (label, method) => {
    const row = await openTrial([list, detail])
    api.trial.mockResolvedValueOnce(pulls).mockResolvedValueOnce({
      success: true, message: JSON.stringify(method === 'get' ? { number: 42, title: '详情' } : [{ sha, message: '提交主题\n正文' }])
    })
    await page.get('input[placeholder="目标分支，如 main"]').setValue('main')
    await submit()
    expect(api.trial).toHaveBeenCalledWith(row, list.name, { base: 'main', perPage: 5 }, expect.any(AbortSignal))
    expect(page.get('.summary').text()).toContain('#42')
    expect(page.find('.summary b').exists()).toBe(false)
    await button(label).trigger('click')
    await flushPromises()
    expect(api.trial).toHaveBeenCalledTimes(1)
    expect(page.text()).not.toContain('下一页游标')
    expect(page.text()).not.toContain('待评审')
    await submit()
    expect(api.trial).toHaveBeenLastCalledWith(row, detail.name, { pullNumber: 42, method, perPage: 5 }, expect.any(AbortSignal))
    expect(page.get('.summary').text()).toContain(method === 'get' ? '详情' : '提交主题')
    expect(page.find('.actions').exists()).toBe(false)
  })

  it('无详情授权、换仓或未开放方法时不提供对应回填操作', async () => {
    const row = await openTrial([list, detail], [list.name])
    api.trial.mockResolvedValue(pulls)
    await submit()
    expect(page.find('.actions').exists()).toBe(false)
    const other = { ...detail, form: { ...detail.form!, repository: 'acme/other' } }
    await wrapper.setProps({ row: { ...row, tools: [list, other], grants: [list.name, detail.name] } })
    await submit()
    expect(page.find('.actions').exists()).toBe(false)
    const read = { ...detail, form: { ...detail.form!, schema: { ...detail.form!.schema, properties: {
      ...detail.form!.schema.properties, method: { type: 'string', enum: ['get'] }
    } } } }
    await wrapper.setProps({ row: { ...row, tools: [list, read], grants: [list.name, detail.name] } })
    await submit()
    expect(button('填入 PR 内提交')).toBeUndefined()
    expect(button('填入详情')).toBeDefined()
  })

  it('仓库提交按时区校验时间范围，结果展示嵌套的提交主题', async () => {
    const row = await openTrial([commits])
    api.trial.mockResolvedValue({ success: true, message: JSON.stringify([{ sha, commit: { message: '仓库主题\n正文' } }]) })
    const since = page.get('input[placeholder="例如 2026-01-01T00:00:00Z"]')
    const until = page.get('input[placeholder="例如 2026-01-31T23:59:59Z"]')
    await since.setValue('2026-01-01')
    expect(button('开始试查').attributes('disabled')).toBeDefined()
    await since.setValue('2026-01-01T08:00:00+08:00')
    await until.setValue('2025-12-31T23:59:59Z')
    expect(page.text()).toContain('起始时间不能晚于截止时间')
    expect(api.trial).not.toHaveBeenCalled()
    await until.setValue('2026-01-01T01:00:00Z')
    await submit()
    expect(api.trial).toHaveBeenCalledWith(row, commits.name,
      { perPage: 5, since: '2026-01-01T08:00:00+08:00', until: '2026-01-01T01:00:00Z' }, expect.any(AbortSignal))
    expect(page.get('.summary').text()).toContain('1234567890仓库主题')
    expect(page.get('pre').text()).toContain('正文')
  })

  it('不解析截断的结果或异常编号，未知参数保持原值', () => {
    expect(githubTrialRows(list.name, undefined, pulls.message + '…')).toEqual([])
    expect(githubTrialRows(list.name, undefined, '[{"number":1.5,"title":"bad"}]')).toEqual([])
    expect(mcpOptionLabel('github', 'method', 'get_commits')).toBe('PR 内提交 · get_commits')
    expect(mcpOptionLabel('generic', 'method', 'get_commits')).toBe('get_commits')
    expect(mcpOptionLabel('github', 'method', 'constructor')).toBe('constructor')
  })
})
