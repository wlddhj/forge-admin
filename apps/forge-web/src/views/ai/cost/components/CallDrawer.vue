<template>
  <el-drawer v-model="visible" title="调用账单" append-to-body :size="isMobile ? '100%' : '550px'">
    <div class="line">
      <strong>{{ row.modelName }} #{{ row.modelId }}</strong>
      <dict-value :dict-type="DICT_TYPE.AI_COST_SOURCE" :value="row.source" />
      <dict-value :dict-type="DICT_TYPE.AI_COST_STATE" :value="row.state" />
    </div>
    <el-descriptions :column="1" border label-width="106px" size="small">
      <el-descriptions-item label="调用编号">{{ row.callKey }}</el-descriptions-item>
      <el-descriptions-item label="执行身份">{{ row.userId === '0' ? '系统任务' : '用户 #' + row.userId }}</el-descriptions-item>
      <el-descriptions-item v-if="links.length" label="关联记录">{{ links.join(' · ') }}</el-descriptions-item>
      <el-descriptions-item v-if="row.skillRefs" label="技能版本">
        <div v-for="version in row.skillRefs.split('|').filter(Boolean)" :key="version">{{ version }}</div>
      </el-descriptions-item>
      <el-descriptions-item label="发起时间">{{ formatDateTime(row.createTime, true) }}</el-descriptions-item>
      <el-descriptions-item label="结束时间">{{ row.finishTime ? formatDateTime(row.finishTime, true) : '—' }}</el-descriptions-item>
      <el-descriptions-item label="调用结果">
        {{ row.isSuccess == null ? '—' : row.isSuccess ? '成功' : '失败或中止' }}
        <span v-if="row.durationMs != null"> · {{ row.durationMs }} ms</span>
      </el-descriptions-item>
      <el-descriptions-item label="Token">
        <dict-value :dict-type="DICT_TYPE.AI_COST_USAGE" :value="row.usageType" />
        输入 {{ row.inputTokens ?? '—' }} · 输出 {{ row.outputTokens ?? '—' }}
      </el-descriptions-item>
      <el-descriptions-item label="每千 Token">
        输入 {{ row.inputPrice ? money(row.inputPrice) : '未定价' }} · 输出 {{ row.outputPrice ? money(row.outputPrice) : '未定价' }}
      </el-descriptions-item>
      <el-descriptions-item label="计价版本">
        <code>{{ row.priceVersion }}</code>
        <div v-if="row.priceTime">{{ formatDateTime(row.priceTime, true) }} 生效</div>
      </el-descriptions-item>
      <el-descriptions-item label="原始预留">{{ row.reserved ? money(row.reserved) : '—' }}</el-descriptions-item>
      <el-descriptions-item label="已结算">{{ unpriced(row) ? '待计价' : money(row.amount) }}</el-descriptions-item>
      <el-descriptions-item v-if="row.resolveTime" label="核对时间">
        {{ formatDateTime(row.resolveTime, true) }} <span v-if="row.resolveBy"> · 用户 #{{ row.resolveBy }}</span>
        <div v-if="row.resolveNote">{{ row.resolveNote }}</div>
      </el-descriptions-item>
    </el-descriptions>
    <p v-if="row.state === 'PENDING'">未取得完整的用量和单价，预留将在核对后释放。估算仅按输出字符数除以 4 向上取整，不参与自动结算。</p>
    <el-form v-if="canResolve" label-position="top" :disabled="saving" @submit.prevent="resolve">
      <el-divider>{{ release ? '释放未发送的预留' : '人工核对' }}</el-divider>
      <el-alert type="warning" show-icon :closable="false" title="核对后不可重复修改，请先核实供应商账单。"
         :description="row.state === 'PENDING' ? '核对后释放预留，按填写金额计入原账期。' : '在途已超过 30 分钟，请确认请求已停止，避免漏计迟到的费用。'" />
      <el-form-item label="实际费用（元）" required>
        <el-input v-model.trim="amount" :disabled="release" placeholder="确认为零费用时填写 0" maxlength="25" />
      </el-form-item>
      <el-form-item label="核对依据" required>
        <el-input v-model="note" type="textarea" :rows="2" placeholder="请填写对账凭据编号，勿填写密钥或对话内容" maxlength="300" show-word-limit />
      </el-form-item>
      <el-button type="primary" :disabled="!valid" :loading="saving" @click="resolve">{{ release ? '确认释放' : '确认结算' }}</el-button>
    </el-form>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { costApi, type CostCall } from '@/api/ai/cost'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import { money, unpriced, validCharge } from '../cost'

defineOptions({ name: 'CostCallDrawer' })
const props = defineProps<{ row: CostCall; manage: boolean }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const { isMobile } = useResponsive()
const links = computed(() => {
  const r = props.row
  return [['Agent', r.agentId], ['团队', r.teamId], ['BOT', r.botId], ['定时任务', r.jobId], ['执行', r.executionId],
    ['尝试', r.attemptNo], ['运行', r.runId], ['任务', r.taskId], ['评测批次', r.batchId]]
    .filter(([, id]) => id != null).map(([type, id]) => type + ' #' + id)
})
const release = props.row.state === 'RESERVED'
const amount = ref(release ? '0' : '')
const note = ref('')
const saving = ref(false)
const valid = computed(() => validCharge(amount.value) && !!note.value.trim())
const canResolve = computed(() => props.manage && (props.row.state === 'PENDING'
  || ((release || props.row.state === 'SENT') && Date.now() / 1000 - Number(props.row.createTime) >= 1800)))

/** 手工金额由管理员核对填写，不自动套用当前单价或预留金额。 */
async function resolve() {
  if (!canResolve.value || !valid.value || saving.value) return
  saving.value = true
  try {
    await costApi.resolve(props.row.id, amount.value, note.value.trim())
    ElMessage.success('账单已核对')
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.line { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; margin-bottom: 14px; }
p { line-height: 1.6; color: var(--el-text-color-secondary); font-size: 13px; }
code, .el-descriptions { overflow-wrap: anywhere; }
.el-alert { margin-bottom: 12px; }
</style>
