<template>
  <section class="trial-panel">
    <el-alert type="info" :closable="false" show-icon
      title="只请求一次决策模型，请使用虚构或脱敏样例。"
      description="不加载业务资源，不执行工具，不创建运行、审批或通知。模型调用可能产生费用，结果仅在此处展示。" />
    <div v-if="view.phases.length" class="field">
      <label>业务阶段</label>
      <el-select v-model="phase" aria-label="业务阶段" :disabled="busy">
        <el-option v-for="entry in view.phases" :key="entry.code" :label="entry.code" :value="entry.code" />
      </el-select>
    </div>
    <div class="field">
      <div class="sample-label">
        <label for="agent-trial-input">试跑样例</label>
        <el-button link type="primary" :disabled="busy" @click="fillExample">填入虚构样例</el-button>
      </div>
      <el-input id="agent-trial-input" v-model="input" type="textarea" :rows="5" maxlength="1200" show-word-limit
        :disabled="busy" placeholder="说明希望模型完成的任务，请勿输入真实业务信息、凭据或个人数据。" />
    </div>
    <div class="run">
      <span>最多 {{ seconds }} 秒 · 输出上限 {{ tokens }} token</span>
      <el-button type="primary" :loading="busy" :disabled="!input.trim() || view.issues.length > 0" @click="run">
        开始试跑
      </el-button>
    </div>
    <p v-if="failed" role="alert">试跑未完成，请核对模型和权限。配置有变更时请刷新预览。</p>
    <div v-if="result" class="answer" aria-live="polite">
      <h4>模型回答</h4>
      <p>{{ result.durationMs }} 毫秒 · 输入 {{ result.inputTokens ?? '—' }} / 输出 {{ result.outputTokens ?? '—' }} token</p>
      <pre>{{ result.output }}</pre>
      <small v-if="result.truncated">回答过长，已截断展示。</small>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { agentCapabilityApi, type AgentCapability, type AgentDraft, type AgentTrial } from '@/api/ai/agentCapability'

/** 一份不可变预览对应一个试跑面板。切换租户、入口或刷新时由父层销毁该实例。 */
const props = defineProps<{ id: number; view: AgentCapability; draft?: AgentDraft }>()
const emit = defineEmits<{ busy: [value: boolean] }>()
const input = ref('')
const phase = ref(props.view.phases[0]?.code)
const chosen = computed(() => props.view.phases.find(item => item.code === phase.value))
const decision = computed(() => props.view.models.find(model => model.node === 'decision'))
const seconds = computed(() => Math.min(12, chosen.value?.timeoutSeconds ?? props.view.budget.timeoutSeconds ?? 12))
const tokens = computed(() => Math.min(512, chosen.value?.maxTokens ?? decision.value?.maxTokens ?? 512))
const busy = ref(false)
const failed = ref(false)
const result = ref<AgentTrial>()
let active = true

onBeforeUnmount(() => { active = false })
watch([input, phase], () => {
  result.value = undefined
  failed.value = false
})

function fillExample() {
  input.value = props.view.resourceType === 'contract'
    ? '虚构样例。合同草稿原标题为采购合同，主题是办公设备采购，合同类型为买卖合同。请给出标题建议。'
    : '虚构样例。上周末有 12 项待办，本周末有 9 项。新增和办结数量未知。请说明能确认的变化和下一步。'
}

async function run() {
  if (busy.value || !input.value.trim() || props.view.issues.length) return
  busy.value = true
  emit('busy', true)
  try {
    const accepted = await ElMessageBox.confirm(
      '将把样例、任务指导和生效技能发送至「' + decision.value?.modelName + '」。只调用一次模型，可能产生费用。',
      '确认只读试跑', { type: 'warning', confirmButtonText: '确认调用', cancelButtonText: '取消' }
    ).catch(() => false)
    // 确认期间切换租户或关闭抽屉时，旧面板不得继续发起请求。
    if (!accepted || !active) return
    failed.value = false
    result.value = undefined
    const response = await agentCapabilityApi.trial(props.id, props.view.scheduled, {
      draft: props.draft, fingerprint: props.view.fingerprint, input: input.value.trim(), phase: phase.value
    })
    if (active && response.fingerprint === props.view.fingerprint) result.value = response
  } catch {
    if (active) failed.value = true
  } finally {
    busy.value = false
    if (active) emit('busy', false)
  }
}
</script>

<style scoped>
.trial-panel { display: grid; gap: 18px; }
.field { display: grid; gap: 8px; }
label, h4 { font-weight: 600; color: var(--el-text-color-primary); margin: 0; }
.sample-label, .run { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; justify-content: space-between; }
.run span, .answer p { font-size: 13px; color: var(--el-text-color-secondary); }
.answer { border-top: 1px solid var(--el-border-color-lighter); padding-top: 16px; }
.answer pre { white-space: pre-wrap; overflow-wrap: anywhere; font: inherit; line-height: 1.7; }
[role="alert"] { color: var(--el-color-danger); }
</style>
