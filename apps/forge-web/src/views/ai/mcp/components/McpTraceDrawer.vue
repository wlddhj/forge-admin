<template>
  <el-drawer v-model="visible" :title="'调用诊断 · #' + callId" :size="isMobile ? '100%' : '560px'"
    append-to-body destroy-on-close>
    <div v-loading="loading" class="diagnosis">
      <div v-if="failed" class="retry">
        无法读取调用记录，请核对权限后重试。
        <el-button link type="primary" @click="load">重新加载</el-button>
      </div>
      <template v-else-if="detail">
        <div class="summary">
          <div class="line">
            <strong>{{ detail.toolTitle || detail.call.remoteTool || toolName(detail.call.toolCode) }}</strong>
            <DictValue :dict-type="DICT_TYPE.AI_MCP_RESULT" :value="detail.call.resultCode" />
          </div>
          <div class="meta">
            {{ detail.call.serviceCode || '未登记服务' }}
            <template v-if="detail.toolTitle && detail.call.remoteTool"> · {{ detail.call.remoteTool }}</template>
            · {{ formatDateTime(detail.call.createTime, true) }}
          </div>
        </div>
        <div v-if="detail.advice || detail.call.timeoutDetail" class="hint" role="status">
          <el-icon><InfoFilled /></el-icon>
          <div>
            <strong v-if="detail.call.timeoutDetail">{{ detail.call.timeoutDetail }}</strong>
            <p>{{ detail.advice }}</p>
          </div>
        </div>
        <dl>
          <dt>调用类型</dt><dd>{{ toolName(detail.call.toolCode) }}</dd>
          <template v-if="detail.call.botIdentityId">
            <dt>服务身份</dt><dd>BOT #{{ detail.call.botIdentityId }} · 授权版本 {{ detail.call.botRevision }}</dd>
            <template v-if="detail.call.botExecutionId">
              <dt>巡检尝试</dt><dd>#{{ detail.call.botExecutionId }}</dd>
            </template>
          </template>
          <template v-if="detail.repository">
            <dt>目标仓库</dt><dd>{{ detail.repository }}</dd>
          </template>
          <dt>工具查询</dt><dd>{{ dispatch }}</dd>
          <template v-if="detail.approvalMode">
            <dt>审批方式</dt>
            <dd>
              <DictValue :dict-type="DICT_TYPE.AI_TOOL_APPROVAL" :value="detail.approvalMode" />
              <span v-if="detail.approvalMode === 'FIRST' && detail.approved === false">已复用同会话审批</span>
              <span v-else-if="detail.approved">本轮已批准</span>
            </dd>
          </template>
          <template v-if="detail.authenticated != null">
            <dt>仓库核验</dt><dd>{{ detail.authenticated ? '使用服务令牌' : '匿名核验' }}</dd>
          </template>
          <template v-if="detail.runId">
            <dt>关联运行</dt>
            <dd>
              <el-button v-if="!fromRun" link type="primary" @click="emit('run', detail.runId)">运行 #{{ detail.runId }}</el-button>
              <span v-else>运行 #{{ detail.runId }}</span>
              <span v-if="detail.agentName" class="agent" title="当前 Agent 名称">{{ detail.agentName }}</span>
            </dd>
          </template>
        </dl>
        <section aria-label="执行阶段">
          <div class="line">
            <strong>执行阶段</strong>
            <span v-if="detail.call.elapsedMs != null">总耗时 {{ detail.call.elapsedMs }} ms</span>
          </div>
          <ol v-if="detail.steps.length">
            <li v-for="(step, index) in detail.steps" :key="index" :class="{ stopped: interrupted && index === detail.steps.length - 1 }">
              <span>{{ step.title }}</span>
              <span class="track" aria-hidden="true"><i :style="{ width: step.elapsedMs / longest * 100 + '%' }" /></span>
              <span class="time">{{ step.elapsedMs }} ms</span>
            </li>
          </ol>
          <p v-else class="meta">{{ detail.call.resultCode === 'PENDING' ? '调用结束后可查看已记录的阶段。' : '暂无追踪数据，保留原始调用摘要。' }}</p>
        </section>
      </template>
    </div>
    <template #footer>
      <el-button v-if="detail?.call.resultCode === 'PENDING'" :loading="loading" @click="load">刷新状态</el-button>
      <el-button @click="visible = false">关闭</el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { InfoFilled } from '@element-plus/icons-vue'
import { mcpApi, type McpCallDetail } from '@/api/ai/mcp'
import DictValue from '@/components/DictValue.vue'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'

/** 最近调用、历史列表及运行详情共用。由运行进入时不重复打开原抽屉，编号按字符串传递。 */
const props = defineProps<{ callId: string; fromRun?: boolean }>()
const emit = defineEmits<{ run: [runId: string] }>()
const visible = defineModel<boolean>({ required: true })
const { isMobile } = useResponsive()
const { getDictLabel: toolName } = useDict(DICT_TYPE.AI_MCP_TOOL)
const detail = ref<McpCallDetail>()
const loading = ref(false)
const failed = ref(false)
let request: AbortController | undefined

// 返回 HTTP 响应并不表示业务成功。握手、发现和仓库核验都没有发送工具查询参数。
const dispatch = computed(() => {
  const item = detail.value
  if (item?.call.toolCode === 'MCP_DISCOVERY') return '仅测试连接，不执行工具'
  if (item?.attempted == null) return '无法确认是否发起'
  if (!item.attempted) return '未发起工具查询'
  return item.responded ? '已收到远端响应' : '已尝试发送，未确认远端是否收到'
})
const interrupted = computed(() => detail.value && !['SUCCESS', 'NOT_FOUND', 'PENDING'].includes(detail.value.call.resultCode))
const longest = computed(() => Math.max(1, ...(detail.value?.steps.map(step => step.elapsedMs) ?? [])))

// 关闭或切换记录时立即清空上次详情，迟到响应不得写入新的抽屉。
async function load() {
  request?.abort()
  detail.value = undefined
  failed.value = false
  if (!visible.value || !props.callId) return
  const current = request = new AbortController()
  loading.value = true
  try {
    const value = await mcpApi.call(props.callId, current.signal)
    if (!current.signal.aborted) detail.value = value
  } catch {
    if (!current.signal.aborted) failed.value = true
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
watch([visible, () => props.callId], load, { immediate: true })
onBeforeUnmount(() => request?.abort())
</script>

<style scoped>
.diagnosis { display: grid; gap: 18px; min-height: 140px; color: var(--el-text-color-regular); font-size: 14px; line-height: 1.6; }
.line, dd, .hint { display: flex; align-items: center; gap: 8px; }
.line { justify-content: space-between; }
.line strong { color: var(--el-text-color-primary); font-size: 15px; overflow-wrap: anywhere; }
.summary strong { font-size: 17px; }
.meta { color: var(--el-text-color-secondary); font-size: 13px; margin-top: 5px; overflow-wrap: anywhere; }
.hint { align-items: flex-start; font-size: 13px; border-radius: 6px; padding: 10px 12px; background: var(--el-color-warning-light-9); }
.hint .el-icon { margin-top: 3px; color: var(--el-color-warning); }
dl { display: grid; grid-template-columns: 76px 1fr; gap: 10px; }
dt { color: var(--el-text-color-secondary); }
dd { flex-wrap: wrap; margin: 0; min-width: 0; overflow-wrap: anywhere; }
.agent { color: var(--el-text-color-regular); font-size: 13px; }
dt { align-self: center; }
dd .el-button { padding-inline: 0; }
section { border-top: 1px solid var(--el-border-color-lighter); padding-top: 16px; }
ol { list-style: none; margin: 12px 0 0; padding: 0; }
li { display: grid; grid-template-columns: minmax(118px, 1fr) 1fr 72px; align-items: center; gap: 8px; padding: 8px 0; font-size: 13px; }
.track { height: 6px; border-radius: 3px; background: var(--el-fill-color); }
.track i { display: block; height: 100%; border-radius: inherit; background: var(--el-color-primary-light-3); }
.time { font-variant-numeric: tabular-nums; text-align: right; }
.stopped, .retry { color: var(--el-color-danger); }
.stopped .track i { background: var(--el-color-danger); }
@media (max-width: 640px), (max-height: 820px) {
  .diagnosis { gap: 12px; }
  dl { row-gap: 6px; }
  li { padding-block: 5px; }
  section { padding-top: 12px; }
}
</style>
