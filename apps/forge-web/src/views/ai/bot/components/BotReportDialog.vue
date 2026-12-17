<template>
  <el-dialog v-model="visible" :title="manual ? '提交汇报审批' : '周期汇报规则'" width="min(510px, 95%)"
    align-center append-to-body destroy-on-close :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <div v-loading="loading" class="report-form">
      <strong>{{ row.botName }} <span v-if="manual"> · 巡检 #{{ executionId }}</span></strong>
      <el-alert v-if="error" type="error" :title="error" :closable="false" />
      <el-form v-else label-position="top" :disabled="saving || loading">
        <el-form-item v-if="!manual" class="toggle">
          <el-switch v-model="form.enabled" active-text="周期巡检成功后自动提审" />
        </el-form-item>
        <p v-if="!manual && !form.enabled" class="note">关闭后只保留本人草稿。手动试跑和失败重试始终需要单独提审。</p>
        <template v-else>
          <p class="note">审批通过后投递到指定成员的站内收件箱。审批人不能是负责人或接收人。</p>
          <el-form-item label="审批人" required>
            <el-select v-model="form.reviewerId" filterable clearable placeholder="选择一名独立审批人">
              <el-option v-for="user in people" :key="user.id" :value="user.id" :label="label(user)"
                :disabled="same(user.id, store.userInfo?.userId) || same(user.id, form.recipientId) || same(user.id, form.escalationId)" />
            </el-select>
          </el-form-item>
          <el-form-item :label="manual ? '接收人' : '常规接收人'" required>
            <el-select v-model="form.recipientId" filterable clearable placeholder="选择一名站内接收人">
              <el-option v-for="user in people" :key="user.id" :value="user.id" :label="label(user)"
                :disabled="same(user.id, form.reviewerId) || same(user.id, form.escalationId)" />
            </el-select>
          </el-form-item>
          <template v-if="!manual">
            <el-checkbox v-model="escalate">积压达到阈值时改投其他成员</el-checkbox>
            <section v-if="escalate" class="threshold">
              <div>首位流程积压达到 <el-input-number v-model="form.threshold" :min="1" :max="1000000" :precision="0" controls-position="right" /> 件</div>
              <el-form-item label="升级接收人" required>
                <el-select v-model="form.escalationId" filterable clearable placeholder="只向这位成员投递，仍须审批">
                  <el-option v-for="user in people" :key="user.id" :value="user.id" :label="label(user)"
                    :disabled="same(user.id, form.reviewerId) || same(user.id, form.recipientId)" />
                </el-select>
              </el-form-item>
            </section>
          </template>
          <p class="note">两方均需有流程实例查询权，并分别具备汇报审批或接收权限。提交时会重新校验。</p>
        </template>
      </el-form>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button v-if="error" @click="load">重新加载</el-button>
      <el-button v-else type="primary" :loading="saving" :disabled="loading" @click="save">{{ manual ? '提交审批' : '保存规则' }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getAllUsersSimple, type UserSimple } from '@/api/system'
import type { BotJob, BotId } from '@/api/ai/bot'
import { botReportApi, type ReportRule } from '@/api/ai/botReport'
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
const people = ref<UserSimple[]>([])
const escalate = ref(false)
const error = ref('')
const loading = ref(false)
const saving = ref(false)
const same = (a: BotId, b?: BotId | null) => b != null && String(a) === String(b)
const label = (user: UserSimple) => (user.nickname || '用户') + ' · #' + user.id
let sequence = 0

async function load() {
  const token = ++sequence
  form.value = empty()
  error.value = ''
  people.value = []
  escalate.value = false
  if (!visible.value) return
  loading.value = true
  try {
    const [members, rule] = await Promise.all([getAllUsersSimple(), manual.value ? null : botReportApi.rule(props.row.id)])
    if (token !== sequence) return
    people.value = members
    if (rule) {
      form.value = { ...rule }
      escalate.value = rule.threshold != null
    }
  } catch {
    if (token === sequence) error.value = '加载失败，请重新检查成员和汇报权限。'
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
  const active = manual.value || enabled
  const upgrade = active && !manual.value && escalate.value
  if (active && (!reviewerId || !recipientId || (upgrade && (!threshold || !escalationId)))) {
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
        enabled, revision, reviewerId: active ? reviewerId : null, recipientId: active ? recipientId : null,
        threshold: upgrade ? threshold : null, escalationId: upgrade ? escalationId : null
      })
      if (token === sequence) ElMessage.success(enabled ? '规则已保存，启用周期巡检后生效' : '已关闭自动提审')
    } else return
    if (token !== sequence) return
    visible.value = false
    emit('success')
  } catch {
    // 请求层提示具体原因，保留本次人选以便更正。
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
