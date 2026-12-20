import type { McpService, McpTool } from '@/api/ai/mcp'

/** 新增服务时的公开预设。不得包含令牌或其他用户的授权范围。 */
export interface McpPreset {
  label: string
  name: string
  code: string
  endpoint: string
}

/** 仅负责本地显示和录入提示。工具契约、权限及核验地址均由后端决定。 */
interface McpViewAdapter {
  id: string
  name: string
  host: string
  timeoutSeconds: number
  maxKiB: number
  presets?: McpPreset[]
  repository?: {
    applies: (tool: McpTool) => boolean
    valid: (value: string) => boolean
    placeholder: string
    hint: string
    example: string
    publicRead: boolean
  }
  labels?: Record<string, string>
  order?: string[]
  hints?: Record<string, string>
}

const githubHost = 'api.githubcopilot.com'
const github: McpViewAdapter = {
  id: 'github', name: 'GitHub', host: githubHost, timeoutSeconds: 20, maxKiB: 512,
  presets: [
    { label: 'Issues', name: 'GitHub Issues', code: 'GITHUB_ISSUES', endpoint: 'https://' + githubHost + '/mcp/x/issues/readonly' },
    { label: '拉取请求（PR）', name: 'GitHub PR', code: 'GITHUB_PULL_REQUESTS', endpoint: 'https://' + githubHost + '/mcp/x/pull_requests/readonly' },
    { label: '仓库提交', name: 'GitHub Repos', code: 'GITHUB_REPOS', endpoint: 'https://' + githubHost + '/mcp/x/repos/readonly' }
  ],
  repository: {
    applies: tool => !!tool.form?.github,
    valid: value => /^[a-zA-Z0-9][a-zA-Z0-9-]{0,38}\/[a-zA-Z0-9_.-]{1,100}$/.test(value) && !/\/\.{1,2}$/.test(value),
    placeholder: '所有者/仓库名，例如 github/github-mcp-server',
    hint: '请只填 GitHub 仓库地址中 github.com/ 后的所有者和仓库名。',
    example: 'owner/repo',
    publicRead: true
  },
  labels: {
    method: '读取内容', issue_number: 'Issue 编号', pullNumber: '拉取请求编号', state: '状态', labels: '标签',
    orderBy: '排序字段', direction: '顺序', perPage: '每页数量（最多 20）', page: '页码', after: '下一页游标',
    since: '起始时间', until: '截止时间', sha: '分支或提交', author: '提交人', path: '文件路径',
    base: '目标分支', head: '来源分支', sort: '排序'
  },
  order: ['issue_number', 'pullNumber', 'method', 'state', 'labels', 'base', 'head', 'sort', 'direction', 'sha',
    'author', 'path', 'since', 'until', 'page', 'perPage'],
  hints: {
    after: '首次查询留空，翻页时填 endCursor', since: '例如 2026-01-01T00:00:00Z', until: '例如 2026-01-31T23:59:59Z',
    base: '目标分支，如 main', head: '用户或组织:分支，如 octocat:feature', sha: '分支、标签或提交 SHA',
    author: 'GitHub 用户名', path: '仓库内路径，如 src/index.ts'
  }
}
const adapters = [github]

// 只翻译已有的协议选项。试查和审批保留原值，不据此扩充后端下发的可选项。
const githubOptions: Record<string, Record<string, string>> = {
  method: { get: '详情', get_commits: 'PR 内提交', get_files: '变更文件', get_reviews: '评审记录', get_comments: '评论', get_labels: '标签' },
  state: { open: '开放', closed: '已关闭', all: '全部' },
  sort: { created: '创建时间', updated: '更新时间', popularity: '热度', 'long-running': '长期未关闭' },
  direction: { asc: '升序', desc: '降序' }
}

/** 原样保留未知服务和未知选项，避免管理端误解远程参数含义。 */
export function mcpOptionLabel(id: string | null | undefined, key: string, value: string | boolean) {
  const raw = String(value)
  const options = id === 'github' && Object.prototype.hasOwnProperty.call(githubOptions, key) ? githubOptions[key] : undefined
  return options && Object.prototype.hasOwnProperty.call(options, raw) ? options[raw] + ' · ' + raw : raw
}

/** 对话审批只使用本地适配器的中文字段名。未适配字段原样展示，不能丢失待确认参数。 */
export function mcpParameterLabel(id: string | null | undefined, field: string) {
  const labels = adapters.find(adapter => adapter.id === id)?.labels
  return labels && Object.prototype.hasOwnProperty.call(labels, field) ? labels[field] : field
}

/** 已保存服务按后端标识选择展示规则，避免依赖仅登记人员可见的地址。仅旧版接口缺少标识时兼容历史表单。 */
export function mcpViewAdapter(row: McpService) {
  if (row.adapter != null) return adapters.find(adapter => adapter.id === row.adapter)
  return row.tools.some(tool => tool.form?.github) ? github : undefined
}

/** 新建或编辑时按完整 HTTPS 主机提示默认秒数。最终生效值以服务端为准。 */
export function mcpDefaultTimeout(endpoint: string) {
  try {
    const url = new URL(endpoint.trim())
    if (url.protocol === 'https:' && !url.port && !url.username && !url.password && !url.search && !url.hash) {
      return adapters.find(adapter => adapter.host === url.hostname)?.timeoutSeconds ?? 6
    }
  } catch {
    // 地址尚未填写完整时沿用普通服务默认值。
  }
  return 6
}

/** 可供新建弹窗使用的公开只读预设。 */
export const mcpPresets = adapters.flatMap(adapter => adapter.presets ?? [])

/** 展示专用服务的整轮响应大小限制，单位为 KiB。 */
export const mcpResponseLimits = adapters.map(adapter => adapter.name + ' 官方服务最多 ' + adapter.maxKiB + ' KiB').join('，')
