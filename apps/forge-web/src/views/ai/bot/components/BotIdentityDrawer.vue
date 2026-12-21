<template>
  <el-drawer v-model="visible" title="BOT 服务身份" size="min(680px, 100%)" append-to-body destroy-on-close>
    <div class="bar">
      <span>本租户共享，不继承个人权限。启用后可绑定到 GitHub 巡检岗位。</span>
      <div class="actions">
        <el-button :loading="loading" @click="load()">刷新</el-button>
        <el-button type="primary" :disabled="!directory || loading || !!trying" @click="edit()">新建身份</el-button>
      </div>
    </div>
    <section v-loading="loading" class="records">
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <template v-if="directory">
        <el-alert v-if="!directory.online || !directory.options.length" :closable="false" type="info"
          :title="!directory.online ? '当前环境未开启 MCP，仍可停用身份或新建草稿。'
            : '暂无可用工具。请在「MCP 工具」授权 GitHub 的 Issue、PR 或提交列表，并开启公开仓库免审批。'" />
        <el-empty v-if="!directory.list.length" description="暂无服务身份" :image-size="84" />
        <template v-else>
          <p class="note">今日用量按上海时间 0 点重置。失败、超时和进行中的调用均计次，同时受租户 MCP 限流约束。</p>
          <article v-for="{ row, tools } in cards" :key="row.id">
            <div class="bar">
              <div class="name">
                <strong>{{ row.name }}</strong>
                <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="row.enabled ? 1 : 0" />
              </div>
              <div class="actions">
                <el-button link type="primary" :disabled="!!trying" @click="edit(row)">编辑</el-button>
                <el-button v-if="row.enabled" link type="danger" :loading="stopping === row.id" :disabled="!!stopping" @click="disable(row)">停用</el-button>
              </div>
            </div>
            <div class="bar meta">
              <span>身份 #{{ row.id }} · 版本 {{ row.revision }}</span>
              <span :class="{ warning: row.used >= row.dailyLimit }">
                今日 {{ row.used }} / {{ row.dailyLimit }} 次{{ row.used >= row.dailyLimit ? ' · 已达上限' : '' }}
              </span>
            </div>
            <p v-if="row.invalidCount" class="warning">{{ row.invalidCount }} 项授权不可用，已阻止调用。请编辑并重新核对工具。</p>
            <p v-if="tools.length" class="repo">{{ tools[0].repository }}</p>
            <p v-else-if="!row.invalidCount" class="note">暂未授权工具</p>
            <div v-for="tool in tools" :key="tool.binding.code" class="bar tool">
              <div>
                <span>{{ tool.title }}</span>
                <span class="source">{{ tool.serviceCode }} · {{ tool.authenticatedVerification ? '令牌核验' : '匿名核验' }}</span>
              </div>
              <el-button v-if="canTrial" link type="primary" :disabled="!available(row) || !!trying"
                :loading="trying === row.id + tool.binding.code" @click="trial(row, tool)">
                验证调用
              </el-button>
            </div>
          </article>
        </template>
      </template>
    </section>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load()" />
    </template>
    <BotIdentityDialog v-if="editing && directory" v-model="editing" :row="selected"
      :options="directory.options" :online="directory.online" @success="saved" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { botIdentityApi, type BotIdentity, type BotIdentityDirectory, type BotToolOption } from '@/api/ai/botIdentity'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { DICT_TYPE } from '@/constants/dict'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import BotIdentityDialog from './BotIdentityDialog.vue'

/** 父页按租户和用户重建抽屉。迟到的确认框不能给新租户发送验证或停用请求。 */
const visible = defineModel<boolean>({ required: true })
const store = useUserStore()
const tenant = store.tenantId
const user = store.userInfo?.userId
const canTrial = computed(() => hasPermission('ai:bot:run') && hasPermission('ai:mcp:debug'))
const directory = ref<BotIdentityDirectory>()
const total = computed(() => Number(directory.value?.total ?? 0))
const page = ref(1)
const size = ref(20)
const loading = ref(false)
const error = ref('')
const stopping = ref('')
const trying = ref('')
const editing = ref(false)
const selected = ref<BotIdentity>()
let active = true
let sequence = 0
const current = () => active && visible.value && tenant === store.tenantId && user === store.userInfo?.userId
const available = (row: BotIdentity) => directory.value?.online && row.enabled && !row.invalidCount && row.used < row.dailyLimit
const cards = computed(() => {
  const options = directory.value?.options ?? []
  return directory.value?.list.map(row => ({
    row, tools: options.filter(o => row.bindings.some(b => b.code === o.binding.code && b.serviceRevision === o.binding.serviceRevision))
  })) ?? []
})
onBeforeUnmount(() => { active = false })
onMounted(load)

async function load() {
  const token = ++sequence
  loading.value = true
  error.value = ''
  try {
    const data = await botIdentityApi.list(page.value, size.value)
    if (current() && token === sequence) directory.value = data
  } catch {
    if (current() && token === sequence) {
      directory.value = undefined
      error.value = '服务身份加载失败，请检查权限后刷新。'
    }
  } finally {
    if (token === sequence) loading.value = false
  }
}

function edit(row?: BotIdentity) {
  selected.value = row
  editing.value = true
}

function saved() {
  if (!selected.value) page.value = 1
  void load()
}

async function disable(row: BotIdentity) {
  if (stopping.value) return
  const confirmed = await ElMessageBox.confirm('停用「' + row.name + '」将阻止后续调用，进行中的查询结果也会被拦截。', '停用服务身份',
    { type: 'warning', confirmButtonText: '停用' }).catch(() => false)
  if (!confirmed || !current() || stopping.value) return
  stopping.value = row.id
  try {
    await botIdentityApi.disable(row)
    if (current()) ElMessage.success('已停用服务身份')
  } catch {
    // 请求层提示版本冲突等错误，重新读取有效状态。
  } finally {
    stopping.value = ''
    if (current()) void load()
  }
}

/** 手动验证需要单独确认外发范围。即使网络超时也不自动重发，按最新账本显示额度。 */
async function trial(row: BotIdentity, tool: BotToolOption) {
  if (trying.value || !canTrial.value || !available(row)) return
  const snapshot = sequence
  const method = tool.authenticatedVerification ? '使用服务令牌' : '匿名'
  const confirmed = await ElMessageBox.confirm(
    '「' + row.name + '」将通过 ' + tool.serviceCode + ' 查询 ' + tool.repository + ' 的「' + tool.title
    + '」，最多 1 条。调用前后将' + method + '核验公开状态。今日剩余 ' + (row.dailyLimit - row.used)
    + ' 次，准入后消耗 1 次，失败也计次。不会调用模型。',
    '验证只读调用', { type: 'warning', confirmButtonText: '确认调用', cancelButtonText: '取消' }).catch(() => false)
  if (!confirmed || !current() || sequence !== snapshot || trying.value || !canTrial.value) return
  trying.value = row.id + tool.binding.code
  try {
    const result = await botIdentityApi.trial(row, tool.binding)
    if (current()) ElMessage({ type: result.success ? 'success' : 'warning', message: result.message })
  } catch {
    if (current()) ElMessage.warning('请先核对「MCP 工具」调用记录，避免重复扣减额度。')
  } finally {
    trying.value = ''
    if (current()) void load()
  }
}
</script>

<style scoped>
.bar, .name, .actions { display: flex; align-items: center; gap: 8px; }
.bar { justify-content: space-between; flex-wrap: wrap; }
.bar > span, .tool > div, .name { flex: 1; min-width: 0; }
.bar, .note, .source { font-size: 13px; line-height: 1.6; overflow-wrap: anywhere; }
.actions, .name :deep(.el-tag) { flex: none; }
.actions .el-button + .el-button { margin-left: 4px; }
.records { margin-top: 16px; min-height: 150px; }
.note, .source, .meta { color: var(--el-text-color-secondary); }
article { margin-top: 12px; border: 1px solid var(--el-border-color-light); border-radius: 8px; padding: 12px 16px 6px; }
strong { font-size: 15px; color: var(--el-text-color-primary); }
.meta { font-size: 12px; margin-top: 4px; font-variant-numeric: tabular-nums; }
.meta span:last-child { text-align: right; }
.repo { font-size: 13px; margin: 10px 0; overflow-wrap: anywhere; font-family: var(--el-font-family-monospace, monospace); }
.tool { border-top: 1px solid var(--el-border-color-lighter); padding: 8px 0; }
.source { margin-left: 10px; font-size: 12px; }
.warning { color: var(--el-color-warning); font-size: 13px; }
@media (max-width: 520px) {
  .bar:first-child > span { flex-basis: 100%; }
  .meta span:last-child { flex: none; }
  .source { display: block; margin-left: 0; }
  article { padding: 10px 12px 4px; }
}
</style>
