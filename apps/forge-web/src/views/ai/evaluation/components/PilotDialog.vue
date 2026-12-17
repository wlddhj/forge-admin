<template>
  <el-dialog v-model="visible" :title="copy.title" width="510px" :fullscreen="isMobile" append-to-body
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <el-alert :closable="false" type="warning" :title="copy.impact"
      description="仅影响当前租户使用该 Agent 的新请求，已开始的运行和审批保留原配置。" />
    <div class="summary">
      <strong>{{ report.plan.agentName }} · 批次 #{{ report.batch.id }}</strong>
      <div v-if="report.batch.factor === 'MODEL'">决策模型 {{ base.model.name }} → {{ candidate.model.name }}</div>
      <div v-else-if="report.batch.factor === 'SKILL'">
        绑定技能 {{ base.skills.join('、') || '不绑定技能' }} → {{ candidate.skills.join('、') || '不绑定技能' }}
      </div>
      <div v-else-if="choice.factor === 'CONFIG'" class="guidance">
        {{ restoring ? '移除本次附加指导' : '本次附加指导' }} · {{ choice.guidance }}
      </div>
      <div v-if="action === 'release' && stats">
        试点共 {{ stats.total }} 次，成功 {{ stats.succeeded }} 次，失败或输出无效 {{ stats.failed + stats.invalid }} 次，
        取消 {{ stats.cancelled }} 次，未结束 {{ stats.running + stats.waiting }} 次
      </div>
      <div v-if="action === 'withdraw' && report.rollout?.previousReleaseId">
        将恢复同一因素的上一版 #{{ report.rollout.previousReleaseId }}
      </div>
    </div>
    <el-form label-position="top" @submit.prevent="submit">
      <el-form-item label="确认租户" required>
        <el-select v-model="tenant" placeholder="请选择当前租户">
          <el-option :value="current" :label="current" />
        </el-select>
      </el-form-item>
      <el-form-item label="确认目标 Agent" required>
        <el-select v-model="agent" placeholder="请选择评测对应的 Agent">
          <el-option :value="report.batch.agentId" :label="report.plan.agentName + ' #' + report.batch.agentId" />
        </el-select>
      </el-form-item>
      <el-form-item :label="copy.reason" required>
        <el-input v-model="note" type="textarea" :rows="3" show-word-limit maxlength="300"
          :placeholder="action === 'release' ? '说明实际业务表现和接受的风险，请勿填写敏感信息' : '请填写' + copy.reason" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button :type="restoring ? 'danger' : 'primary'" :loading="saving" :disabled="!ready" @click="submit">
        {{ copy.confirm }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { evaluationApi, type PilotAction, type Report } from '@/api/ai/evaluation'
import { useResponsive } from '@/composables/useResponsive'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'PilotDialog' })
/** 每次操作独立挂载。动作固定，避免状态变化后将同一次确认用在另一条发布路径。 */
const props = defineProps<{ report: Report; action: PilotAction }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const { isMobile } = useResponsive()
const user = useUserStore()
const current = computed(() => user.tenantId ? '当前租户 #' + user.tenantId : '当前单租户')
const agent = ref('')
const tenant = ref('')
const note = ref('')
const saving = ref(false)
const copy = computed(() => ({
  pilot: { title: '确认租户试点', impact: '新请求将使用候选配置并开始统计效果', reason: '试点依据', confirm: '确认试点', done: '试点已生效' },
  rollback: { title: '回退试点', impact: '结束试点，恢复试点前的配置', reason: '回退原因', confirm: '确认回退', done: '已回退试点' },
  release: { title: '正式发布到当前租户', impact: '保留候选配置，结束试点并保存当前统计', reason: '发布依据', confirm: '确认正式发布', done: '已正式发布到当前租户' },
  withdraw: { title: '撤回正式发布', impact: '撤回本次变更，保留发布记录和试点统计', reason: '撤回原因', confirm: '确认撤回', done: '已撤回正式发布' }
})[props.action])
const restoring = computed(() => props.action === 'withdraw' || props.action === 'rollback')
const choice = computed(() => props.report.plan.start.choice)
const base = computed(() => restoring.value ? props.report.plan.candidate : props.report.plan.base)
const candidate = computed(() => restoring.value ? props.report.plan.base : props.report.plan.candidate)
const stats = computed(() => props.report.rollout?.stats)
const ready = computed(() => agent.value === props.report.batch.agentId && tenant.value === current.value && !!note.value.trim()
  && (props.action !== 'release' || props.report.rollout?.releaseBlockers.length === 0))

/** 租户仅供二次核对，服务端从登录上下文读取，并在事务中重新检查目标、状态和候选配置。 */
async function submit() {
  if (saving.value || !ready.value) return
  saving.value = true
  try {
    await evaluationApi.pilot(props.report.batch.id, props.action, agent.value, props.report.plan.fingerprint, note.value.trim())
    ElMessage.success(copy.value.done)
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.summary { line-height: 1.7; font-size: 13px; margin: 12px 0; overflow-wrap: anywhere; }
.guidance { white-space: pre-wrap; max-height: 112px; overflow: auto; }
</style>
