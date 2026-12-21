<template>
  <el-drawer v-model="visible" :title="title" size="min(660px, 100%)"
    destroy-on-close :close-on-click-modal="!acting">
    <div v-if="row" class="heading">
      <div v-if="isBot(row)">
        <strong>{{ row.templateName }}</strong>
        <span>负责人 {{ row.ownerName }} · 仅本人可见</span>
      </div>
      <div v-else>
        <strong>{{ row.teamCode ? '团队' : 'Agent' }} · {{ row.teamCode || row.agentCode }}</strong>
        <span>租户任务 · 不使用个人身份</span>
      </div>
      <el-button :loading="loading" :disabled="acting" @click="load()">刷新</el-button>
    </div>
    <p v-if="capabilities?.serviceIdentity" class="note">每次尝试按原窗口重新抽样，已发出的 MCP 调用计次。全部查询成功后才启动模型。更换绑定后旧结果不可读。</p>
    <p v-else-if="bot" class="note">按时间倒序展示。重试沿用原窗口，重新查询当前数据。排队时预留 1 次，启动后计入当日额度。</p>
    <p v-else class="note">按提交时间倒序。需要审批时请在人工待办处理，审批后这里会自动更新。有明细权限时可点击运行编号查看结果。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <div v-loading="loading" class="log">
      <el-empty v-if="!loading && !error && !items.length" :description="bot ? '还没有巡检记录，可先手动试跑' : '暂无执行记录，升级前的结果可在运行历史查看'" />
      <article v-for="item in items" :key="item.id" class="event">
        <div class="line">
          <strong>{{ formatDateTime(item.windowTime, !bot) }}</strong>
          <dict-value :dict-type="bot ? DICT_TYPE.AI_BOT_TRIGGER : DICT_TYPE.AI_JOB_TRIGGER" :value="item.triggerType" />
          <dict-value :dict-type="bot ? DICT_TYPE.AI_BOT_EXECUTION_STATE : DICT_TYPE.AI_JOB_EXECUTION_STATE" :value="item.state" />
        </div>
        <div class="line meta">
          <span>尝试 #{{ item.attemptNo }}</span>
          <template v-if="!bot && item.approvalStatus">
            <span>人工审批</span>
            <dict-value :dict-type="DICT_TYPE.AI_AGENT_TODO_STATUS" :value="item.approvalStatus" />
          </template>
          <template v-if="bot && 'budgetState' in item">
            <span>配置 v{{ item.revision }}</span>
            <span v-if="item.identityId">身份 #{{ item.identityId }} · v{{ item.identityRevision }}</span>
            <span>当日上限 {{ item.dailyLimit }} 次</span>
            <dict-value :dict-type="DICT_TYPE.AI_BOT_BUDGET_STATE" :value="item.budgetState" />
          </template>
          <span v-else-if="item.finishTime">{{ formatDateTime(item.finishTime, true) }} 结束</span>
        </div>
        <p v-if="item.message" :class="{ error: item.state === 'FAILED' }">{{ item.message }}</p>
        <div class="line">
          <span class="meta">#{{ item.id }} · {{ formatDateTime(item.createTime, true) }} 提交</span>
          <el-button v-if="item.runId && (bot || item.runReadable) && hasPermission('ai:agent:query')" type="primary" link
            @click="runDrawer?.open(item.runId)">
            运行 #{{ item.runId }}
          </el-button>
          <span v-else-if="!bot && item.runId" class="meta">运行 #{{ item.runId }} · 仅摘要</span>
          <el-button v-if="bot && item.state === 'SUCCEEDED' && canRun && sameBinding(item)" type="primary" link
            :loading="draftLoading === item.id" @click="view(item)">
            {{ expanded === item.id ? '收起' : '查看' }}{{ capabilities?.reportable ? '草稿' : '结果' }}
          </el-button>
          <el-button v-if="item.state === 'FAILED' && item.retryable && !item.approvalHandoff && canRun && sameBinding(item)" type="primary" link :disabled="acting"
            @click="act(item, true)">
            重试
          </el-button>
          <el-button v-if="active(item) && !item.approvalHandoff && canCancel" link type="danger" :disabled="acting"
            @click="act(item, false)">
            {{ bot ? '取消巡检' : '取消执行' }}
          </el-button>
        </div>
        <!-- 业务名称是外部数据，只按纯文本排版，收起即清除。 -->
        <section v-if="expanded === item.id" class="draft">{{ draft }}</section>
        <el-button v-if="expanded === item.id && bot && capabilities?.reportable && canRun && hasPermission('ai:bot:report')" class="submit"
          size="small" type="primary" plain @click="reporting = true">
          提交汇报审批
        </el-button>
      </article>
    </div>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="pageNum" v-model:page-size="pageSize" :total="total" @change="load()" />
    </template>
    <BotReportDialog v-if="capabilities?.reportable && reporting && expanded != null && row && isBot(row) && canRun && hasPermission('ai:bot:report')"
      v-model="reporting"
      :row="row" :execution-id="expanded" />
    <RunDetailDrawer ref="runDrawer" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { agentJobApi, type AgentJob } from '@/api/ai/agent'
import type { ExecutionSummary, ScheduleId } from '@/api/ai/schedule'
import { botApi, type BotExecution, type BotJob } from '@/api/ai/bot'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { formatDateTime } from '@/utils/dateFormat'
import BotReportDialog from '../bot/components/BotReportDialog.vue'
import { canRunBot } from '../bot/templateAccess'
import { useUserStore } from '@/stores/user'
import RunDetailDrawer from '../agent/run/components/RunDetailDrawer.vue'

/** 共用执行记录抽屉。传入原岗位或任务行，按来源隔离权限、接口和展示。执行变化后通知父页刷新。 */
type Target = BotJob | Pick<AgentJob, 'id' | 'jobName' | 'teamCode' | 'agentCode' | 'lastRunId'>
const isBot = (row: Target): row is BotJob => 'botName' in row
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row?: Target }>()
const bot = computed(() => !!props.row && isBot(props.row))
const store = useUserStore()
const capabilities = computed(() => props.row && isBot(props.row) ? props.row.capabilities : null)
// 原绑定变更后不提供旧结果或重试入口，服务端仍按已保存快照复核权限。
function sameBinding(item: ExecutionSummary | BotExecution) {
  const row = props.row
  return !capabilities.value?.serviceIdentity || (!!row && isBot(row) && 'identityId' in item && item.identityId != null
    && String(item.identityId) === String(row.identityId) && item.identityRevision === row.identityRevision)
}
const title = computed(() => {
  const row = props.row
  if (!row) return ''
  return isBot(row) ? row.botName + ' · 巡检记录' : row.jobName + ' · 执行记录'
})
const emit = defineEmits<{ success: [] }>()
const runDrawer = ref<InstanceType<typeof RunDetailDrawer>>()
const items = ref<(ExecutionSummary | BotExecution)[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const acting = ref(false)
const error = ref('')
const reporting = ref(false)
const draft = ref('')
const expanded = ref<ScheduleId>()
const draftLoading = ref<ScheduleId>()
const active = (item: ExecutionSummary) => item.state === 'QUEUED' || item.state === 'RUNNING'
// 等待人工办理时仍跟踪原运行。关联运行不可用时停止轮询，避免历史记录无限请求。
const pending = (item: ExecutionSummary) => active(item) || (item.state === 'WAITING_APPROVAL' && item.runId != null)
const canCancel = computed(() => bot.value
  ? hasPermission('ai:bot:run')
  : hasPermission('ai:agent:query') && hasPermission('ai:agent:job:run'))
const canRun = computed(() => bot.value ? canRunBot(capabilities.value) : canCancel.value)
let timer: ReturnType<typeof setTimeout> | undefined
let requestId = 0
let draftId = 0
let session = 0

function clearDraft() {
  reporting.value = false
  draftId++
  expanded.value = draftLoading.value = undefined
  draft.value = ''
}

function stop() {
  session++
  requestId++
  clearTimeout(timer)
  clearDraft()
  items.value = []
  total.value = 0
  acting.value = loading.value = false
  error.value = ''
}

// 两种来源可能恰好编号相同。切换来源时同步丢弃在途列表和草稿，禁止串读。
watch([visible, bot, () => props.row?.id], ([open]) => {
  stop()
  pageNum.value = 1
  if (open) void load()
}, { immediate: true })
// 页面保活时权限可能改变，撤销读取资格后立即释放正文和未返回的请求。
watch([canRun, () => hasPermission('ai:bot:query'), () => store.userInfo?.permissions?.join(',')], () => {
  if (bot.value) clearDraft()
})
watch(() => hasPermission('ai:bot:report'), () => { reporting.value = false })
onBeforeUnmount(stop)

async function load(poll = false) {
  if (!visible.value || !props.row) return
  clearTimeout(timer)
  const token = ++requestId
  if (!poll) {
    clearDraft()
    loading.value = true
  }
  try {
    const api = bot.value ? botApi : agentJobApi
    const result = await api.history(props.row.id, pageNum.value, pageSize.value)
    if (token !== requestId) return
    const finished = items.value.some(pending) && !result.list.some(pending)
    // 任务可能在首次查询前已执行完，或仍在运行时已经关联编号。只用首页更新最近运行。
    const runId = pageNum.value === 1 && !isBot(props.row) ? result.list.find(item => item.runId)?.runId : null
    const previous = items.value.find(item => item.runId)?.runId ?? (isBot(props.row) ? null : props.row.lastRunId)
    items.value = result.list
    total.value = Number(result.total)
    if (!poll) error.value = ''
    if (finished || (runId && String(runId) !== String(previous))) emit('success')
    if (items.value.some(pending)) {
      const delay = items.value.some(active) ? 3000 : 10000
      timer = setTimeout(() => void load(true), delay)
    }
  } catch {
    if (token === requestId) {
      clearDraft()
      items.value = []
      error.value = '记录加载失败，请刷新重试。'
    }
  } finally {
    if (token === requestId) loading.value = false
  }
}

async function view(item: ExecutionSummary) {
  if (!props.row || !isBot(props.row) || !canRun.value) return
  const close = expanded.value === item.id
  clearDraft()
  if (close) return
  const token = draftId
  draftLoading.value = item.id
  error.value = ''
  try {
    const text = await botApi.draft(props.row.id, item.id)
    if (token !== draftId) return
    draft.value = text
    expanded.value = item.id
  } catch {
    if (token === draftId) error.value = '草稿不可用，请核对当前账号和业务查询权限。'
  } finally {
    if (token === draftId) draftLoading.value = undefined
  }
}

async function act(item: ExecutionSummary, retry: boolean) {
  const row = props.row
  if (!row || acting.value || item.approvalHandoff || !(retry ? canRun.value : canCancel.value)) return
  const current = session
  acting.value = true
  try {
    const actionName = (retry ? '重试' : '取消') + (isBot(row) ? '巡检' : '执行')
    const prompt = retry
      ? capabilities.value?.serviceIdentity ? '将重新查询当前授权的样本，消耗 MCP 额度并可能产生模型费用。确认重试吗？'
        : '将使用当前配置重新执行，可能产生模型费用。确认重试吗？'
      : '已发出的请求和已执行的操作无法撤回。确认取消吗？'
    const confirmed = await ElMessageBox.confirm(prompt, actionName).then(() => true, () => false)
    if (!confirmed || current !== session) return
    if (isBot(row)) {
      if (retry) await botApi.retry(row, item.id)
      else await botApi.cancel(row.id, item.id)
    } else if (retry) await agentJobApi.retry(row.id, item.id)
    else await agentJobApi.cancel(row.id, item.id)
    if (current !== session) return
    ElMessage.success(retry ? '已提交重试' : '已取消本次执行')
    emit('success')
    pageNum.value = 1
    await load()
  } catch {
    if (current === session) error.value = '操作未完成，请刷新并核对当前状态和权限。'
  } finally {
    if (current === session) acting.value = false
  }
}
</script>

<style scoped>
.heading, .line { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.heading { justify-content: space-between; }
.heading span { display: block; margin-top: 6px; }
.heading span, .meta, .note { font-size: 13px; color: var(--el-text-color-secondary); }
.note { line-height: 1.65; }
.log { min-height: 100px; }
.event { padding: 18px 0; border-top: 1px solid var(--el-border-color-lighter); font-size: 14px; }
.event p { margin: 8px 0; }
.line + .line { margin-top: 10px; }
.line .el-button { margin-left: 0; }
.submit { margin-top: 10px; }
.draft { margin-top: 12px; padding: 15px; border-left: 3px solid var(--el-color-primary); background: var(--el-fill-color-light); white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.8; }
.error { color: var(--el-color-danger); }
</style>
