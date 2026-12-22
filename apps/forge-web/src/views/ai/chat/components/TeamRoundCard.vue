<template>
  <section class="round" :aria-label="'第 ' + round.round + ' 轮主管调度'">
    <header>
      <strong>{{ round.tasks.length ? '第 ' + round.round + ' 轮 · 主管分派' : '主管调度' }}</strong>
      <span v-if="round.supervisor?.state === 'SKIPPED'" class="warn">已提前收束</span>
      <span v-if="round.tasks.length > 1 && round.pool?.parallelism" class="limit">
        并行上限 {{ round.pool.parallelism }}
      </span>
      <span v-if="round.tasks.length" class="count">
        已汇报 {{ reported }} / {{ round.tasks.length }}
      </span>
      <small v-else-if="round.supervisor?.durationMs != null">{{ stepDuration(round.supervisor.durationMs) }}</small>
      <small v-else-if="round.supervisor?.state === 'RUNNING'">{{ tracking ? '分析中' : '未收到结束记录' }}</small>
    </header>
    <div v-if="round.tasks.length" class="assignments">
      <div v-for="task in round.tasks" :key="task.number" class="assignment">
        <button type="button" class="task-head" :disabled="!task.steps.length"
          :aria-expanded="expanded(task)" @click="manual[task.number] = !expanded(task)">
          <span class="ordinal">#{{ task.number }}</span>
          <span class="member">
            <strong>{{ task.name }}</strong>
            <span v-if="task.deliverable" class="deliverable">{{ task.deliverable }}</span>
            <span v-if="task.received?.length" class="received">接收自 {{ task.received.join('、') }}</span>
            <span v-else-if="task.dependsOn?.length" class="dependency">{{ dependencyText(task) }}</span>
          </span>
          <span v-if="task.tools" class="tool-count">{{ task.tools }} 次工具调用</span>
          <span class="outcome" :class="tone(task)">{{ description(task) }}</span>
          <el-icon class="arrow" :class="{ open: expanded(task) }" aria-hidden="true"><ArrowRight /></el-icon>
        </button>
        <ol v-if="expanded(task)" class="activity">
          <li v-for="step in task.steps" :key="step.seq">
            <AgentToolCard v-if="step.tool" :step="step" :active="active(task, step)" :seconds="elapsed(step)" grouped />
            <div v-else class="event">
              <span>{{ activity(task, step) }}</span>
              <DictValue v-if="step.approval" :dict-type="DICT_TYPE.AI_AGENT_TODO_STATUS" :value="step.approval" />
              <DictValue v-else-if="step.state === 'SKIPPED' || step.state === 'FAILED'"
                :dict-type="DICT_TYPE.AI_TASK_STATE" :value="step.state" />
              <small v-if="step.durationMs != null">{{ stepDuration(step.durationMs) }}</small>
              <small v-else-if="active(task, step) && elapsed(step)">已等待 {{ elapsed(step) }} 秒</small>
              <small v-else-if="step.state === 'RUNNING' && !active(task, step)">未收到结束记录</small>
            </div>
          </li>
        </ol>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, reactive } from 'vue'
import { ArrowRight } from '@element-plus/icons-vue'
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'
import { stepDuration, type AgentStep } from '../agentProgress'
import type { TeamAssignment, TeamRound } from '../teamProgress'
import AgentToolCard from './AgentToolCard.vue'

/** 只读展示一轮主管分派。tracking 仅用于实时对话，now 为父时间线共用的毫秒时钟。 */
const props = defineProps<{ round: TeamRound; tracking: boolean; now: number; waiting: boolean }>()
const manual = reactive<Record<number, boolean>>({})
const reported = computed(() => props.round.tasks.filter(task => task.reported).length)
const last = (task: TeamAssignment) => task.steps[task.steps.length - 1]
const ended = (task: TeamAssignment) => last(task)?.node === 'expert_report'
const active = (task: TeamAssignment, step: AgentStep) => props.tracking && !ended(task) && step.state === 'RUNNING'
const elapsed = (step: AgentStep) => Math.max(0, Math.floor((props.now - step.since) / 1000))
const pending = (task: TeamAssignment) => last(task)?.node === 'expert_approval'
const dependencyText = (task: TeamAssignment) => {
  const waiting = task.waitingFor?.length && !task.blocked && !task.skipped && (props.tracking || props.waiting)
  const slots = waiting ? task.waitingFor : task.dependsOn
  return (waiting ? '等待交付 ' : '依赖 ') + slots?.map(slot => '#' + slot).join('、')
}
const expanded = (task: TeamAssignment) => !!task.steps.length && (manual[task.number]
  ?? (task.failed || task.rejected || last(task)?.delivered === false || pending(task) || (props.tracking && !ended(task))))

// 成员可能在工具失败后仍交付汇报，必须同时保留两种结果。断线与终态均不能继续显示执行中。
function description(task: TeamAssignment) {
  if (last(task)?.reused) return '沿用原交付'
  if (task.rejected) return '审批驳回'
  if (task.blocked) return '已阻塞'
  if (task.skipped) return '已跳过'
  if (last(task)?.delivered === false) return '未形成交付'
  if (task.reported) return task.failed ? '已汇报 · 工具失败' : '已汇报'
  if (ended(task)) return '执行失败'
  if (pending(task)) return props.waiting || props.tracking ? '等待审批' : '已申请审批'
  if (task.waitingFor?.length && (props.tracking || props.waiting)) return '等待依赖'
  if (!props.tracking) return '暂无汇报记录'
  if (!task.steps.length) return props.round.pool?.parallelism ? '排队中' : '已分派'
  if (task.steps.some(step => step.tool && active(task, step))) return '调用工具中'
  if (last(task)?.approval === 'APPROVED') return '审批通过，继续执行'
  return '分析中'
}
function tone(task: TeamAssignment) {
  if (task.failed) return 'failed'
  if (task.rejected || task.blocked || last(task)?.delivered === false || pending(task)) return 'warn'
  if (task.reported) return 'ok'
  return props.tracking && !task.skipped ? 'running' : ''
}
function activity(task: TeamAssignment, step: AgentStep) {
  if (step.node === 'expert_handoff') {
    return step.state === 'SKIPPED' ? '前置交付缺失或当前无权接收' : '已接收前置交付'
  }
  if (step.node === 'expert_approval') return '申请工具审批'
  if (step.node === 'expert_resume') return '审批结果'
  if (step.node === 'expert_report') {
    if (step.reused) return '沿用原运行的交付，本轮未重复执行'
    if (step.state === 'SKIPPED') return '本次未选择恢复'
    if (step.state === 'FAILED') return '专家执行'
    if (task.rejected) return '已向主管反馈驳回结果'
    if (task.blocked) return '未执行，已向主管反馈'
    if (task.skipped) return '已向主管反馈跳过原因'
    if (step.delivered === false) return '结论缺失、超长或工具未成功，无法交接'
    return '汇报给主管'
  }
  return step.title
}
</script>

<style scoped lang="scss">
.round { min-width: 0; }
header, .task-head, .event { display: flex; align-items: center; gap: 4px 10px; }
header { min-height: 20px; flex-wrap: wrap; }
strong { font-weight: 550; color: var(--el-text-color-primary); }
.count, small, .tool-count, .ordinal, .limit { font-size: 12px; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }
.count, small { margin-left: auto; }
.assignments {
  margin: 8px 0 2px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
  overflow: hidden;
}
.assignment + .assignment { border-top: 1px solid var(--el-border-color-lighter); }
.task-head {
  width: 100%;
  border: 0;
  background: var(--el-fill-color-extra-light);
  color: inherit;
  text-align: left;
  padding: 10px 12px;
  font: inherit;
  cursor: pointer;
  &:disabled { cursor: default; }
  &:disabled .arrow { visibility: hidden; }
  &:enabled:hover, &:focus-visible { background: var(--el-fill-color-light); }
  &:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: -2px; }
}
.ordinal { color: var(--el-text-color-regular); }
.member { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.deliverable, .received, .dependency { display: block; font-size: 12px; line-height: 1.55; margin-top: 2px; }
.dependency { color: var(--el-text-color-secondary); }
.deliverable { color: var(--el-text-color-regular); }
.received { color: var(--el-color-primary-dark-2); }
.outcome { font-size: 12px; }
.arrow { color: var(--el-text-color-secondary); font-size: 12px; }
.open { transform: rotate(90deg); }
.ok { color: var(--el-color-success-dark-2); }
.running { color: var(--el-color-primary); }
.warn { color: var(--el-color-warning-dark-2); }
.failed { color: var(--el-color-danger); }
.activity { list-style: none; padding: 7px 12px; margin: 0; }
.activity li { padding: 3px 0; }
.event { flex-wrap: wrap; padding-left: 4px; font-size: 12px; }
.event::before { content: ''; height: 6px; width: 6px; border-radius: 50%; background: var(--el-border-color-darker); }
@container process (max-width: 420px) {
  .task-head { padding: 9px 8px; gap: 6px; }
  .activity { padding: 4px 7px; }
  .tool-count { display: none; }
  .outcome { max-width: 42%; text-align: right; }
}
@container process (max-width: 310px) {
  .task-head { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; row-gap: 1px; }
  .outcome { grid-column: 2; max-width: none; text-align: left; }
  .arrow { grid-column: 3; grid-row: 1 / 3; }
}
</style>
