<template>
  <section class="service-panel">
    <header>
      <el-icon :size="17" aria-hidden="true"><Connection /></el-icon>
      <strong>在线服务</strong>
      <span v-if="directory" class="meta">{{ directory.services.length }} 个</span>
      <div class="actions">
        <el-button :icon="Refresh" text :disabled="busy" @click="refresh">刷新</el-button>
        <el-button :icon="VideoPlay" @click="demo = true">内置演示</el-button>
        <el-button v-if="canRegister" type="primary" :icon="Plus" :disabled="!directory || busy" @click="edit()">
          新增服务
        </el-button>
      </div>
    </header>
    <el-alert v-if="directory && !directory.onlineAllowed" class="notice" type="warning" :closable="false" show-icon
      title="部署环境已禁止 MCP 外部调用，仍可编辑服务、撤销授权和使用内置演示。" />
    <p v-if="!directory" class="meta">{{ loading ? '正在读取服务…' : '服务列表读取失败，请刷新重试。' }}</p>
    <div v-else-if="!directory.services.length" class="empty">
      <el-icon :size="24"><Connection /></el-icon>
      <div>
        <strong>本租户还没有在线登记的服务</strong>
        <p v-if="canRegister">可先用「内置演示」试查模拟数据。接入实际服务时，点击「新增服务」，保存后测试连接并授权工具。</p>
        <p v-else>可使用内置演示试查模拟数据。接入实际服务请联系有登记权限的管理员。</p>
      </div>
    </div>
    <template v-else>
      <article v-for="row in directory.services" :key="row.id">
        <div class="service-row">
          <div class="identity">
            <div class="line">
              <strong>{{ row.name }}</strong>
              <code>{{ row.code }}</code>
              <el-tag size="small" effect="plain" :type="row.grants.length ? 'success' : 'info'">
                {{ !row.checkedAt ? '待测试' : '已授权 ' + row.grants.length + ' / ' + row.tools.length }}
              </el-tag>
              <el-tag v-if="row.publicRead" size="small" effect="plain" type="warning">
                允许配置公开仓库免审批{{ row.authenticatedVerification ? ' · 令牌核验' : ' · 匿名核验' }}
              </el-tag>
            </div>
            <div v-if="row.endpoint || row.callbackId" class="meta line">
              <span v-if="row.endpoint" class="endpoint" :title="row.endpoint">{{ row.endpoint }}</span>
              <span v-if="row.callbackId">回调 #{{ row.callbackId }}</span>
            </div>
          </div>
          <div class="settings meta">
            <span v-if="row.effectiveTimeoutSeconds">整轮超时 {{ row.effectiveTimeoutSeconds }} 秒{{ row.timeoutSeconds == null ? '（默认）' : '' }}</span>
            <span v-if="row.checkedAt">最近发现 {{ formatDateTime(row.checkedAt, true) }}</span>
            <span v-else>测试连接后可查看工具列表</span>
          </div>
          <div class="actions service-actions">
            <el-button v-if="canRegister" type="primary" link :disabled="busy || !directory.onlineAllowed"
              :loading="pending === row.id + '/probe'" @click="invoke(row)">
              测试连接
            </el-button>
            <el-button v-if="row.checkedAt" type="primary" link :disabled="busy" @click="openTools(row)">
              {{ canManage ? '工具授权' : '查看工具' }}
            </el-button>
            <el-button v-if="canDebug && row.tools.some(t => t.form && !t.reason && row.grants.includes(t.name))"
              type="primary" link :disabled="busy || !directory.onlineAllowed" @click="openTrial(row)">
              试查工具
            </el-button>
            <span v-if="canRegister" class="admin-actions">
              <el-button link :disabled="busy" @click="edit(row)">编辑</el-button>
              <el-button type="danger" link :disabled="busy" @click="remove(row)">删除</el-button>
            </span>
          </div>
        </div>
        <div v-if="canReport && reports(row).length" class="queries line">
          <el-button v-for="tool in reports(row)" :key="tool.name" size="small" plain :disabled="busy || !directory.onlineAllowed"
            :loading="pending === row.id + '/' + tool.name" @click="invoke(row, tool)">
            查询{{ tool.title }}
          </el-button>
        </div>
        <el-alert v-if="feedback?.id === row.id && feedback.revision === row.revision" class="notice" show-icon
          :title="feedback.message" :type="feedback.success ? 'info' : 'warning'" @close="feedback = undefined" />
      </article>
    </template>

    <McpServiceDialog v-if="editing" v-model="editing" :row="selected" @success="refresh" />
    <McpToolsDialog v-if="granting && selected" v-model="granting" :row="selected"
      :online="!!directory?.onlineAllowed" @success="refresh" @refresh="refresh" />
    <McpTrialDialog v-if="trial && selected" v-model="trial" :row="selected" @refresh="refresh" />
    <McpDemoDialog v-if="demo" v-model="demo" />
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Connection, Plus, Refresh, VideoPlay } from '@element-plus/icons-vue'
import { mcpApi, type McpDirectory, type McpOutcome, type McpService, type McpTool } from '@/api/ai/mcp'
import { hasPermission } from '@/directives/permission'
import { formatDateTime } from '@/utils/dateFormat'
import McpDemoDialog from './McpDemoDialog.vue'
import McpServiceDialog from './McpServiceDialog.vue'
import McpTrialDialog from './McpTrialDialog.vue'
import McpToolsDialog from './McpToolsDialog.vue'

/** 面板随租户和身份重建。操作完成后通知父页同时刷新回执绑定、服务目录和审计。 */
const props = defineProps<{ directory?: McpDirectory; loading: boolean }>()
const emit = defineEmits<{ refresh: [] }>()
const canRegister = computed(() => hasPermission('ai:mcp:register'))
const canManage = computed(() => hasPermission('ai:mcp:manage'))
const canReport = computed(() => hasPermission('ai:mcp:report'))
const canDebug = computed(() => hasPermission('ai:mcp:debug'))
const trial = ref(false)
const editing = ref(false)
const granting = ref(false)
const demo = ref(false)
const selected = ref<McpService>()
const pending = ref('')
const feedback = ref<McpOutcome & { id: string; revision: number }>()
const busy = computed(() => props.loading || !!pending.value)
const request = new AbortController()

function reports(row: McpService) {
  return row.tools.filter(tool => !tool.reason && row.grants.includes(tool.name)
    && ['order_backlog_summary', 'inventory_alert_summary'].includes(tool.name))
}
function refresh() {
  feedback.value = undefined
  emit('refresh')
}
function edit(row?: McpService) {
  selected.value = row
  editing.value = true
}
function openTrial(row: McpService) {
  selected.value = row
  trial.value = true
}
function openTools(row: McpService) {
  selected.value = row
  granting.value = true
}

/** 探测成功会替换目录并递增版本，汇总只在原版本仍有效时显示。出错也刷新审计。 */
async function invoke(row: McpService, tool?: McpTool) {
  if (busy.value || !props.directory?.onlineAllowed) return
  if (tool ? !canReport.value : !canRegister.value) return
  pending.value = row.id + '/' + (tool?.name || 'probe')
  feedback.value = undefined
  try {
    const result = tool ? await mcpApi.report(row, tool.name, request.signal) : await mcpApi.probe(row, request.signal)
    if (request.signal.aborted) return
    const message = result.success && tool ? tool.title + ' · 仅供参考。' + result.message : result.message
    feedback.value = { ...result, message, id: row.id, revision: row.revision + (!tool && result.success ? 1 : 0) }
  } catch {
    // 请求层展示业务错误，刷新后清理失效版本。
  } finally {
    pending.value = ''
    if (!request.signal.aborted) emit('refresh')
  }
}

async function remove(row: McpService) {
  if (busy.value || !canRegister.value) return
  pending.value = row.id + '/remove'
  try {
    const confirmed = await ElMessageBox.confirm('将删除「' + row.name + '」及凭据，同时撤销工具授权和回执绑定。历史审计保留。',
      '删除 MCP 服务', { type: 'warning', confirmButtonText: '确认删除', cancelButtonText: '取消' })
      .then(() => true, () => false)
    if (!confirmed || request.signal.aborted || !canRegister.value || !props.directory?.services.includes(row)) return
    try {
      await mcpApi.remove(row)
      if (!request.signal.aborted) ElMessage.success('服务已删除')
    } finally {
      if (!request.signal.aborted) refresh()
    }
  } catch {
    // 接口错误由请求层统一提示。
  } finally {
    pending.value = ''
  }
}

onBeforeUnmount(() => request.abort())
</script>

<style scoped>
.service-panel { padding: 12px 18px 0; border: 1px solid var(--el-border-color-light); border-radius: 8px; background: var(--el-bg-color); container-type: inline-size; }
header, .line, .actions, .empty, .admin-actions { display: flex; align-items: center; gap: 6px 10px; flex-wrap: wrap; }
header { padding-bottom: 12px; }
header > .el-icon { color: var(--el-color-primary); }
.actions { margin-left: auto; }
.service-row { display: grid; grid-template-columns: minmax(0, 1.5fr) minmax(210px, 1fr) minmax(334px, 1fr); align-items: center; gap: 8px 18px; }
.settings { display: grid; gap: 4px; font-variant-numeric: tabular-nums; }
.endpoint { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.admin-actions { padding-left: 10px; border-left: 1px solid var(--el-border-color); }
.el-button + .el-button { margin-left: 0; }
.empty { align-items: flex-start; flex-wrap: nowrap; padding: 16px; background: var(--el-fill-color-lighter); border-radius: 6px; }
.empty .el-icon { color: var(--el-color-primary); flex-shrink: 0; }
.empty p, .meta, code { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; margin: 0; }
.empty p, .meta.line { margin-top: 4px; }
.service-panel > .meta, .service-panel > .notice, .empty { margin-bottom: 12px; }
article { border-top: 1px solid var(--el-border-color-lighter); padding: 11px 0; overflow-wrap: anywhere; }
article .notice, .queries { margin-top: 10px; }
@container (max-width: 940px) {
  .service-row { grid-template-columns: minmax(0, 1fr); gap: 4px; }
  .settings { display: flex; gap: 4px 16px; flex-wrap: wrap; }
  .service-actions { margin: 4px 0 0; }
  .service-actions:empty { display: none; }
}
@media (max-width: 640px) {
  .service-panel { padding: 10px 12px 0; }
  .actions { margin-left: 0; gap: 6px; width: 100%; }
  .actions .el-button { padding-inline: 2px; }
  .admin-actions { gap: 5px; padding-left: 7px; }
  header .actions .el-button:not(.is-text) { padding-inline: 9px; }
}
@container (max-width: 315px) {
  .service-actions, .admin-actions { gap: 3px; }
  .service-actions .el-button { font-size: 13px; padding-inline: 1px; }
}
</style>
