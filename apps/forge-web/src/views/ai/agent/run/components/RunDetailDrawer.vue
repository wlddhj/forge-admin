<template>
  <el-drawer v-model="visible" :title="`运行 #${run?.id} 步骤明细`" :size="isMobile ? '100%' : '62%'" append-to-body destroy-on-close>
    <div v-if="run" class="run-summary">
      <div>
        <dict-value :dict-type="DICT_TYPE.AI_AGENT_RUN_STATUS" :value="run.status" />
        <el-tag v-if="run.triggerType" size="small" type="info" style="margin-left: 6px">{{ triggerLabel(run.triggerType) }}</el-tag>
      </div>
      <div v-if="visible && run.triggerType === 'CONVERSATION' && run.status === 'SUCCEEDED' && run.finalAnswer && run.userId">
        <ExperienceAction :run-id="run.id" :owner-id="run.userId" />
      </div>
      <div v-if="canTrace" class="mcp-link">
        <el-button type="primary" link @click="history = true">MCP 调用记录</el-button>
      </div>
      <div v-if="canImport">
        <el-button type="primary" link @click="importing = true">加入评测集</el-button>
        <DatasetDialog v-if="importing" v-model="importing" :source-run-id="String(run.id)" />
      </div>
      <span>输入：{{ run.inputSummary || '-' }}</span>
      <div v-if="profile?.requiredPromptVersion && profile.adminPromptVersion" class="run-profile">
        <span>阶段 {{ profile.phase }}</span>
        <span>时限 {{ profile.timeoutSeconds }} 秒</span>
        <span v-if="profile.maxOutputTokens">每轮输出上限 {{ profile.maxOutputTokens }} token</span>
        <span :title="profile.requiredPromptVersion">规则版本 {{ profile.requiredPromptVersion.slice(0, 12) }}</span>
        <span :title="profile.adminPromptVersion">管理配置版本 {{ profile.adminPromptVersion.slice(0, 12) }}</span>
      </div>
      <!-- 单独对话仅有技能快照，审批后也要显示最初生效的顺序和指纹。 -->
      <div v-if="profile?.skills?.length" class="run-profile">
        <span>本轮技能</span>
        <span v-for="(skill, index) in profile.skills" :key="skill.ref" :title="skill.sha256">
          {{ index + 1 }}. {{ skill.ref }} · {{ skill.sha256.slice(0, 12) }}
        </span>
      </div>
      <div v-for="role in profile?.teamSkills" :key="role.agentId" class="run-profile">
        <span>{{ role.agentId === '0' ? '团队主管' : '专家 #' + role.agentId }}</span>
        <span v-if="!role.skills.length">未绑定</span>
        <span v-for="(skill, index) in role.skills" :key="skill.ref" :title="skill.sha256">
          {{ index + 1 }}. {{ skill.ref }} · {{ skill.sha256.slice(0, 12) }}
        </span>
      </div>
      <el-alert v-if="run.errorMsg" :title="run.errorMsg" :description="run.failureCode || undefined"
        type="error" :closable="false" show-icon />
      <span v-if="run.finalAnswer" class="final-answer">结论：{{ run.finalAnswer }}</span>
    </div>
    <!-- 团队默认展示安全摘要，原始审计仍在已获运行授权的详情内单独展开。 -->
    <template v-if="run && teamSteps.length">
      <AgentStepTimeline :key="String(run.id)" :steps="teamSteps" :state="teamState" team snapshot />
      <button type="button" class="audit-toggle" :aria-expanded="showAudit" @click="showAudit = !showAudit">
        {{ showAudit ? '收起步骤明细' : '展开步骤明细' }}
      </button>
    </template>
    <el-timeline v-if="(!teamSteps.length || showAudit) && parsedSteps.length" class="step-timeline">
      <el-timeline-item v-for="(step, i) in parsedSteps" :key="i"
        :type="step.tagType" :hollow="step.status === 'RUNNING'">
        <div class="step-card">
          <div class="step-head">
            <span class="step-title">{{ step.title }}</span>
            <el-tag v-if="step.toolName" size="small" type="warning">{{ step.toolName }}</el-tag>
            <dict-value v-if="step.risk" :dict-type="DICT_TYPE.AI_TOOL_RISK" :value="step.risk" />
            <dict-value v-if="step.approvalMode" :dict-type="DICT_TYPE.AI_TOOL_APPROVAL" :value="step.approvalMode" />
            <small v-if="step.approvalMode === 'FIRST' && step.status === 'SUCCESS' && step.approved === false">已复用同会话审批</small>
            <el-tag :type="step.tagType" size="small">{{ step.statusLabel }}</el-tag>
            <span v-if="step.durationMs" class="step-meta">{{ (step.durationMs / 1000).toFixed(1) }}s</span>
            <span v-if="step.tokens" class="step-meta">{{ step.tokens }}</span>
          </div>
          <div v-if="step.thought" class="step-thought">思考：{{ step.thought }}</div>
          <div v-for="(call, j) in step.calls" :key="j" class="step-call">
            <div class="call-name">调用工具：{{ call.tool }}</div>
            <pre class="code-block">{{ call.args }}</pre>
          </div>
          <div v-if="step.answer" class="step-answer">{{ step.answer }}</div>
          <pre v-if="step.raw" class="code-block">{{ step.raw }}</pre>
          <AgentCitations v-if="visible && step.agentId && step.citations?.length" :key="step.id"
            :agent-id="step.agentId" :step-id="step.id" :items="step.citations" />
          <div v-if="step.error" class="step-error">{{ step.error }}</div>
        </div>
      </el-timeline-item>
    </el-timeline>
    <el-empty v-else-if="!steps.length" description="无步骤记录" />
    <McpHistoryDrawer v-if="history && canTrace && run" v-model="history" :run-id="String(run.id)" />
  </el-drawer>
</template>

<script setup lang="ts">
import { DICT_TYPE } from '@/constants/dict'
import type { KnowledgeCitation, ToolApproval, ToolRisk } from '@/api/ai/agentAccess'
import { useResponsive } from '@/composables/useResponsive'
import { hasPermission } from '@/directives/permission'
import DatasetDialog from '@/views/ai/evaluation/components/DatasetDialog.vue'
import ExperienceAction from '@/views/ai/components/ExperienceAction.vue'
import McpHistoryDrawer from '@/views/ai/mcp/components/McpHistoryDrawer.vue'
import AgentCitations from './AgentCitations.vue'
import AgentStepTimeline from '@/views/ai/chat/components/AgentStepTimeline.vue'
import { recordAgentStep, type AgentStep, type ReplyState } from '@/views/ai/chat/agentProgress'
import { ref, computed } from 'vue'
import { getAgentRun, getAgentSteps } from '@/api/ai/agent'
import type { AgentRun, AgentRunStep } from '@/api/ai/agent'

defineOptions({ name: 'RunDetailDrawer' })

const { isMobile } = useResponsive()
const visible = ref(false)
const run = ref<AgentRun | null>(null)
const steps = ref<AgentRunStep[]>([])
const showAudit = ref(false)
// 运行详情可由任务中心进入，不请求仅限本人对话的进度接口，也不从审计正文推断分派关系。
const teamSteps = computed(() => {
  const result: AgentStep[] = []
  if (!run.value?.teamId) return result
  for (const row of steps.value) {
    const frame = row.teamProgress
    if (frame && String(frame.data.runId) === String(run.value.id)) recordAgentStep(result, frame)
  }
  // 若分派步骤未能归档，仍优先展示已核验的总结统计，不能因此默认展开原始审计内容。
  return result.some(step => step.round || step.synthesis) ? result : []
})
const teamState = computed<ReplyState>(() => {
  const status = run.value?.status
  if (status === 'RUNNING') return 'RUNNING'
  if (status === 'WAITING_APPROVAL') return 'WAITING'
  return status === 'SUCCEEDED' ? 'DONE' : 'FAILED'
})
const importing = ref(false)
const history = ref(false)
// 独立对话只允许查看本轮调用，历史抽屉不允许移除运行条件。
const canTrace = computed(() => visible.value && run.value?.triggerType === 'CONVERSATION' && !run.value.teamId
  && hasPermission('ai:mcp:query') && hasPermission('ai:agent:query'))
// 仅业务运行终态提供入口。点击后和保存前均由后端按原编号重新鉴权，不将运行正文传给编辑器。
const canImport = computed(() => visible.value && run.value?.triggerType === 'BUSINESS' && !!run.value.agentId
  && ['SUCCEEDED', 'INVALID_OUTPUT', 'FAILED'].includes(run.value.status)
  && ['ai:agent:query', 'ai:evaluation:query', 'ai:evaluation:edit'].every(p => hasPermission(p)))

/** 运行按需保存技能指纹和业务阶段。历史记录可能仅有其中一项或没有快照。 */
interface SkillStamp { ref: string; sha256: string }
interface RunProfile {
  phase?: string
  timeoutSeconds?: number
  maxOutputTokens?: number
  requiredPromptVersion?: string
  adminPromptVersion?: string
  skills?: SkillStamp[]
  teamSkills?: { agentId: string; skills: SkillStamp[] }[]
}
const profile = computed<RunProfile | undefined>(() => {
  if (!run.value?.executionProfile) return
  try {
    const parsed = JSON.parse(run.value.executionProfile) as RunProfile | null
    if (!parsed || typeof parsed !== 'object') return
    const validated = (list?: SkillStamp[]) => Array.isArray(list)
      ? list.filter(skill => typeof skill?.ref === 'string' && typeof skill?.sha256 === 'string') : []
    const skills = validated(parsed.skills)
    const teamSkills = Array.isArray(parsed.teamSkills)
      ? parsed.teamSkills.filter(role => typeof role?.agentId === 'string' && Array.isArray(role.skills))
        .map(role => ({ agentId: role.agentId, skills: validated(role.skills) })) : []
    return typeof parsed.requiredPromptVersion === 'string' && typeof parsed.adminPromptVersion === 'string'
      ? { ...parsed, skills, teamSkills } : { skills, teamSkills }
  } catch {
    return undefined
  }
})

let requestId = 0

/** 详情与步骤均通过授权后再展示。快速切换运行编号时不混用两次请求的结果。 */
const open = async (target: AgentRun | number | string) => {
  importing.value = false
  history.value = false
  const current = ++requestId
  const id = typeof target === 'object' ? target.id : target
  try {
    const detail = typeof target === 'object' ? target : await getAgentRun(id)
    if (current !== requestId) return
    const rows = await getAgentSteps(id)
    if (current !== requestId) return
    showAudit.value = false
    run.value = detail
    steps.value = rows
    visible.value = true
  } catch {
    // 两次请求之间可能撤权或清理了历史。统一拦截器已提示，清空旧详情。
    if (current !== requestId) return
    visible.value = false
    run.value = null
    steps.value = []
  }
}

defineExpose({ open })

/** 旧步骤可没有风险或定位数据，禁止从模型自然语言中提取可点击的引用。 */
interface ParsedStep {
  id: number
  risk?: ToolRisk
  /** 审批方式取执行当时的工具步骤。旧记录无此字段，不能用当前白名单反推。 */
  approvalMode?: ToolApproval
  approved?: boolean
  agentId?: string | number
  citations?: KnowledgeCitation[]
  title: string
  status: string
  statusLabel: string
  tagType: 'primary' | 'success' | 'warning' | 'info' | 'danger'
  toolName?: string
  durationMs?: number
  tokens?: string
  thought?: string
  calls: { tool: string; args: string }[]
  answer?: string
  raw?: string
  error?: string
}

const NODE_TITLES: Record<string, string> = {
  multimodal: '图片理解',
  decision: '工具决策',
  tools: '工具执行',
  approval: '人工确认',
  summary: '总结回答',
  supervisor: '调度决策',
  expert_pool: '专家协作',
  expert_decide: '专家决策',
  expert_tools: '专家工具执行',
  expert_approval: '专家人工确认',
  expert_resume: '审批结果',
  expert_handoff: '接收前置交付',
  expert_report: '专家汇报'
}

const STATUS_LABELS: Record<string, string> = {
  SUCCESS: '完成', FAILED: '失败', INTERRUPTED: '已中断', SKIPPED: '已跳过', RUNNING: '执行中'
}

/** 步骤输出结构化解析：payload.output → 决策(thought/calls) | 答案 | 原文 */
const parseSteps = (rows: AgentRunStep[]): ParsedStep[] => {
  return rows.map(row => {
    let payload: any = {}
    try { payload = JSON.parse(row.stepOutput || '{}') } catch { /* 保持空 */ }
    const output: string = payload.output || ''
    const status = String(payload.status || row.status || 'SUCCESS')
    const tokensIn = Number(payload.tokensIn) || row.tokensIn || 0
    const tokensOut = Number(payload.tokensOut) || row.tokensOut || 0
    const step: ParsedStep = {
      id: row.id,
      risk: payload.risk,
      approvalMode: row.stepType === 'TOOL' ? payload.approvalMode : undefined,
      approved: row.stepType === 'TOOL' ? payload.approved : undefined,
      agentId: payload.agentId,
      citations: row.toolName === 'document_search' && Array.isArray(payload.citations) ? payload.citations : [],
      title: row.nodeName === 'supervisor' && row.teamProgress?.data.assignment
        ? '任务分派' : (NODE_TITLES[row.nodeName] || row.nodeName),
      status,
      statusLabel: STATUS_LABELS[status] || status,
      tagType: status === 'FAILED' ? 'danger' : status === 'SKIPPED' ? 'info'
        : status === 'INTERRUPTED' ? 'warning' : 'success',
      toolName: row.toolName || undefined,
      durationMs: Number(payload.durationMs) || row.durationMs || undefined,
      tokens: tokensIn || tokensOut ? `${tokensIn}/${tokensOut} tok` : undefined,
      calls: []
    }
    if (row.errorMsg || payload.error || payload.failureCode) {
      const reason = payload.error || (payload.failureCode === 'ACCESS_DENIED' ? '权限不足或工具已关闭' : '')
      step.error = [reason, payload.failureCode || row.errorMsg].filter(Boolean).join(' · ')
    }
    if (!output) return step
    const start = output.indexOf('{')
    const end = output.lastIndexOf('}')
    if (start >= 0 && end > start) {
      try {
        const decision = JSON.parse(output.slice(start, end + 1))
        if (decision.action === 'tool' && Array.isArray(decision.calls)) {
          step.thought = decision.thought || undefined
          step.calls = decision.calls.map((c: any) => ({
            tool: c.tool || '',
            args: c.args ? JSON.stringify(c.args, null, 2) : ''
          }))
          return step
        }
        if (decision.action === 'final' && decision.answer) {
          step.answer = String(decision.answer)
          return step
        }
      } catch { /* 非纯 JSON，按原文展示 */ }
    }
    if (row.stepType === 'TOOL') {
      step.raw = output
    } else {
      step.answer = step.answer || output
    }
    return step
  })
}

const parsedSteps = computed(() => parseSteps(steps.value))

const triggerLabel = (t: string) => ({ CONVERSATION: '会话', MANUAL: '手动', SCHEDULED: '调度', BUSINESS: '业务' } as Record<string, string>)[t] || t
</script>

<style scoped lang="scss">
.run-profile {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  color: var(--el-text-color-secondary);
}

.mcp-link .el-button { padding-inline: 0; }
.run-summary {
  margin-bottom: 16px;
  padding: 10px 12px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  font-size: 13px;
  display: flex;
  flex-direction: column;
  gap: 6px;

  .final-answer {
    color: var(--el-color-success);
    font-weight: 500;
  }
}

.audit-toggle {
  cursor: pointer;
  color: var(--el-color-primary);
  background: transparent;
  border: none;
  padding: 6px 0;
  margin-bottom: 10px;
}
.step-timeline {
  .step-card {
    .step-head {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-wrap: wrap;

      .step-title { font-weight: 600; font-size: 13px; }
      .step-meta { color: var(--el-text-color-secondary); font-size: 12px; }
    }

    .step-thought {
      margin-top: 6px;
      font-size: 12px;
      color: var(--el-text-color-secondary);
    }

    .step-call {
      margin-top: 8px;

      .call-name { font-size: 12px; color: var(--el-color-warning); margin-bottom: 4px; }
    }

    .step-answer {
      margin-top: 8px;
      font-size: 13px;
      line-height: 1.6;
      white-space: pre-wrap;
      word-break: break-all;
    }

    .step-error {
      margin-top: 6px;
      color: var(--el-color-danger);
      font-size: 12px;
    }
  }
}

.code-block {
  margin: 4px 0;
  padding: 8px 10px;
  background: var(--el-fill-color-darker);
  border-radius: 4px;
  font-size: 12px;
  font-family: Menlo, Consolas, monospace;
  white-space: pre-wrap;
  word-break: break-all;
  max-height: 240px;
  overflow-y: auto;
}
</style>
