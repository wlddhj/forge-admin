import type { McpTool } from '@/api/ai/mcp'

/** 仅用本地规则摘要展示。原文经过后端过滤，仍属于不可信外部数据。 */
export interface GitHubTrialRow {
  id: string
  text: string
  pullNumber?: number
}

/** PR 和仓库提交的消息层级不同。无法完整识别时保留原文，不能把截断的结果当作空列表。 */
export function githubTrialRows(tool: string, method: unknown, text: string): GitHubTrialRow[] {
  const pulls = tool === 'list_pull_requests' || (tool === 'pull_request_read' && method === 'get')
  const commits = tool === 'list_commits' || (tool === 'pull_request_read' && method === 'get_commits')
  if (!pulls && !commits) return []
  let data: unknown
  try { data = JSON.parse(text) } catch { return [] }
  const items: unknown[] = Array.isArray(data) ? data : [data]
  const rows: GitHubTrialRow[] = []
  for (const item of items) {
    if (!item || typeof item !== 'object') return []
    if (pulls) {
      if (!('number' in item) || typeof item.number !== 'number' || !Number.isSafeInteger(item.number) || item.number < 1
        || !('title' in item) || typeof item.title !== 'string') return []
      rows.push({ id: '#' + item.number, text: item.title, pullNumber: item.number })
    } else {
      const entry = 'commit' in item ? item.commit : item
      if (!('sha' in item) || typeof item.sha !== 'string' || !/^[a-f0-9]{40}$/i.test(item.sha)
        || !entry || typeof entry !== 'object' || !('message' in entry) || typeof entry.message !== 'string') return []
      rows.push({ id: item.sha.slice(0, 10), text: entry.message.split('\n')[0] })
    }
  }
  return rows
}

/** 列表仅可回填同一服务、同一授权仓库的可用详情参数。保留页面上的二次主动提交。 */
export function githubPullActions(tools: McpTool[], repository: string | null | undefined, number: number) {
  const detail = tools.find(tool => tool.name === 'pull_request_read' && tool.form?.repository === repository)
  const fields = detail?.form?.schema.properties
  const rule = fields?.pullNumber
  if (!repository || !rule || rule.type !== 'integer' || !Number.isSafeInteger(number)
    || number < (rule.minimum ?? 1) || number > (rule.maximum ?? 1_000_000_000)) return []
  return ['get', 'get_commits'].filter(method => fields?.method?.enum?.includes(method))
}

/** 试查前提示带时区的时间格式。服务端仍按实际时刻校验区间。 */
export function githubCommitTimeError(since: string, until: string) {
  const invalid = [since, until].some(value => value.trim() &&
    (!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?(Z|[+-]\d{2}:\d{2})$/i.test(value) || !Number.isFinite(Date.parse(value))))
  if (invalid) return '时间需要包含时区，例如 2026-01-01T00:00:00Z。'
  return Date.parse(since) > Date.parse(until) ? '起始时间不能晚于截止时间。' : ''
}
