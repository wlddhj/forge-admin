<template>
  <el-drawer v-model="visible" title="BOT 汇报记录" size="min(640px, 100%)" destroy-on-close>
    <div class="controls">
      <el-radio-group v-model="box" aria-label="收发范围" @change="reset">
        <el-radio-button v-if="receive" value="inbox">收到的汇报</el-radio-button>
        <el-radio-button v-if="report" value="outbox">我的提审</el-radio-button>
      </el-radio-group>
      <el-button :loading="loading" @click="load()">刷新</el-button>
    </div>
    <p class="note">{{ inbox ? '仅显示已投递给本人的站内汇报。打开时重新校验对应的业务权限。' : '每份草稿向同一接收人最多投递一次。待审批的汇报由指定成员在「我的 Agent 待办」办理。' }}</p>
    <section v-loading="loading" class="records">
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <el-empty v-else-if="!rows.length && !loading" :description="inbox ? '还没有收到汇报' : '还没有汇报提审记录'" />
      <article v-for="item in rows" :key="item.id">
        <div class="line">
          <strong>汇报 #{{ item.id }}</strong>
          <dict-value :dict-type="DICT_TYPE.AI_BOT_REPORT_EVENT" :value="item.eventType" />
          <dict-value :dict-type="DICT_TYPE.AI_BOT_REPORT_STATE" :value="item.state" />
          <el-button v-if="inbox" type="primary" link :loading="opening === item.id" @click="read(item)">
            {{ expanded === item.id ? '收起汇报' : '查看汇报' }}
          </el-button>
        </div>
        <p v-if="inbox">发起人 {{ person(item.ownerId) }} · {{ formatDateTime(item.deliveredTime, true) }} 收到</p>
        <template v-else>
          <p>接收人 {{ person(item.recipientId) }} · 审批人 {{ person(item.reviewerId) }}</p>
          <p v-if="item.state === 'BLOCKED' || item.state === 'FAILED'" class="error">未投递，请核对岗位状态、汇报来源和成员权限。确认后可重新巡检。</p>
          <p v-if="item.deliveredTime" class="note">{{ formatDateTime(item.deliveredTime, true) }} 已送达</p>
        </template>
        <div class="note">
          巡检 #{{ item.executionId }}<span v-if="!inbox"> · {{ formatDateTime(item.createTime, true) }} 登记</span>
          <span v-if="!inbox && item.approvalRunId"> · 审批运行 #{{ item.approvalRunId }}</span>
        </div>
        <p v-if="readError === item.id" role="alert" class="error">汇报暂不可读，请检查当前权限或刷新。</p>
        <div v-if="expanded === item.id" class="body">{{ body }}</div>
      </article>
    </section>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load()" />
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { botReportApi, type ReportSummary } from '@/api/ai/botReport'
import type { BotId } from '@/api/ai/bot'
import { getAllUsersSimple } from '@/api/system'
import { hasPermission } from '@/directives/permission'
import { DICT_TYPE } from '@/constants/dict'
import { useUserStore } from '@/stores/user'
import { formatDateTime } from '@/utils/dateFormat'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'

// 只读取本人收发的摘要，按需加载正文。关闭、切换租户或权限变化时丢弃所有旧请求。
const visible = defineModel<boolean>({ required: true })
const store = useUserStore()
const report = computed(() => hasPermission('ai:bot:report'))
const receive = computed(() => hasPermission('ai:bot:receive'))
const box = ref<'inbox' | 'outbox'>(report.value ? 'outbox' : 'inbox')
const inbox = computed(() => box.value === 'inbox')
const page = ref(1)
const size = ref(20)
const total = ref(0)
const rows = ref<ReportSummary[]>([])
const names = ref(new Map<string, string>())
const person = (id: BotId) => [names.value.get(String(id)), '#' + id].filter(Boolean).join(' ')
const loading = ref(false)
const error = ref('')
const opening = ref<BotId>()
const expanded = ref<BotId>()
const readError = ref<BotId>()
const body = ref('')
let timer: ReturnType<typeof setTimeout> | undefined
let sequence = 0
let content = 0
let session = 0

function clearBody() {
  content++
  opening.value = expanded.value = readError.value = undefined
  body.value = ''
}

function clear() {
  session++
  sequence++
  clearTimeout(timer)
  rows.value = []
  names.value.clear()
  total.value = 0
  clearBody()
}

async function load(poll = false) {
  const token = ++sequence
  clearTimeout(timer)
  if (!visible.value || !(inbox.value ? receive.value : report.value)) return
  if (!poll) {
    clearBody()
    loading.value = true
    rows.value = []
    error.value = ''
  }
  try {
    const result = await botReportApi.list(box.value, page.value, size.value)
    if (token !== sequence) return
    rows.value = result.list
    total.value = Number(result.total)
    if (!inbox.value && rows.value.some(item => ['NEW', 'WAITING', 'READY'].includes(item.state))) {
      timer = setTimeout(() => void load(true), rows.value.some(item => item.state === 'NEW' || item.state === 'READY') ? 3000 : 10000)
    }
  } catch {
    if (token === sequence) {
      clear()
      loading.value = false
      error.value = '汇报记录加载失败，请检查权限后刷新。'
    }
  } finally {
    if (token === sequence) loading.value = false
  }
}

function reset() {
  page.value = 1
  total.value = 0
  void load()
}

async function read(item: ReportSummary) {
  const closing = expanded.value === item.id
  clearBody()
  if (closing || !visible.value || !inbox.value || !receive.value) return
  const token = content
  opening.value = item.id
  try {
    const text = await botReportApi.received(item.id)
    if (token !== content) return
    body.value = text
    expanded.value = item.id
  } catch {
    if (token === content) readError.value = item.id
  } finally {
    if (token === content) opening.value = undefined
  }
}

watch(visible, open => {
  clear()
  if (!open) return
  const token = session
  // 人员名称只使用本人的可见目录，离职或超出范围时保留编号。
  getAllUsersSimple().then(users => {
    if (token === session) names.value = new Map(users.map(u => [String(u.id), u.nickname]))
  }).catch(() => { /* 目录不可用不影响收件 */ })
  reset()
}, { immediate: true })
watch([() => store.tenantId, () => store.userInfo?.userId, receive, report,
  () => hasPermission('ai:bot:query'), () => store.userInfo?.permissions?.join(',')],
  () => { clear(); visible.value = false })
onBeforeUnmount(clear)
</script>

<style scoped>
.controls, .line { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.controls { justify-content: space-between; }
.records { min-height: 120px; }
article { padding: 16px 0; font-size: 14px; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.note { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.65; }
.error { color: var(--el-color-danger); }
.body { margin-top: 12px; padding: 14px; border-left: 3px solid var(--el-color-primary); background: var(--el-fill-color-light); white-space: pre-wrap; line-height: 1.8; }
</style>
