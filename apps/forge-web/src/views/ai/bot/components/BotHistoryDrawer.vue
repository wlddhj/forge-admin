<template>
  <el-drawer v-model="visible" :title="row?.botName + ' · 巡检记录'" size="min(660px, 100%)"
    destroy-on-close :close-on-click-modal="!acting">
    <div v-if="row" class="heading">
      <div>
        <strong>{{ row.templateName }}</strong>
        <span>负责人 {{ row.ownerName }} · 仅本人可见</span>
      </div>
      <el-button :loading="loading" :disabled="acting" @click="load()">刷新</el-button>
    </div>
    <p class="note">按时间倒序展示。重试沿用原窗口，重新查询当前数据。排队时预留 1 次，启动后计入当日额度。</p>
    <p v-if="error" role="alert" class="error">{{ error }}</p>
    <div v-loading="loading" class="log">
      <el-empty v-if="!loading && !error && !items.length" description="还没有巡检记录，可先手动试跑" />
      <article v-for="item in items" :key="item.id" class="event">
        <div class="line">
          <strong>{{ formatDateTime(item.windowTime) }}</strong>
          <dict-value :dict-type="DICT_TYPE.AI_BOT_TRIGGER" :value="item.triggerType" />
          <dict-value :dict-type="DICT_TYPE.AI_BOT_EXECUTION_STATE" :value="item.state" />
        </div>
        <div class="line meta">
          <span>尝试 #{{ item.attemptNo }}</span>
          <span>配置 v{{ item.revision }}</span>
          <span>当日上限 {{ item.dailyLimit }} 次</span>
          <dict-value :dict-type="DICT_TYPE.AI_BOT_BUDGET_STATE" :value="item.budgetState" />
        </div>
        <p v-if="item.message" :class="{ error: item.state === 'FAILED' }">{{ item.message }}</p>
        <div class="line">
          <span class="meta">#{{ item.id }} · {{ formatDateTime(item.createTime, true) }} 提交</span>
          <el-button v-if="item.runId && hasPermission('ai:agent:query')" type="primary" link
            @click="runDrawer?.open(item.runId)">
            运行 #{{ item.runId }}
          </el-button>
          <el-button v-if="item.state === 'SUCCEEDED' && canRun" type="primary" link
            :loading="draftLoading === item.id" @click="view(item)">
            {{ expanded === item.id ? '收起草稿' : '查看草稿' }}
          </el-button>
          <el-button v-if="item.state === 'FAILED' && item.retryable && canRun" type="primary" link :disabled="acting"
            @click="act(item, true)">
            重试
          </el-button>
          <el-button v-if="pending(item) && hasPermission('ai:bot:run')" link type="danger" :disabled="acting"
            @click="act(item, false)">
            取消巡检
          </el-button>
        </div>
        <!-- 业务名称是外部数据，只按纯文本排版，收起即清除。 -->
        <section v-if="expanded === item.id" class="draft">{{ draft }}</section>
      </article>
    </div>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="pageNum" v-model:page-size="pageSize" :total="total" @change="load()" />
    </template>
    <RunDetailDrawer ref="runDrawer" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessageBox, ElMessage } from 'element-plus'
import { botApi, type BotId, type BotExecution, type BotJob } from '@/api/ai/bot'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { formatDateTime } from '@/utils/dateFormat'
import RunDetailDrawer from '../../agent/run/components/RunDetailDrawer.vue'

// 切换岗位或关闭时停止刷新并销毁正文。父页在额度、执行状态可能变化时刷新列表。
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row?: BotJob }>()
const emit = defineEmits<{ success: [] }>()
const runDrawer = ref<InstanceType<typeof RunDetailDrawer>>()
const items = ref<BotExecution[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(20)
const loading = ref(false)
const acting = ref(false)
const error = ref('')
const draft = ref('')
const expanded = ref<BotId>()
const draftLoading = ref<BotId>()
const pending = (item: BotExecution) => item.state === 'QUEUED' || item.state === 'RUNNING'
const canRun = computed(() => hasPermission('ai:bot:run') && hasPermission('ai:agent:run'))
let timer: ReturnType<typeof setTimeout> | undefined
let requestId = 0
let draftId = 0
let session = 0

function clearDraft() {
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

watch([visible, () => props.row?.id], ([open]) => {
  stop()
  pageNum.value = 1
  if (open) void load()
}, { immediate: true })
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
    const result = await botApi.history(props.row.id, pageNum.value, pageSize.value)
    if (token !== requestId) return
    const finished = items.value.some(pending) && !result.list.some(pending)
    items.value = result.list
    total.value = Number(result.total)
    if (!poll) error.value = ''
    if (finished) emit('success')
    if (items.value.some(pending)) timer = setTimeout(() => void load(true), 3000)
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

async function view(item: BotExecution) {
  if (!props.row) return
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

async function act(item: BotExecution, retry: boolean) {
  const row = props.row
  if (!row || acting.value) return
  const current = session
  acting.value = true
  try {
    const confirmed = await ElMessageBox.confirm(retry
      ? '将用当前配置重新查询流程并调用模型，可能产生费用。继续重试吗？'
      : '取消后不再生成草稿。已发出的模型请求仍可能产生费用。确认取消吗？',
    retry ? '重试巡检' : '取消巡检').then(() => true, () => false)
    if (!confirmed || current !== session) return
    if (retry) await botApi.retry(row, item.id)
    else await botApi.cancel(row.id, item.id)
    if (current !== session) return
    ElMessage.success(retry ? '已提交重试' : '已取消巡检')
    emit('success')
    pageNum.value = 1
    await load()
  } catch {
    if (current === session) error.value = '操作未完成，请刷新并核对岗位状态和额度。'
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
.draft { margin-top: 12px; padding: 15px; border-left: 3px solid var(--el-color-primary); background: var(--el-fill-color-light); white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.8; }
.error { color: var(--el-color-danger); }
</style>
