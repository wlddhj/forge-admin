<template>
  <el-dialog v-model="visible" :title="manual ? '提交汇报审批' : '周期汇报规则'" width="min(510px, 95%)"
    align-center append-to-body destroy-on-close :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <div v-loading="loading" class="report-form">
      <strong>{{ row.botName }} <span v-if="manual"> · 巡检 #{{ executionId }}</span></strong>
      <el-alert v-if="error" type="error" :title="error" :closable="false" />
      <el-form v-else label-position="top" :disabled="saving || loading">
        <el-form-item v-if="!manual" class="toggle">
          <el-switch v-model="form.enabled" active-text="周期巡检成功后自动提审" @change="refreshMembers" />
        </el-form-item>
        <p v-if="!manual && !form.enabled" class="note">关闭后只保留本人草稿。手动试跑和失败重试始终需要单独提审。</p>
        <template v-else>
          <p class="note">审批通过后投递到站内收件箱。审批人须与负责人和接收人不同。</p>
          <el-alert v-if="memberNotice" type="warning" :title="memberNotice" :closable="false" />
          <el-form-item label="审批人" required>
            <el-select v-model="form.reviewerId" filterable clearable placeholder="选择一名独立审批人">
              <el-option v-for="user in reviewers" :key="user.id" :value="user.id" :label="label(user)" />
            </el-select>
          </el-form-item>
          <el-form-item :label="manual ? '接收人' : '常规接收人'" required>
            <el-select v-model="form.recipientId" filterable clearable placeholder="选择一名站内接收人">
              <el-option v-for="user in recipients" :key="user.id" :value="user.id" :label="label(user)" />
            </el-select>
          </el-form-item>
          <template v-if="!manual && row.capabilities?.metricLabel">
            <el-checkbox v-model="escalate">指标达到阈值时改投其他成员</el-checkbox>
            <section v-if="escalate" class="threshold">
              <div>{{ row.capabilities?.metricLabel }}达到 <el-input-number v-model="form.threshold" :min="1" :max="1000000" :precision="0" controls-position="right" /></div>
              <el-form-item label="升级接收人" required>
                <el-select v-model="form.escalationId" filterable clearable placeholder="只向这位成员投递，仍须审批">
                  <el-option v-for="user in escalationRecipients" :key="user.id" :value="user.id" :label="label(user)" />
                </el-select>
              </el-form-item>
            </section>
          </template>
          <p class="note">
            仅列出有 BOT 巡检和{{ row.capabilities?.permissionLabel }}权限，且具备审批汇报或接收汇报权限的成员。
            <el-button link type="primary" @click="refreshMembers">刷新人选</el-button>
          </p>
        </template>
      </el-form>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button v-if="error" @click="load">重新加载</el-button>
      <el-button v-else type="primary" :loading="saving" :disabled="loading || !complete" @click="save">{{ manual ? '提交审批' : '保存规则' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { BotJob, BotId } from '@/api/ai/bot'
import { botReportApi, type ReportCandidates, type ReportMember, type ReportRule } from '@/api/ai/botReport'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'

// 有执行编号时只提交这份草稿，否则编辑暂停岗位的周期规则。保存成功由父页面刷新岗位版本。
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row: BotJob; executionId?: BotId }>()
const emit = defineEmits<{ success: [] }>()
const store = useUserStore()
const manual = computed(() => props.executionId != null)
const empty = (): ReportRule => ({ revision: 0, enabled: false, reviewerId: null, recipientId: null, threshold: null, escalationId: null })
const form = ref<ReportRule>(empty())
const members = ref<ReportCandidates>({ reviewers: [], recipients: [] })
const memberError = ref('')
const removed = ref('')
const escalate = ref(false)
const error = ref('')
const loading = ref(false)
const saving = ref(false)
const same = (a: BotId, b?: BotId | null) => b != null && String(a) === String(b)
const label = (user: ReportMember) => (user.nickname || '用户') + ' · #' + user.id
const active = computed(() => manual.value || form.value.enabled)
// 服务端已按职责过滤。再排除当前表单中承担互斥职责的人选，编号兼容长整型字符串。
const reviewers = computed(() => members.value.reviewers.filter(u => !same(u.id, store.userInfo?.userId)
  && !same(u.id, form.value.recipientId) && !same(u.id, form.value.escalationId)))
const recipients = computed(() => members.value.recipients.filter(u => !same(u.id, form.value.reviewerId)
  && !same(u.id, form.value.escalationId)))
const escalationRecipients = computed(() => members.value.recipients.filter(u => !same(u.id, form.value.reviewerId)
  && !same(u.id, form.value.recipientId)))
const contains = (list: ReportMember[], id?: BotId | null) => list.some(u => same(u.id, id))
const complete = computed(() => !active.value || (!memberError.value
  && contains(reviewers.value, form.value.reviewerId) && contains(recipients.value, form.value.recipientId)
  && (!escalate.value || (!!form.value.threshold && contains(escalationRecipients.value, form.value.escalationId)))))
const memberNotice = computed(() => {
  if (loading.value) return ''
  if (memberError.value) return memberError.value
  const invalid = !complete.value ? removed.value : ''
  if (!reviewers.value.length || !recipients.value.length || (escalate.value && !escalationRecipients.value.length)) {
    const role = !reviewers.value.length ? '审批人' : !recipients.value.length ? '接收人' : '升级接收人'
    return invalid + '暂无可选的' + role + '。请检查人选是否重复，或请管理员核对成员的数据范围、角色和租户套餐。'
  }
  return invalid
})
let sequence = 0

// 加载规则与选人分开处理。成员失权或目录暂不可用时，负责人仍能关闭原规则。
async function load() {
  const token = ++sequence
  form.value = empty()
  error.value = memberError.value = removed.value = ''
  members.value = { reviewers: [], recipients: [] }
  escalate.value = false
  if (!visible.value) return
  loading.value = true
  try {
    if (!manual.value) {
      const rule = await botReportApi.rule(props.row.id)
      if (token !== sequence) return
      form.value = { ...rule }
      // 下线指标后不能在隐藏状态下沿用旧阈值。保留关闭规则的入口，由负责人重新确认。
      escalate.value = !!props.row.capabilities?.metricLabel && rule.threshold != null
    }
    if (active.value) await refreshMembers()
  } catch {
    if (token === sequence) error.value = '规则加载失败，请检查权限后重试。'
  } finally {
    if (token === sequence) loading.value = false
  }
}

async function refreshMembers() {
  if (!visible.value || !active.value) return
  const token = ++sequence
  loading.value = true
  memberError.value = removed.value = ''
  try {
    const choices = await botReportApi.candidates(props.row.id)
    if (token !== sequence) return
    members.value = choices
    // 刷新后显式移除已失效的人选，保留合法选择和阈值，不用其他成员自动替换。
    const invalid: string[] = []
    const check = (key: 'reviewerId' | 'recipientId' | 'escalationId', name: string, list: ReportMember[]) => {
      const id = form.value[key]
      if (id == null) return
      const match = list.find(user => same(user.id, id))
      if (!match) invalid.push(name + ' #' + id)
      form.value[key] = match?.id ?? null
    }
    check('reviewerId', '审批人', choices.reviewers)
    check('recipientId', '接收人', choices.recipients)
    check('escalationId', '升级接收人', choices.recipients)
    if (invalid.length) removed.value = invalid.join('、') + ' 已不可选，请重新选择。'
  } catch {
    if (token !== sequence) return
    members.value = { reviewers: [], recipients: [] }
    memberError.value = '未能获取可选成员，请核对权限后刷新人选。'
  } finally {
    if (token === sequence) loading.value = false
  }
}

watch([visible, () => props.row.id, () => props.executionId], load, { immediate: true })
// 取消升级后释放旧人选，避免隐藏的字段继续排斥审批人或常规接收人。
watch(escalate, enabled => {
  if (enabled) return
  form.value.threshold = form.value.escalationId = null
})
watch([() => store.tenantId, () => store.userInfo?.userId, () => hasPermission('ai:bot:query'),
  () => hasPermission('ai:bot:report'), () => hasPermission('ai:bot:edit'), () => hasPermission('ai:bot:toggle')],
  () => { visible.value = false; sequence++ })
onBeforeUnmount(() => { sequence++ })

async function save() {
  if (saving.value || loading.value || !visible.value || error.value) return
  const { revision, enabled, reviewerId, recipientId, threshold, escalationId } = form.value
  const upgrade = active.value && !manual.value && escalate.value
  if (!complete.value) {
    ElMessage.warning('请补全审批人、接收人和已启用的升级条件')
    return
  }
  const token = sequence
  saving.value = true
  try {
    if (props.executionId != null && reviewerId && recipientId) {
      const id = await botReportApi.submit(props.row.id, props.executionId, { reviewerId, recipientId })
      if (token === sequence) ElMessage.success('汇报 #' + id + '，可在汇报记录中查看状态')
    } else if (!manual.value) {
      await botReportApi.configure(props.row.id, {
        enabled, revision, reviewerId: enabled ? reviewerId : null, recipientId: enabled ? recipientId : null,
        threshold: upgrade ? threshold : null, escalationId: upgrade ? escalationId : null
      })
      if (token === sequence) ElMessage.success(enabled ? '规则已保存，启用周期巡检后生效' : '已关闭自动提审')
    } else return
    if (token !== sequence) return
    visible.value = false
    emit('success')
  } catch {
    // 请求层展示具体原因。提交期间人选资格可能变化，刷新时只移除已失效的选择。
    if (token === sequence && active.value) await refreshMembers()
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.report-form { min-height: 115px; overflow-wrap: anywhere; }
.report-form strong { display: block; margin-bottom: 12px; }
.note { margin: 8px 0 14px; color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.toggle, .threshold :deep(.el-form-item) { margin-bottom: 0; }
.threshold { background: var(--el-fill-color-light); border-radius: 6px; padding: 12px; }
.threshold > div:first-child { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; margin-bottom: 12px; }
.threshold .el-input-number { width: 128px; }
</style>
