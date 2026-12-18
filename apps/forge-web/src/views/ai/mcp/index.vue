<template>
  <div class="app-container mcp">
    <el-result v-if="ready && needsTenant" icon="info" title="请先切换到具体租户" />
    <template v-else-if="ready && active && canRead">
      <section v-loading="loading" class="panel">
        <header>
          <strong>流程回调处理回执</strong>
          <el-tag v-if="profile" size="small" effect="plain" :type="profile.active ? 'success' : 'info'">
            {{ profile.active ? '已启用' : profile.serviceCode ? '接入不可用' : '未启用' }}
          </el-tag>
          <el-button text :icon="Refresh" :disabled="loading || saving" @click="reload">刷新</el-button>
        </header>
        <p v-if="failed" class="warning">加载失败，请刷新后再试。</p>
        <template v-if="profile">
          <p>在流程实例的「排查流程异常」中，展开投递成功的证据，手动查询接收方的处理状态。</p>
          <div v-if="profile.serviceCode" class="line">
            <span>当前登记</span>
            <strong>{{ current ? label(current) : profile.serviceCode }}</strong>
            <el-button v-if="canManage" link type="danger" :disabled="saving" @click="change(null)">停用</el-button>
          </div>
          <el-alert v-if="hint" :title="hint" :closable="false" :type="profile.serviceCode ? 'warning' : 'info'" show-icon />
          <div v-if="canManage && profile.options.length && (!profile.active || profile.options.length > 1)" class="line">
            <el-select v-model="selected" aria-label="回执服务" placeholder="选择已登记的回执服务" filterable
              :disabled="saving" class="service">
              <el-option v-for="item in profile.options" :key="item.code" :value="item.code" :label="label(item)"
                :disabled="!item.credentialReady" />
            </el-select>
            <el-button type="primary" :disabled="!canSave" :loading="saving" @click="change(selected)">
              {{ profile.active ? '更换服务' : '启用服务' }}
            </el-button>
          </div>
          <p class="limits">
            只读 · 每租户每 60 秒最多 {{ profile.perMinute }} 次 · 超时 {{ profile.timeoutSeconds }} 秒 ·
            响应合计不超过 {{ profile.maxBytes / 1024 }} KiB
          </p>
          <p>仅发送已投递报文的 SHA-256 指纹。回执供人工参考，不会自动重发回调或修改流程。</p>
        </template>
      </section>
      <section v-if="profile" class="panel">
        <header><strong>最近调用</strong><span>本租户最近 20 次查询</span></header>
        <ul v-if="profile.calls.length">
          <li v-for="(call, index) in profile.calls" :key="index">
            <time>{{ formatDateTime(call.createTime, true) }}</time>
            <span>{{ call.toolCode }}</span>
            <span>{{ call.serviceCode || '未登记服务' }}</span>
            <DictValue :dict-type="DICT_TYPE.AI_MCP_RESULT" :value="call.resultCode" />
            <span class="duration">{{ call.elapsedMs == null ? '—' : call.elapsedMs + ' ms' }}</span>
          </li>
        </ul>
        <el-empty v-else description="暂无回执查询记录" :image-size="64" />
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { mcpApi, type McpOption, type McpProfile } from '@/api/ai/mcp'
import DictValue from '@/components/DictValue.vue'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { formatDateTime } from '@/utils/dateFormat'

defineOptions({ name: 'AiMcp' })

const user = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const active = ref(true)
const ready = ref(false)
const loading = ref(false)
const saving = ref(false)
const failed = ref(false)
const profile = ref<McpProfile>()
const selected = ref('')
let currentRequest: AbortController | undefined

const needsTenant = computed(() => enabled.value && !user.tenantId)
const canRead = computed(() => !!user.userInfo?.userId && hasPermission('ai:mcp:query'))
const canManage = computed(() => hasPermission('ai:mcp:manage'))
const current = computed(() => profile.value?.options.find(item => item.code === profile.value?.serviceCode))
const choice = computed(() => profile.value?.options.find(item => item.code === selected.value))
const canSave = computed(() => canManage.value && profile.value?.agentAllowed && choice.value?.credentialReady
  && (!profile.value.active || selected.value !== profile.value.serviceCode) && !saving.value)
const hint = computed(() => {
  const value = profile.value
  if (!value) return ''
  if (!value.enabled) return '部署环境尚未开启 MCP，请联系运维人员登记本租户的回执服务并开启接入。'
  if (!value.options.length) return '本租户暂无有效的服务登记，请联系运维人员核对租户、回调编号和 HTTPS 地址。'
  if (!value.agentAllowed) return '请在智能体管理中检查「流程异常排查」是否启用，并核对租户工具授权中的「外部处理回执」。'
  if (value.options.every(item => !item.credentialReady) || current.value?.credentialReady === false) {
    return '回执服务凭据尚未就绪，请联系运维人员配置本租户的独立令牌。'
  }
  if (value.serviceCode && !value.active) return '原登记已变更或失效，请核对服务和回调编号后重新启用。'
  return ''
})

function label(item: McpOption) {
  return item.name + ' · 回调 #' + item.callbackId + (item.credentialReady ? '' : ' · 缺少凭据')
}

/** 切换租户、身份或权限时同步清空登记和审计，迟到的列表与确认框均不得覆盖新租户。 */
function clear() {
  currentRequest?.abort()
  profile.value = undefined
  selected.value = ''
  loading.value = saving.value = failed.value = false
}

async function reload() {
  clear()
  if (!ready.value || !active.value || needsTenant.value || !canRead.value) return
  const request = new AbortController()
  currentRequest = request
  loading.value = true
  try {
    const result = await mcpApi.setting(request.signal)
    if (request.signal.aborted) return
    profile.value = result
    selected.value = current.value?.code || ''
  } catch {
    if (!request.signal.aborted) failed.value = true
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

/** 明确确认指纹发送范围。即使服务下线或工具授权被收回也保留停用操作。 */
async function change(code: string | null) {
  const before = profile.value
  if (!before || !canManage.value || saving.value || (code && !canSave.value)) return
  const action = code ? '启用' : '停用'
  const message = code && choice.value
    ? '允许本租户有权限的管理员手动向「' + label(choice.value) + '」发送成功投递报文的 SHA-256 指纹，查询接收方回执。'
    : '停止本租户的外部回执查询。内置诊断仍可使用，历史调用审计保留。'
  saving.value = true
  try {
    const confirmed = await ElMessageBox.confirm(message, action + '回执服务', {
      confirmButtonText: '确认' + action, cancelButtonText: '取消', type: 'warning'
    }).then(() => true, () => false)
    if (!confirmed || before !== profile.value || !canManage.value) return
    try {
      await mcpApi.change(code, before.revision)
      if (before === profile.value) ElMessage.success('回执服务已' + action)
    } finally {
      // 版本冲突或网络中断时也重新读取服务端状态。
      if (before === profile.value) await reload()
    }
  } catch {
    // 请求层已展示服务端拒绝原因。
  } finally {
    if (before === profile.value) saving.value = false
  }
}

watch([() => user.tenantId, () => user.userInfo?.userId, needsTenant, canRead, canManage], reload, { flush: 'sync' })
onMounted(async () => {
  await loadIfNeeded()
  ready.value = true
  void reload()
})
onActivated(() => {
  if (!active.value) {
    active.value = true
    void reload()
  }
})
function leave() {
  active.value = false
  clear()
}
onDeactivated(leave)
onBeforeUnmount(leave)
</script>

<style scoped>
.mcp { display: flex; flex-direction: column; gap: 14px; overflow: auto; font-size: 14px; color: var(--el-text-color-primary); }
.panel { padding: 16px 18px; border: 1px solid var(--el-border-color-light); border-radius: 8px; background: var(--el-bg-color); }
header, .line { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
header .el-button { margin-left: auto; }
header > span:not(.el-tag), p, time, .duration { color: var(--el-text-color-secondary); font-size: 13px; }
p { line-height: 1.6; margin: 8px 0 0; }
.line, .el-alert { margin-top: 12px; }
.service { width: min(360px, 100%); }
.limits { margin-top: 14px; color: var(--el-text-color-regular); }
.warning { color: var(--el-color-danger); }
ul { list-style: none; margin: 14px 0 0; padding: 0; }
li { display: grid; grid-template-columns: 150px 1.5fr 1fr 140px 76px; align-items: center; gap: 10px; padding: 10px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.duration { text-align: right; font-variant-numeric: tabular-nums; }
@media (max-width: 1050px) {
  li { display: flex; flex-wrap: wrap; }
  time { width: 100%; }
  .duration { margin-left: auto; }
}
</style>
