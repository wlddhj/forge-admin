<template>
  <div class="app-container assistant">
    <el-result v-if="ready && needsTenant" icon="info" title="请先切换到具体租户" />
    <template v-else-if="ready && active && access">
      <section v-loading="loading" class="panel settings">
        <div class="line">
          <strong>默认对话目标</strong>
          <el-select v-if="profile" v-model="target" class="target" aria-label="默认对话目标" filterable clearable
            :placeholder="profile.unavailable ? '请重新选择目标' : '沿用系统默认'" :disabled="saving || !canChat"
            @clear="target = ''">
            <el-option v-for="item in profile.targets" :key="item.key" :label="label(item)" :value="item.key" />
          </el-select>
          <el-button v-if="changed" :disabled="saving" type="primary" @click="saveTarget">
            {{ target ? '保存默认' : '恢复系统默认' }}
          </el-button>
          <el-button v-else type="primary" :disabled="!canStart" :icon="ChatDotRound" @click="start()">开始对话</el-button>
          <div class="tools">
            <el-button text :icon="Refresh" :disabled="saving" @click="reload">刷新</el-button>
            <el-button text :disabled="saving || !profile" @click="reset">重置设置</el-button>
          </div>
        </div>
        <p v-if="failed.profile" class="warning">个人设置加载失败，请刷新后重试。</p>
        <p v-else-if="profile?.unavailable" class="warning">原目标已停用或无权访问，请重新选择或恢复系统默认。</p>
        <p v-else-if="profile && (!canChat || !profile.targets.length)">暂无可用的对话目标，请检查对话权限和配置。</p>
        <p v-else>仅对本人在当前租户的新对话生效。定时任务和 BOT 不使用个人设置。</p>
      </section>
      <div class="columns">
        <div class="stack">
          <section v-if="canApps" class="panel">
            <header>
              <h3><el-icon><Star /></el-icon>常用应用</h3>
              <el-button type="primary" link @click="router.push('/ai/application')">应用中心</el-button>
            </header>
            <p v-if="failed.apps" class="warning">常用应用加载失败，请刷新。</p>
            <div v-else-if="apps.length" class="tiles">
              <button v-for="item in apps" :key="item.key" type="button" class="tile" :title="item.name" @click="openApp(item.key)">
                <span>{{ item.name }}</span>
                <small><DictValue :dict-type="DICT_TYPE.AI_APPLICATION_CATEGORY" :value="item.category" />
                  {{ item.favorite ? '已收藏' : '最近使用' }}</small>
              </button>
            </div>
            <p v-else-if="!loading">在应用中心收藏或打开应用后，即可在这里快速访问。</p>
          </section>
          <template v-if="canTasks">
            <AssistantTasks :key="'pending' + scope" class="panel" title="我的待办" view="PENDING"
              :refresh="tasks" @change="tasks++" />
            <AssistantTasks :key="'mine' + scope" class="panel" title="最近任务" view="MINE"
              :refresh="tasks" @change="tasks++" />
          </template>
        </div>
        <div class="stack">
          <section v-if="canMemory" class="panel">
            <header>
              <h3><el-icon><Collection /></el-icon>个人偏好</h3>
              <el-button type="primary" link :disabled="saving" @click="memoryOpen = true">管理记忆</el-button>
            </header>
            <div v-if="profile?.memory" class="recall">
              <strong>长期记忆召回</strong>
              <el-switch aria-label="长期记忆召回" :model-value="profile.memory.enabled" :disabled="saving"
                @change="toggle" />
            </div>
            <p>{{ profile?.memory?.enabled ? '匹配的个人偏好和租户事实会发送给对话模型。' : '关闭召回会保留已保存的记忆。' }}</p>
            <p v-if="failed.memory" class="warning">个人偏好加载失败，请刷新。</p>
            <article v-for="entry in preferences" :key="entry.id">
              <small>{{ entry.expired ? '已过期' : entry.keyword ? '包含「' + entry.keyword + '」' : '所有问题' }}</small>
              <div>{{ entry.content }}</div>
            </article>
            <p v-if="!loading && !failed.memory && !preferences.length">还没有偏好，可在管理记忆中添加。</p>
          </section>
          <section v-if="canMethods" class="panel">
            <header>
              <h3><el-icon><Notebook /></el-icon>个人方法</h3>
              <el-button type="primary" link @click="methodsOpen = true">管理方法</el-button>
            </header>
            <p>按需选择一个方法。发送前可以移除，下一轮不会自动沿用。</p>
            <p v-if="failed.methods" class="warning">个人方法加载失败，请刷新。</p>
            <article v-for="row in methods" :key="row.id">
              <div class="line">
<strong>{{ row.title }}</strong>
                <el-button class="pick" link type="primary" :disabled="!canStart" @click="start(row)">仅本轮使用</el-button>
              </div>
              <p>{{ row.description }}</p>
            </article>
            <p v-if="!loading && !failed.methods && !methods.length">从 Agent 或团队的成功回答下提炼经验，即可保存个人方法。</p>
          </section>
        </div>
      </div>
      <MemoryDrawer v-if="memoryOpen && canMemory" v-model="memoryOpen" @update:model-value="closed" />
      <PersonalMethodDrawer v-if="methodsOpen && canMethods" v-model="methodsOpen" pick-only :busy="!canStart"
        @pick="start" @update:model-value="closed" />
    </template>
    <el-result v-else-if="ready && !access" icon="info" title="无权访问个人助手" />
  </div>
</template>

<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ChatDotRound, Collection, Notebook, Refresh, Star } from '@element-plus/icons-vue'
import { assistantApi, type AssistantProfile, type AssistantTarget } from '@/api/ai/assistant'
import { applicationApi, type ApplicationEntry } from '@/api/ai/application'
import { memoryApi, type MemoryEntry } from '@/api/ai/memory'
import { methodApi, type PersonalMethod } from '@/api/ai/experiencePlus'
import { applicationPath } from '@/composables/useApplicationEntry'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { hasPermission, hasAllPermissions } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { DICT_TYPE } from '@/constants/dict'
import DictValue from '@/components/DictValue.vue'
import MemoryDrawer from '../chat/components/MemoryDrawer.vue'
import PersonalMethodDrawer from '../chat/components/PersonalMethodDrawer.vue'
import AssistantTasks from './components/AssistantTasks.vue'
import { prepareStart } from './start'

const businessAi = useBusinessAiStore()
defineOptions({ name: 'AiAssistant' })
const user = useUserStore()
const router = useRouter()
const { enabled, loadIfNeeded } = useTenantConfig()
const ready = ref(false)
const active = ref(true)
const needsTenant = computed(() => enabled.value && !user.tenantId)
const access = computed(() => !!user.userInfo?.userId && hasPermission('ai:assistant:query'))
const canChat = computed(() => hasAllPermissions(['ai:chat:list', 'ai:chat:query', 'ai:chat:create']))
const canApps = computed(() => hasPermission('ai:application:query'))
const canTasks = computed(() => hasPermission('ai:task-center:query'))
const canMethods = computed(() => hasAllPermissions(['ai:experience:submit', 'ai:agent:query']))
const canMemory = computed(() => hasPermission('ai:memory:use'))
const owner = computed(() => [user.tenantId, user.userInfo?.userId].join('/'))
const scope = computed(() => [owner.value, user.userInfo?.permissions?.join(',')].join('/'))
const profile = ref<AssistantProfile>()
const apps = ref<(ApplicationEntry & { favorite: boolean })[]>([])
const methods = ref<PersonalMethod[]>([])
const preferences = ref<MemoryEntry[]>([])
const target = ref('')
const failed = ref<Record<string, boolean>>({})
const tasks = ref(0)
const memoryOpen = ref(false)
const methodsOpen = ref(false)
const loading = ref(false)
const saving = ref(false)
const changed = computed(() => profile.value && (profile.value.unavailable || target.value !== (profile.value.targetKey || '')))
const canStart = computed(() => canChat.value && !!profile.value?.targets.length && !changed.value && !saving.value
  && !loading.value && router.getRoutes().some(r => r.path === '/ai/chat'))
let version = 0
let confirming = false

function label(item: AssistantTarget) {
  const type = item.key.startsWith('model:') ? '模型' : item.key.startsWith('team:') ? '团队' : 'Agent'
  return type + ' · ' + item.name
}

function openApp(key: string) {
  const path = applicationPath(key)
  if (path && canApps.value && apps.value.some(app => app.key === key)) void router.push({ path, query: { aiApp: key } })
}

// 方法只在用户点击后才传给对话页，跳转本身没有模型调用。
function start(row?: PersonalMethod) {
  if (!canStart.value || !profile.value || (row && !canMethods.value)) return
  const choice = row ? { methodId: row.id, methodEpoch: profile.value.methodEpoch } : undefined
  void router.push(prepareStart(owner.value, choice))
}

function clear() {
  version++
  if (confirming) ElMessageBox.close()
  confirming = false
  profile.value = undefined
  target.value = ''
  preferences.value = []
  methods.value = []
  apps.value = []
  failed.value = {}
  saving.value = loading.value = memoryOpen.value = methodsOpen.value = false
}

// 仅刷新应用区，不重置用户正在编辑的个人设置或偏好。
let appVersion = 0
async function loadApps(token: number) {
  const request = ++appVersion
  apps.value = []
  failed.value.apps = false
  try {
    const data = await applicationApi.list()
    if (token !== version || request !== appVersion) return
    const routes = new Set(router.getRoutes().map(r => r.path))
    const byKey = new Map(data.entries.map(e => [e.key, e]))
    for (const key of new Set([...data.favorites, ...data.recent])) {
      if (!businessAi.enabled && key.startsWith('business:')) continue
      const entry = byKey.get(key)
      if (entry && routes.has(applicationPath(key) || '')) {
        apps.value.push({ ...entry, favorite: data.favorites.includes(key) })
      }
      if (apps.value.length >= 6) break
    }
  } catch {
    if (token === version && request === appVersion) failed.value.apps = true
  }
}

watch(() => businessAi.enabled, () => {
  if (ready.value && active.value && !needsTenant.value && access.value && canApps.value) void loadApps(version)
}, { flush: 'sync' })

// 每个来源独立鉴权和处理失败。未返回的旧账号数据不能覆盖当前账号。
async function reload() {
  clear()
  if (!ready.value || !active.value || needsTenant.value || !access.value) return
  tasks.value++
  const token = version
  loading.value = true
  async function read<T>(key: string, request: Promise<T>, apply: (data: T) => void) {
    try {
      const data = await request
      if (version === token) apply(data)
    } catch {
      if (version === token) failed.value[key] = true
    }
  }
  await Promise.all([
    read('profile', assistantApi.setting(), data => {
      profile.value = data
      target.value = data.targetKey || ''
    }),
    canMemory.value && read('memory', memoryApi.list('PERSONAL', 1, 3), data => { preferences.value = data.list }),
    canMethods.value && read('methods', methodApi.page(1, 3), data => { methods.value = data.list }),
    canApps.value && loadApps(token)
  ])
  if (token === version) loading.value = false
}

function closed(show: boolean) {
  if (!show) void reload()
}

// 版本冲突或权限变化后读取最新数据，禁止自动重放写操作。
async function update(action: () => Promise<unknown>, message: string) {
  if (!profile.value || saving.value) return
  const token = version
  saving.value = true
  try {
    await action()
    if (token === version) ElMessage.success(message)
  } catch {
    // 写入失败由请求拦截器提示。
  } finally {
    if (token === version) void reload()
  }
}

function saveTarget() {
  const current = profile.value
  if (current && changed.value) void update(() => assistantApi.change(target.value || null, current.revision), '已更新默认对话目标')
}

// 同意只在本账号、本租户和当前版本有效。切换身份或离开页面会关闭确认框。
async function confirmChange(title: string, message: string, action: string) {
  if (saving.value || confirming) return false
  const token = version
  confirming = true
  try {
    await ElMessageBox.confirm(message, title, { confirmButtonText: action, cancelButtonText: '取消', type: 'warning' })
    return token === version
  } catch {
    return false
  } finally {
    if (token === version) confirming = false
  }
}

async function toggle(value: boolean | string | number) {
  const setting = profile.value?.memory
  if (!setting || !canMemory.value) return
  if (value === true && !await confirmChange('开启记忆召回',
    '同意将匹配的个人偏好和租户事实发送给对话模型？此选择适用于当前租户下的后续对话，可随时关闭。', '同意开启')) return
  if (profile.value?.memory !== setting) return
  void update(() => memoryApi.toggle({ enabled: value === true, revision: setting.revision }), value ? '已开启记忆召回' : '已关闭记忆召回')
}

async function reset() {
  const current = profile.value
  if (!current || saving.value) return
  const effects = current.memory ? '清除默认目标，关闭记忆召回，并' : '清除默认目标，并'
  const confirmed = await confirmChange('重置个人设置', effects + '使已选的本轮方法失效。保留偏好、方法、收藏、历史任务和业务权限。', '确认重置')
  if (confirmed && profile.value === current) {
    void update(() => assistantApi.reset(current.revision, current.memory?.revision), '已重置个人设置')
  }
}

watch([scope, needsTenant], reload, { flush: 'sync' })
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
.assistant { display: flex; flex-direction: column; gap: 14px; font-size: 14px; color: var(--el-text-color-primary); overflow: auto; }
.panel { min-width: 0; padding: 16px 18px; border: 1px solid var(--el-border-color-light); border-radius: 8px; background: var(--el-bg-color); }
.line, .tools, .assistant :deep(.panel > header), .assistant :deep(.panel > header h3), .recall { display: flex; align-items: center; gap: 10px; }
.line { flex-wrap: wrap; }
.tools, .pick { margin-left: auto; }
.line .el-button + .el-button { margin-left: 0; }
.target { width: min(320px, 100%); }
.columns { display: grid; grid-template-columns: minmax(0, 3fr) minmax(300px, 2fr); gap: 14px; }
.stack { display: grid; gap: 14px; align-content: start; min-width: 0; }
.stack:empty { display: none; }
.stack:first-child:has(+ .stack:empty), .stack:empty + .stack { grid-column: 1 / -1; }
.assistant :deep(.panel > header), .recall { justify-content: space-between; margin-bottom: 10px; }
.assistant :deep(.panel > header h3) { font-size: 15px; margin: 0; gap: 6px; }
h3 .el-icon { color: var(--el-color-primary); }
.assistant :deep(.panel > p), small { color: var(--el-text-color-secondary); font-size: 13px; margin: 7px 0 0; line-height: 1.65; }
.tiles { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(155px, 100%), 1fr)); gap: 10px; }
.tile, .recall { padding: 10px 12px; background: var(--el-fill-color-light); border: 1px solid transparent; border-radius: 6px; }
.tile { min-width: 0; font: inherit; text-align: left; color: inherit; cursor: pointer; }
.tile:hover { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.tile span, small { display: block; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.tile small { display: flex; align-items: center; gap: 6px; }
article { border-top: 1px solid var(--el-border-color-lighter); padding-top: 9px; margin-top: 10px; overflow-wrap: anywhere; line-height: 1.65; }
article small, article p { margin: 0; }
.assistant p.warning { color: var(--el-color-warning); }
@media (max-width: 860px) {
  .columns { grid-template-columns: minmax(0, 1fr); }
  .target { width: 100%; }
  .tools { gap: 0; }
  .panel { padding: 14px; }
}
</style>
