<template>
  <section v-if="visible" class="agent-timeline" :aria-label="isTeam ? '团队协作过程' : 'Agent 执行过程'">
    <button class="process-toggle" type="button" :aria-expanded="open" @click="toggle">
      <el-icon :class="{ spinning: tracking }" aria-hidden="true">
        <component :is="tracking ? Loading : Operation" />
      </el-icon>
      <span class="heading">{{ isTeam ? '团队协作' : '执行过程' }}</span>
      <span class="summary" :class="{ waiting: state === 'WAITING', warn: state === 'FAILED' || (state === 'DONE' && hasIssues) }"
        aria-live="polite">{{ summary }}</span>
      <el-icon class="chevron" :class="{ open }" aria-hidden="true"><ArrowRight /></el-icon>
    </button>
    <div v-if="open" class="process-body">
      <ol v-if="steps.length">
        <li v-for="step in process.items" :key="'tasks' in step ? 'round-' + step.round : step.seq"
          :class="{ tool: 'tool' in step && step.tool }">
          <template v-if="'tasks' in step">
            <el-icon class="marker leader" aria-hidden="true"><UserFilled /></el-icon>
            <TeamRoundCard :round="step" :tracking="tracking" :now="now" :waiting="state === 'WAITING'" />
          </template>
          <template v-else>
            <el-icon class="marker" :class="tone(step)" aria-hidden="true">
              <component :is="icon(step)" />
            </el-icon>
            <AgentToolCard v-if="step.tool" :step="step" :active="active(step)" :seconds="elapsed(step)" />
            <div v-else class="node">
              <span class="step-title">{{ step.title }}</span>
              <span v-if="step.synthesis" class="detail" :class="{ warn: step.synthesis.attention }">
                {{ step.synthesis.text }}
              </span>
              <span v-if="step.cacheHit" class="detail">缓存命中</span>
              <span v-if="step.state === 'INTERRUPTED'" class="detail">已提交</span>
              <span v-else-if="(step.state === 'RUNNING' && !tracking) || step.state === 'UNKNOWN'" class="detail">未收到结束记录</span>
              <DictValue v-else-if="step.state === 'FAILED' || step.state === 'SKIPPED'"
                :dict-type="DICT_TYPE.AI_TASK_STATE" :value="step.state" />
              <span v-if="step.firstDeltaMs != null" class="detail">首个片段 {{ stepDuration(step.firstDeltaMs) }}</span>
              <span v-if="step.durationMs != null" class="time">{{ stepDuration(step.durationMs) }}</span>
              <span v-else-if="active(step) && elapsed(step)" class="time">已等待 {{ elapsed(step) }} 秒</span>
            </div>
          </template>
        </li>
      </ol>
      <p v-if="history === 'loading'" class="message">正在读取执行过程…</p>
      <p v-else-if="history === 'error'" class="message">
        暂时无法读取步骤。<el-button link type="primary" @click="emit('load')">重新读取</el-button>
      </p>
      <p v-else-if="!steps.length && history === 'loaded'" class="message">本轮没有已记录的步骤。</p>
    </div>
    <p v-if="state === 'LOST'" class="message waiting">暂时无法确认执行结果，请稍后查看会话记录。</p>
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ArrowRight, CircleCheckFilled, CircleCloseFilled, Clock, Loading, Operation, RemoveFilled, UserFilled } from '@element-plus/icons-vue'
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'
import AgentToolCard from './AgentToolCard.vue'
import TeamRoundCard from './TeamRoundCard.vue'
import { stepDuration, type AgentStep, type ReplyState } from '../agentProgress'
import { teamProgress } from '../teamProgress'

/** 一条回复对应一个过程。对话历史按需加载，运行详情的 snapshot 模式只展示已经归档的步骤。 */
const props = defineProps<{
  steps: AgentStep[]
  state: ReplyState
  history?: 'idle' | 'loading' | 'loaded' | 'error'
  syncing?: boolean
  team?: boolean
  snapshot?: boolean
}>()
const emit = defineEmits<{ load: [] }>()
const process = computed(() => teamProgress(props.steps))
const isTeam = computed(() => props.team || process.value.team)
const manual = ref<boolean>()
const tracking = computed(() => props.state === 'RUNNING' && !props.syncing && !props.snapshot)
const failed = computed(() => props.steps.filter(step => step.state === 'FAILED').length)
const synthesis = computed(() => props.steps.find(step => step.synthesis)?.synthesis)
const hasIssues = computed(() => failed.value > 0 || process.value.blocked > 0 || synthesis.value?.attention)
const visible = computed(() => props.steps.length || props.history || props.state !== 'DONE')
const open = computed(() => manual.value ?? (props.snapshot || (props.history !== 'idle'
  && (props.state !== 'DONE' || hasIssues.value || props.history === 'error'))))
const active = (step: AgentStep) => tracking.value && step.state === 'RUNNING'
const summary = computed(() => {
  const { total, reported, waiting, dependent, blocked } = process.value
  const blockedText = blocked ? ' · ' + blocked + ' 项阻塞' : ''
  if (props.syncing) return '正在同步执行记录'
  if (props.state === 'WAITING' && waiting) {
    return waiting + ' 项分派等待审批' + (dependent ? ' · ' + dependent + ' 项等待依赖' : '') + blockedText
  }
  if (props.state === 'WAITING') return '等待人工确认'
  if (props.snapshot && props.state === 'RUNNING') return '运行中 · 仅显示已归档步骤'
  if (tracking.value) {
    if (total && reported < total && !props.steps.some(step => step.node === 'summary')) {
      return '已汇报 ' + reported + ' / ' + total
    }
    const running = props.steps.filter(active)
    const last = running[running.length - 1]
    return running.length > 1 ? running.length + ' 个步骤进行中' : last?.phase || last?.title || '正在处理'
  }
  if (props.state === 'DONE' && synthesis.value) return synthesis.value.text
    + (failed.value ? ' · ' + failed.value + ' 个步骤失败' : '') + blockedText
  if (failed.value) return failed.value + ' 个步骤失败' + blockedText
  if (props.state === 'FAILED') return '本轮未能完成'
  if (props.history === 'error') return '步骤读取失败'
  if (props.steps.some(step => step.state === 'RUNNING' || step.state === 'UNKNOWN')) return '部分步骤缺少结果'
  if (!props.steps.length) return ''
  const tools = props.steps.filter(step => step.tool).length
  if (total) return '已汇报 ' + reported + ' / ' + total + blockedText
    + (tools ? ' · ' + tools + ' 次工具调用' : '')
  return props.steps.length + ' 步' + (tools ? ' · ' + tools + ' 次工具调用' : '')
})
function toggle() {
  manual.value = !open.value
  if (manual.value && props.history === 'idle') emit('load')
}

const now = ref(Date.now())
const elapsed = (step: AgentStep) => Math.max(0, Math.floor((now.value - step.since) / 1000))
// 同一气泡所有并行工具共用一个时钟，折叠、断线、等待审批和卸载均停止计时。
watch(() => open.value && props.steps.some(active), (tick, _, cleanup) => {
  if (!tick) return
  now.value = Date.now()
  const timer = window.setInterval(() => { now.value = Date.now() }, 1000)
  cleanup(() => clearInterval(timer))
}, { immediate: true })

const tone = (step: AgentStep) => active(step) ? 'spinning' : step.state === 'SUCCEEDED' ? 'ok'
  : step.state === 'FAILED' ? 'failed' : 'muted'
const icon = (step: AgentStep) => active(step) ? Loading : step.state === 'SUCCEEDED' ? CircleCheckFilled
  : step.state === 'FAILED' ? CircleCloseFilled : step.state === 'INTERRUPTED' ? Clock : RemoveFilled
</script>

<style scoped lang="scss">
.agent-timeline {
  container: process / inline-size;
  max-width: 640px;
  margin-bottom: 8px;
  font-size: 13px;
  line-height: 1.55;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
}
.process-toggle {
  display: flex;
  align-items: center;
  gap: 8px;
  max-width: 100%;
  padding: 3px 0;
  background: none;
  border: 0;
  font: inherit;
  color: inherit;
  cursor: pointer;
  &:hover, &:focus-visible { color: var(--el-color-primary); }
}
.heading { font-weight: 550; flex-shrink: 0; }
.summary { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.summary, .detail, .time, .message { color: var(--el-text-color-secondary); font-size: 12px; }
.chevron { transition: transform .18s; }
.chevron.open { transform: rotate(90deg); }
.process-body { padding: 6px 0; }
ol { margin: 0; padding: 0; list-style: none; }
li {
  position: relative;
  padding: 5px 0 5px 26px;
  &::before {
    content: '';
    position: absolute;
    left: 7px;
    top: 20px;
    bottom: -12px;
    width: 1px;
    background: var(--el-border-color);
  }
  &:last-child::before { display: none; }
}
.marker { position: absolute; left: 0; top: 8px; font-size: 15px; background: var(--el-bg-color); }
.tool .marker { top: 17px; }
.leader { color: var(--el-color-primary); }
.node { display: flex; align-items: baseline; gap: 3px 10px; flex-wrap: wrap; }
.time { margin-left: auto; font-variant-numeric: tabular-nums; }
.message { margin: 3px 0; }
.waiting { color: var(--el-color-warning-dark-2); }
.ok { color: var(--el-color-success); }
.failed, .warn { color: var(--el-color-danger); }
.muted { color: var(--el-text-color-secondary); }
.spinning { animation: agent-rotate 1s linear infinite; color: var(--el-color-primary); }
@keyframes agent-rotate { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) {
  .spinning { animation: none; }
  .chevron { transition: none; }
}
</style>
