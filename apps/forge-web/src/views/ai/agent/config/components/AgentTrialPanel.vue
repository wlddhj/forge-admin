<template>
  <div class="trial-panel">
    <aside class="notice">
      <el-icon :size="18" aria-hidden="true"><Lock /></el-icon>
      <div>
        <strong>请使用虚构或脱敏样例。试跑只调用一次决策模型，可能产生费用。</strong>
        <p>不加载业务资源，不执行工具，不创建运行、审批或通知。结果仅在本页展示。</p>
      </div>
    </aside>

    <section class="sheet">
      <div v-if="!creation" class="settings">
        <div class="decision">
          <span>决策模型</span>
          <strong>{{ decision?.modelName || '暂无可用模型' }}</strong>
        </div>
        <div v-if="view.phases.length" class="phase">
          <label for="agent-trial-phase">业务阶段</label>
          <el-select id="agent-trial-phase" v-model="phase" aria-label="业务阶段" :disabled="busy">
            <el-option v-for="entry in view.phases" :key="entry.code" :label="entry.name || entry.code" :value="entry.code" />
          </el-select>
        </div>
      </div>
      <div class="sample-label">
        <h3><el-icon aria-hidden="true"><EditPen /></el-icon><label for="agent-trial-input">试跑样例</label></h3>
        <el-button link type="primary" :icon="MagicStick" :disabled="busy || disabled" @click="fillExample">填入虚构样例</el-button>
      </div>
      <el-input id="agent-trial-input" v-model="input" type="textarea" :rows="creation ? 3 : 5" maxlength="1200" show-word-limit
        :disabled="busy || disabled" placeholder="描述想让模型完成的任务。请勿输入真实业务信息、凭据或个人数据。" />
      <div class="run">
        <div class="limits">
          <span><el-icon aria-hidden="true"><Timer /></el-icon>最长 {{ seconds }} 秒</span>
          <span>输出上限 {{ tokens }} token</span>
          <span v-if="limits?.lowReasoning">仅试跑使用低推理强度</span>
        </div>
        <el-button type="primary" :icon="VideoPlay" :loading="busy"
          :disabled="disabled || !input.trim() || view.issues.length > 0" @click="run">
          {{ requesting ? '试跑中' : '开始试跑' }}
        </el-button>
      </div>
    </section>

    <section ref="answer" class="sheet answer" aria-live="polite" :aria-busy="requesting">
      <h3>
        <el-icon aria-hidden="true"><ChatLineSquare /></el-icon>模型回答
        <small v-if="usage?.durationMs != null">耗时 {{ usage.durationMs }} 毫秒</small>
      </h3>
      <AgentTrialAnswer v-if="result" :output="result.output" />
      <p v-else-if="failure" class="failure" role="alert">
        <el-icon aria-hidden="true"><Warning /></el-icon>{{ failure.message }}
      </p>
      <div v-else class="placeholder">
        <template v-if="requesting">
          <el-icon class="is-loading" aria-hidden="true"><Loading /></el-icon>
          等待模型回答，最长 {{ seconds }} 秒
        </template>
        <template v-else>
          <el-icon aria-hidden="true"><ChatDotRound /></el-icon>
          试跑后将在这里显示回答、耗时和用量
        </template>
      </div>
      <div v-if="usage" class="usage">
        <span>输入 {{ usage.inputTokens == null ? '未返回' : usage.inputTokens + ' token' }}</span>
        <span>输出 {{ usage.outputTokens == null ? '未返回' : usage.outputTokens + ' token' }}</span>
        <span v-if="total != null" class="total">合计 {{ total }} token</span>
        <span v-if="result?.truncated" class="truncated">回答过长，已截断展示。</span>
        <small v-if="failure">本次试跑可能已产生费用，可在「运行监控 → 成本与预算」核对账单。</small>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { ChatDotRound, ChatLineSquare, EditPen, Loading, Lock, MagicStick, Timer, VideoPlay, Warning } from '@element-plus/icons-vue'
import { agentCapabilityApi, type AgentCapability, type AgentDraft, type AgentTrial } from '@/api/ai/agentCapability'
import { agentCreationApi, type CreationDraft, type TestedAgent } from '@/api/ai/agentCreation'
import { creationTrialFeedback, type TrialFeedback } from './creationTrialFeedback'
import AgentTrialAnswer from './AgentTrialAnswer.vue'

/** 一份不可变预览对应一个面板。向导没有现存 id，使用独立试跑接口。修改样例或再次试跑时清空旧凭证。 */
const props = defineProps<{
  id?: number
  disabled?: boolean
  view: AgentCapability
  draft?: AgentDraft
  creation?: { draft: CreationDraft; sample: string }
}>()
const emit = defineEmits<{ busy: [value: boolean]; tested: [value?: TestedAgent] }>()
const input = ref(props.creation?.sample ?? '')
const phase = ref(props.view.phases[0]?.code)
const chosen = computed(() => props.view.phases.find(item => item.code === phase.value))
const decision = computed(() => props.view.models.find(model => model.node === 'decision'))
// 优先展示服务端实际试跑上限。旧版服务未下发时保留原来的较低限制。
const limits = computed(() => props.creation ? props.view.trialLimits : undefined)
const seconds = computed(() => limits.value?.timeoutSeconds ?? Math.min(12, chosen.value?.timeoutSeconds ?? props.view.budget.timeoutSeconds ?? 12))
const tokens = computed(() => limits.value?.maxTokens ?? Math.min(512, chosen.value?.maxTokens ?? decision.value?.maxTokens ?? 512))
// 确认框打开时先锁定输入，确认后才进入等待模型回答的状态。
const busy = ref(false)
const requesting = ref(false)
const failure = ref<TrialFeedback>()
const answer = ref<HTMLElement>()
const result = ref<AgentTrial>()
const usage = computed(() => result.value ?? failure.value?.usage)
const total = computed(() => {
  const value = usage.value
  return value?.inputTokens != null && value.outputTokens != null ? value.inputTokens + value.outputTokens : null
})
let active = true

onBeforeUnmount(() => { active = false })
watch([input, phase], () => {
  if (props.creation) emit('tested')
  result.value = undefined
  failure.value = undefined
})

// 窄屏下回答可能在首屏之外。只在当前标签可见时定位到回答，避免干扰用户浏览其他标签。
watch([result, failure], () => {
  if ((result.value || failure.value) && answer.value?.offsetHeight) {
    answer.value.scrollIntoView({ block: 'nearest' })
  }
}, { flush: 'post' })

function fillExample() {
  if (props.creation) {
    input.value = props.creation.sample
    return
  }
  input.value = props.view.resourceType === 'contract'
    ? '虚构样例。合同草稿原标题为采购合同，主题是办公设备采购，合同类型为买卖合同。请给出标题建议。'
    : '虚构样例。上周末有 12 项待办，本周末有 9 项。新增和办结数量未知。请说明能确认的变化和下一步。'
}

async function run() {
  if (busy.value || props.disabled || !input.value.trim() || props.view.issues.length) return
  busy.value = true
  emit('busy', true)
  try {
    const accepted = await ElMessageBox.confirm(
      '将把样例、任务指导和生效技能发送至「' + decision.value?.modelName + '」。只调用一次模型，可能产生费用。',
      '确认只读试跑', { type: 'warning', confirmButtonText: '确认调用', cancelButtonText: '取消' }
    ).catch(() => false)
    // 确认期间切换租户或关闭抽屉时，旧面板不得继续发起请求。
    if (!accepted || !active || props.disabled) return
    failure.value = undefined
    result.value = undefined
    requesting.value = true
    if (props.creation) {
      emit('tested')
      const tested = await agentCreationApi.trial(props.creation.draft, props.view.fingerprint, input.value.trim())
      if (active && tested.receipt && tested.result?.output?.trim() && tested.result.fingerprint === props.view.fingerprint) {
        result.value = tested.result
        emit('tested', tested)
      } else if (active) failure.value = { message: '试跑结果无效或与当前配置不一致，请刷新预览后再试跑。' }
      return
    }
    if (props.id == null) return
    const response = await agentCapabilityApi.trial(props.id, props.view.scheduled, {
      draft: props.draft, fingerprint: props.view.fingerprint, input: input.value.trim(), phase: phase.value
    })
    if (active && response.fingerprint === props.view.fingerprint) result.value = response
  } catch (error) {
    if (active) failure.value = props.creation
      ? creationTrialFeedback(error, props.view.fingerprint)
      : { message: '试跑未完成，请核对模型和权限。配置有变更时请刷新预览。' }
  } finally {
    requesting.value = false
    busy.value = false
    if (active) emit('busy', false)
  }
}
</script>

<style scoped>
.trial-panel { display: grid; gap: var(--preview-gap); overflow-wrap: anywhere; }
.notice, .failure {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 13px var(--preview-pad);
  font-size: 13px;
  line-height: 1.65;
  border-radius: 10px;
}
.notice {
  color: var(--el-color-primary);
  background: color-mix(in srgb, currentColor 8%, transparent);
  border: 1px solid color-mix(in srgb, currentColor 15%, transparent);
}
.notice .el-icon, .failure .el-icon { flex: none; margin-top: 2px; }
.notice p { color: var(--el-text-color-regular); margin-top: 2px; }
strong { color: var(--el-text-color-primary); font-weight: 600; }
.settings, .sample-label, .run, .limits, .usage { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.settings, .sample-label, .run { justify-content: space-between; }
.settings { border-bottom: 1px solid var(--el-border-color-lighter); padding-bottom: 14px; margin-bottom: 14px; }
.decision, .phase, .limits span { display: flex; align-items: center; gap: 8px; }
.decision { flex: 1; }
.decision span, .phase label { flex: none; color: var(--preview-muted); font-size: 13px; }
.phase .el-select { width: 178px; }
.sample-label { margin-bottom: 10px; }
.trial-panel :deep(.el-textarea__inner) { font: inherit; line-height: 1.7; padding: 12px 14px 24px; border-radius: 8px; }
.trial-panel :deep(.el-textarea .el-input__count) { color: var(--preview-muted); }
.run { margin-top: 14px; }
.run .el-button { height: 36px; padding-inline: 18px; border-radius: 7px; }
.limits, .usage, .placeholder, h3 small { color: var(--preview-muted); font-size: 13px; }
.limits .el-icon { font-size: 16px; }
.limits span + span, .usage span + span:not(.truncated) { border-left: 1px solid var(--el-border-color); padding-left: 12px; }
.answer { scroll-margin-block: var(--preview-gap); }
.usage { padding-top: 12px; border-top: 1px solid var(--el-border-color-lighter); font-variant-numeric: tabular-nums; }
.usage small { flex-basis: 100%; font-size: 12px; line-height: 1.6; }
.usage .total { color: var(--el-text-color-regular); font-weight: 500; }
.truncated { color: var(--el-color-warning); }
.failure { color: var(--el-color-danger); background: var(--el-color-danger-light-9); margin: 12px 0; }
.placeholder { display: grid; justify-items: center; gap: 10px; text-align: center; padding: 24px 0; }
.placeholder .el-icon { font-size: 28px; color: var(--el-text-color-placeholder); }
.placeholder .is-loading { color: var(--el-color-primary); }
@media (max-width: 580px) {
  .settings { display: grid; grid-template-columns: minmax(0, 1fr); }
  .phase .el-select { flex: 1; min-width: 0; }
  .run .el-button { width: 100%; height: 40px; }
  .run { justify-content: center; }
  .limits { gap: 8px; }
  .limits span + span { padding-left: 8px; }
  .placeholder { padding: 16px 0; }
}
</style>
