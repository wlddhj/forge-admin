import type { BotJob } from '@/api/ai/bot'

/** 旧岗位入口与自动化中心共用确认文案。确认前区分两类巡检的查询范围、用量和结果可见性，暂停时仅取消周期尝试。 */
export function executionPrompt(row: BotJob, trial: boolean, enable: boolean) {
  const { serviceIdentity, reportable } = row.capabilities ?? {}
  if (!trial && !enable) {
    return '暂停后停止定时执行，同时取消进行中的周期巡检。手动试跑不受影响。'
      + (reportable ? '尚未投递的周期汇报也将失效。' : '已计入的调用和模型用量仍会保留。')
  }
  const schedule = '从下一个 ' + row.firstTime + ' 开始，每 ' + row.intervalHours + ' 小时执行一次。每日最多 ' + row.dailyLimit + ' 次。'
  if (serviceIdentity) {
    return (trial ? '本次将' : schedule + '每轮将') + '使用服务身份 #' + row.identityId + ' 的 v' + row.identityRevision
      + ' 授权，每项工具查询一条，分别计入 MCP 额度。全部成功后调用模型并计入岗位额度，可能产生费用。结果仅本人可见。'
  }
  return trial
    ? '将按本人当前权限执行「' + row.templateName + '」，调用模型并占用 1 次额度，可能产生费用。同一分钟重复触发不会重复执行。'
    : schedule + '可能产生模型费用。' + (reportable ? '已配置的汇报规则会在成功后自动提审。' : '结果仅本人可见。')
}
