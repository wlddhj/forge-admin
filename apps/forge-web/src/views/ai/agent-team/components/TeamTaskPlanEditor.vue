<template>
  <section class="plan-editor" aria-label="结构化分工">
    <header>
      <label for="team-task-plan">结构化分工</label>
      <el-switch id="team-task-plan" :model-value="plan !== null" size="small"
        aria-label="结构化分工" @change="toggle" />
      <span v-if="validation.minimum" class="rounds">至少 {{ validation.minimum }} 轮，含最终总结</span>
    </header>
    <p v-if="!plan">为成员指定交付要求和接收来源，按依赖自动安排同批任务。关闭时沿用原有调度方式。</p>
    <template v-else>
      <p>每批最多 8 项。无依赖的任务可并行执行，接收方在所有来源交付且有权读取后自动启动。交付要求会显示在协作记录里。</p>
      <div v-if="plan.length" class="rules">
        <div class="rule headings" aria-hidden="true">
          <span>成员及职责</span><span>交付要求</span><span>接收来自（最多 4 位）</span>
        </div>
        <div v-for="rule in plan" :key="rule.agentId" class="rule">
          <div class="person">
            <strong>{{ name(rule.agentId) }}</strong>
            <small>{{ role(rule.agentId) }}</small>
          </div>
          <span class="field-label">交付要求</span>
          <el-input :model-value="rule.deliverable" maxlength="100"
            :aria-label="name(rule.agentId) + '的交付要求'" placeholder="例如，列出积压前三名及数量"
            @update:model-value="change(rule, { deliverable: $event })" />
          <span class="field-label">接收来自（最多 4 位）</span>
          <el-select :model-value="rule.inputAgentIds" multiple filterable collapse-tags collapse-tags-tooltip
            :multiple-limit="4" :aria-label="name(rule.agentId) + '接收来自'" placeholder="独立执行"
            @update:model-value="change(rule, { inputAgentIds: $event })">
            <el-option v-for="other in plan.filter(r => r.agentId !== rule.agentId)" :key="other.agentId"
              :label="name(other.agentId)" :value="other.agentId" />
            <el-option v-for="id in rule.inputAgentIds.filter(isMissing)" :key="id" label="已离队，请移除" :value="id" />
          </el-select>
        </div>
      </div>
      <p v-if="validation.error" class="plan-warning" role="status">{{ validation.error }}</p>
      <p v-if="plan.some(rule => rule.inputAgentIds.length)">接收方不能调用网页读取。上游使用的工具若需接收方审批或未授权，本次交接会跳过。</p>
      <p>有成员汇报时将单独调用总结模型，可能增加用量。修改团队配置后，待审批的结构化运行需要重新发起。</p>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, watch } from 'vue'
import type { TeamMember, TeamTaskRule } from '@/api/ai/agentTeam'
import { alignTaskPlan, checkTaskPlan } from '../teamTaskPlan'

/** 团队表单的可选分工区。null 为关闭，成员增删时同步当前草稿，保存由父表单统一提交。 */
const plan = defineModel<TeamTaskRule[] | null>({ required: true })
const props = defineProps<{
  members: TeamMember[]
  agentOptions: { value: number; label: string; name?: string }[]
  maxRounds: number
}>()
const validation = computed(() => plan.value ? checkTaskPlan(plan.value, props.maxRounds) : {})
const member = (id: number) => props.members.find(item => String(item.agentId) === String(id))
const name = (id: number) => {
  const option = props.agentOptions.find(item => String(item.value) === String(id))
  if (option?.name && props.agentOptions.some(item => item !== option && item.name === option.name)) {
    return option.label
  }
  return option?.name || option?.label || member(id)?.agentName || '成员 #' + id
}
const role = (id: number) => member(id)?.memberRole
const isMissing = (id: number) => !member(id)
const toggle = (enabled: boolean | string | number) => {
  plan.value = enabled ? alignTaskPlan(props.members, []) : null
}
const change = (rule: TeamTaskRule, patch: Partial<TeamTaskRule>) => {
  if (plan.value) plan.value = plan.value.map(item => item === rule ? { ...rule, ...patch } : item)
}
// 只跟踪成员身份变更，修改职责或工具范围不会重置已录入的交付要求。
watch(() => props.members.map(item => item.agentId), () => {
  if (plan.value) plan.value = alignTaskPlan(props.members, plan.value)
}, { immediate: true })
</script>

<style scoped lang="scss">
.plan-editor {
  margin-top: 16px;
  border-top: 1px solid var(--el-border-color-lighter);
  padding-top: 12px;
  container-type: inline-size;
}
header { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 10px; }
label, strong { font-weight: 550; color: var(--el-text-color-primary); }
p, small, .rounds { font-size: 12px; line-height: 1.6; color: var(--el-text-color-secondary); }
p { margin: 5px 0 0; }
.rounds { margin-left: auto; }
.rules { margin: 10px 0; border: 1px solid var(--el-border-color-lighter); border-radius: 6px; }
.rule {
  display: grid;
  grid-template-columns: minmax(110px, 0.75fr) minmax(0, 1.35fr) minmax(0, 1fr);
  align-items: center;
  padding: 8px 12px;
  gap: 8px 12px;
}
.rule + .rule { border-top: 1px solid var(--el-border-color-lighter); }
.headings { background: var(--el-fill-color-extra-light); font-size: 12px; }
.person { display: grid; font-size: 13px; overflow-wrap: anywhere; }
.field-label { display: none; font-size: 12px; color: var(--el-text-color-regular); }
.plan-warning { color: var(--el-color-warning-dark-2); }
@container (max-width: 590px) {
  .rule { grid-template-columns: minmax(0, 1fr); padding: 12px; }
  .headings { display: none; }
  .field-label { display: block; }
}
</style>
