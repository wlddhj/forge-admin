import { ElMessage, ElMessageBox } from 'element-plus'
import { agentJobApi } from '@/api/ai/agent'
import type { AutomationRow } from '@/api/ai/automationCenter'
import { botApi } from '@/api/ai/bot'
import { executionPrompt } from '../bot/executionPrompt'

/**
 * 仅在确认后调用对应来源的原写接口。切换租户、账号或权限时 signal 失效，迟到的确认无法触发新请求。
 * 返回 true 表示当前会话已成功提交，需要刷新列表。运行窗口与去重规则均由原服务决定。
 */
export async function submitPlan(row: AutomationRow, action: 'run' | 'toggle' | 'remove', signal: AbortSignal) {
  const confirm = async (title: string, message: string) => {
    const accepted = await ElMessageBox.confirm(message, title,
      { confirmButtonText: title, cancelButtonText: '取消', type: action === 'remove' ? 'warning' : undefined })
      .then(() => true, () => false)
    return accepted && !signal.aborted
  }
  if (signal.aborted) return false
  if (row.kind === 'BOT') {
    if (action === 'remove') return false
    const trial = action === 'run'
    const enable = row.bot.state === 'PAUSED'
    const title = trial ? '手动试跑' : enable ? '启用周期巡检' : '暂停周期巡检'
    if (!await confirm(title, executionPrompt(row.bot, trial, enable))) return false
    if (trial) await botApi.trial(row.bot)
    else await botApi.toggle(row.bot, enable)
  } else {
    const job = row.job
    if (action === 'run') {
      if (!await confirm('提交执行', '将按当前租户执行「' + job.jobName + '」，不使用个人身份。模型调用可能产生费用。')) return false
      await agentJobApi.submit(job.id)
    } else if (action === 'remove') {
      if (!await confirm('删除任务', '确定删除「' + job.jobName + '」并移除调度吗？已完成的执行记录将保留。')) return false
      await agentJobApi.remove(job.id)
    } else {
      const stop = job.status === 1
      if (!await confirm(stop ? '停止定时任务' : '启用定时任务', stop
        ? '停止后会取消排队中的周期任务。已开始的执行可在记录中单独取消。'
        : '将按 ' + job.cronExpression + ' 周期执行「' + job.jobName + '」，可能产生模型费用。')) return false
      await agentJobApi.changeStatus(job.id, stop ? 0 : 1)
    }
  }
  if (signal.aborted) return false
  if (action !== 'run') ElMessage.success(action === 'remove' ? '已删除任务' : '已更新调度状态')
  return true
}
