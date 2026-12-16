<template>
  <el-dialog v-model="visible" :title="`引用与影响 · ${version?.ref || ''}`" width="620px" append-to-body
    class="dialog-form-responsive" destroy-on-close :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <div v-loading="loading" class="impact">
      <el-button v-if="failed" @click="load">重新读取影响范围</el-button>
      <template v-if="impact">
        <strong v-if="!tenant">全局绑定的 Agent（{{ impact.agents.length }}）</strong>
        <div v-for="agent in impact.agents" :key="agent.id" class="entry">
          <span>{{ agent.name }} · {{ agent.code }}</span>
          <el-button v-permission="'ai:agent:config'" type="primary" link :disabled="saving" @click="bind(agent)">调整绑定</el-button>
        </div>
        <strong>租户绑定（{{ impact.tenantBindingCount }}）</strong>
        <div v-for="target in impact.targets" :key="target.teamId + '-' + target.agentId" class="entry">
          <span>{{ targetLabel(target) }}</span>
          <el-button v-if="canBind(target)" type="primary" link :disabled="saving" @click="bindTarget(target)">调整绑定</el-button>
        </div>
        <strong>{{ tenant ? '本租户' : '全部租户' }}在途运行（{{ impact.runs.length }}）</strong>
        <div v-for="run in impact.runs" :key="run.runId" class="entry">
          <span>运行 #{{ run.runId }}</span>
          <dict-value :dict-type="DICT_TYPE.AI_AGENT_RUN_STATUS" :value="run.status" />
        </div>
        <template v-if="canDisable || canWithdraw">
          <el-alert type="warning" :closable="false" show-icon
            title="停用会阻止使用此版本的新运行。紧急撤回还会取消在途运行和待审批事项，已发生的外部操作无法撤销。" />
          <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
            <el-form-item label="停用或撤回原因" prop="reason">
              <el-input v-model.trim="form.reason" type="textarea" :rows="2" maxlength="500" show-word-limit />
            </el-form-item>
          </el-form>
        </template>
      </template>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">关闭</el-button>
      <el-button v-if="impact && canDisable" type="warning" :disabled="saving" @click="retire(false)">停用</el-button>
      <el-button v-if="impact && canWithdraw" type="danger" :disabled="saving" @click="retire(true)">紧急撤回</el-button>
    </template>
    <AgentSkillDrawer v-model="binding" :row="agentRow" :team-id="bindingTeam" @success="load" />
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import type { SkillId, SkillImpact, SkillVersion } from '@/api/ai/skill'
import { hasPermission } from '@/directives/permission'
import { DICT_TYPE } from '@/constants/dict'
import AgentSkillDrawer from '@/views/ai/agent/config/components/AgentSkillDrawer.vue'
import { useSkillCenter } from '../useSkillCenter'

const { tenant, skillApi, permission } = useSkillCenter()

/** 固定版本和技能编号共同定位。每次打开、改绑后都重新获取跨租户影响摘要。 */
const props = defineProps<{ modelValue: boolean; skillId: SkillId; version?: SkillVersion }>()
/** 停用或撤回成功时通知外层刷新版本状态。 */
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const impact = ref<SkillImpact>()
const loading = ref(false)
const failed = ref(false)
const saving = ref(false)
const binding = ref(false)
const bindingTeam = ref<SkillId>()
const agentRow = ref<{ id: SkillId; agentName: string }>()
const formRef = ref<FormInstance>()
const form = reactive({ reason: '' })
const rules: FormRules = { reason: [{ required: true, whitespace: true, message: '请填写原因' }] }
const canDisable = computed(() => props.version?.state === 'ACTIVE' && hasPermission(permission('publish')))
const canWithdraw = computed(() => props.version?.state !== 'WITHDRAWN' && hasPermission(permission('withdraw')))
let generation = 0

async function load() {
  const current = ++generation
  impact.value = undefined
  failed.value = false
  if (!props.modelValue || !props.version) return
  loading.value = true
  try {
    const result = await skillApi.impact(props.skillId, props.version.ref)
    if (current === generation) impact.value = result
  } catch {
    if (current === generation) failed.value = true
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(() => [props.modelValue, props.version?.ref], async () => {
  form.reason = ''
  await load()
  await nextTick()
  formRef.value?.clearValidate()
}, { immediate: true })

type Target = SkillImpact['targets'][number]
function targetLabel(target: Target) {
  if (String(target.teamId) === '0') return '独立 Agent #' + target.agentId
  return '团队 #' + target.teamId + (String(target.agentId) === '0' ? ' · 主管' : ' · 专家 #' + target.agentId)
}

function canBind(target: Target) {
  return tenant && hasPermission('ai:tenant-skill:bind') &&
    hasPermission(String(target.teamId) === '0' ? 'ai:agent:query' : 'ai:team:edit')
}

function bindTarget(target: Target) {
  bindingTeam.value = target.teamId
  agentRow.value = { id: target.agentId, agentName: targetLabel(target) }
  binding.value = true
}

function bind(agent: SkillImpact['agents'][number]) {
  bindingTeam.value = undefined
  agentRow.value = { id: agent.id, agentName: agent.name }
  binding.value = true
}

async function retire(withdraw: boolean) {
  const snapshot = impact.value
  const version = props.version
  if (!snapshot || !version || saving.value || !(await formRef.value?.validate().catch(() => false))) return
  const action = withdraw ? '紧急撤回' : '停用'
  const effect = withdraw ? `将终止 ${snapshot.runs.length} 个在途运行，此操作不可撤销。` : '现有待审批运行仍可恢复。'
  saving.value = true
  try {
    const ok = await ElMessageBox.confirm(
      `${action} ${version.ref} 后，${snapshot.agents.length + snapshot.tenantBindingCount} 个绑定此版本的 Agent 或团队角色需要改绑或解绑才能继续运行。${effect}`,
      `确认${action}`, { type: 'warning', confirmButtonText: action, cancelButtonText: '取消' }
    ).then(() => true).catch(() => false)
    if (!ok) return
    await skillApi.retire(props.skillId, version.ref, withdraw, form.reason, snapshot.hash)
    ElMessage.success(`版本已${action}`)
    visible.value = false
    emit('success')
  } catch {
    // 影响范围已变化时要求操作人再次查看并确认，不能自动重放。
    await load()
  } finally {
    saving.value = false
  }
}
</script>

<style scoped lang="scss">
.impact {
  min-height: 70px;
  strong { display: block; margin: 16px 0 8px; }
  .el-alert { margin: 18px 0 12px; }
}
.entry {
  display: flex;
  flex-wrap: wrap;
  justify-content: space-between;
  gap: 6px;
  padding: 8px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
</style>
