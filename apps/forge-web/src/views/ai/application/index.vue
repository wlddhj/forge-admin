<template>
  <div class="app-container">
    <section class="application-center" aria-label="应用中心">
      <header>
        <nav aria-label="浏览应用">
          <button v-for="item in sections" :key="item.id" type="button" :aria-pressed="section === item.id"
            @click="section = item.id; category = ''">
            <el-icon><component :is="item.icon" /></el-icon>{{ item.label }}
            <span>{{ item.count }}</span>
          </button>
        </nav>
        <div class="tools">
          <el-input v-model="keyword" :prefix-icon="Search" placeholder="搜索应用名称或用途" clearable
            maxlength="80" aria-label="搜索应用" />
          <AgentCreationEntry v-if="ready" :tenant-enabled="enabled" @success="created" />
          <el-button :icon="Refresh" :loading="loading" :disabled="!!saving" circle
            title="刷新应用" aria-label="刷新应用" @click="reload" />
        </div>
      </header>

      <el-result v-if="ready && !allowed" icon="warning" title="请先切换到具体租户" />
      <el-result v-else-if="failed" icon="warning" title="应用加载失败" sub-title="请检查网络和应用中心权限">
        <template #extra><el-button type="primary" @click="reload">重试</el-button></template>
      </el-result>
      <el-skeleton v-else-if="loading || !ready" :rows="5" animated class="loading" />
      <el-empty v-else-if="!entries.length" description="暂无可用应用，请联系管理员确认菜单与操作权限" />
      <template v-else>
        <div class="filters" role="group" aria-label="应用分类">
          <button type="button" :aria-pressed="!category" @click="category = ''">全部</button>
          <button v-for="item in categories" :key="item.dictValue" type="button"
            :aria-pressed="category === item.dictValue" @click="category = item.dictValue">
            {{ item.dictLabel }}
          </button>
        </div>

        <div v-if="visible.length" class="applications">
          <ApplicationCard v-for="item in visible" :key="item.key" :entry="item"
            :favorite="favorites.includes(item.key)" :busy="saving === item.key"
            @favorite="toggleFavorite(item.key)" @open="open(item.key)" />
        </div>
        <el-empty v-else :description="emptyText">
          <el-button @click="reset">{{ category || keyword ? '清除筛选' : '浏览全部应用' }}</el-button>
        </el-empty>
      </template>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onActivated, onDeactivated, onMounted, onUnmounted, ref, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { useRouter } from 'vue-router'
import { Clock, Grid, Refresh, Search, Star } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { applicationApi, type ApplicationEntry } from '@/api/ai/application'
import { applicationPath } from '@/composables/useApplicationEntry'
import { useDict } from '@/composables/useDict'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { DICT_TYPE } from '@/constants/dict'
import { useUserStore } from '@/stores/user'
import AgentCreationEntry from '../agent/config/components/AgentCreationEntry.vue'
import ApplicationCard from './components/ApplicationCard.vue'

const businessAi = useBusinessAiStore()
defineOptions({ name: 'AiApplication' })

const router = useRouter()
const user = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const { dictData, getDictLabel } = useDict(DICT_TYPE.AI_APPLICATION_CATEGORY)
const ready = ref(false)
const allowed = computed(() => !enabled.value || !!user.tenantId)
const loading = ref(false)
const failed = ref(false)
const saving = ref('')
const keyword = ref('')
const section = ref('all')
const category = ref('')
const entries = ref<ApplicationEntry[]>([])
const favorites = ref<string[]>([])
const recent = ref<string[]>([])
let generation = 0
let active = true

const sections = computed(() => [
  { id: 'all', label: '全部应用', icon: Grid, count: entries.value.length },
  { id: 'favorites', label: '我的常用', icon: Star, count: favorites.value.length },
  { id: 'recent', label: '最近使用', icon: Clock, count: recent.value.length }
])
const categories = computed(() => dictData.value.filter(d => entries.value.some(e => e.category === d.dictValue)))
const visible = computed(() => {
  const byKey = new Map(entries.value.map(entry => [entry.key, entry]))
  const keys = section.value === 'favorites' ? favorites.value : recent.value
  const list = section.value === 'all' ? entries.value : keys.map(key => byKey.get(key)).filter((e): e is ApplicationEntry => !!e)
  const text = keyword.value.trim().toLowerCase()
  return list.filter(e => (!category.value || e.category === category.value)
    && [e.name, e.description, getDictLabel(e.category)].some(value => value?.toLowerCase().includes(text)))
})
const emptyText = computed(() => {
  if (category.value || keyword.value) return '没有符合条件的应用'
  return section.value === 'favorites' ? '点击应用卡片上的星标，添加到我的常用' : '打开过的应用会显示在这里'
})

function reset() {
  if (!category.value && !keyword.value) section.value = 'all'
  keyword.value = category.value = ''
}

// 创建后回到全部应用并重新取权限交集，不能把创建结果直接当成对话授权。
function created() {
  section.value = 'all'
  reset()
  void reload()
}

function clear() {
  generation++
  entries.value = []
  recent.value = []
  favorites.value = []
  loading.value = failed.value = false
  saving.value = ''
}

async function reload() {
  clear()
  if (!ready.value || !allowed.value || !active || !user.userInfo?.userId) return
  const token = generation
  loading.value = true
  try {
    const result = await applicationApi.list()
    if (token !== generation) return
    // 后端校验权限，前端再与已挂载的站内菜单相交，避免缺失模块、通配路由和旧版客户端误跳转。
    const paths = new Set(router.getRoutes().map(r => r.path))
    entries.value = result.entries.filter(e => {
      const path = applicationPath(e.key)
      return path && paths.has(path) && (businessAi.enabled || !e.key.startsWith('business:'))
    })
    const keys = new Set(entries.value.map(e => e.key))
    favorites.value = result.favorites.filter(key => keys.has(key))
    recent.value = result.recent.filter(key => keys.has(key))
    if (!entries.value.some(e => e.category === category.value)) category.value = ''
  } catch {
    if (token === generation) failed.value = true
  } finally {
    if (token === generation) loading.value = false
  }
}

async function toggleFavorite(key: string) {
  if (saving.value) return
  const token = generation
  const favorite = !favorites.value.includes(key)
  saving.value = key
  try {
    await applicationApi.favorite(key, favorite)
    if (token !== generation) return
    favorites.value = favorite ? [...favorites.value, key] : favorites.value.filter(k => k !== key)
  } catch {
    if (token !== generation) return
    ElMessage.warning('收藏未更新，正在重新加载可用应用')
    void reload()
  } finally {
    if (token === generation) saving.value = ''
  }
}

async function open(key: string) {
  const path = applicationPath(key)
  if (!path || !entries.value.some(e => e.key === key)) return
  try {
    // 这里只做导航，目标页复核可用性并确认成功后才登记最近使用。
    await router.push({ path, query: { aiApp: key } })
  } catch {
    if (active) ElMessage.error('无法打开应用，请刷新后重试')
  }
}

// 同步清除旧标签中的业务卡片、收藏和最近使用投影，重开时从目录恢复。
watch(() => businessAi.enabled, () => { void reload() }, { flush: 'sync' })

// 账号或操作租户变化时同步清空页面，晚到的目录及收藏结果均不能写入新身份。
watch([() => user.tenantId, () => user.userInfo?.userId], () => {
  section.value = 'all'
  reset()
  void reload()
}, { flush: 'sync' })

onMounted(async () => {
  await loadIfNeeded()
  ready.value = true
  void reload()
})
onActivated(() => {
  if (active) return
  active = true
  void reload()
})
function leave() {
  active = false
  clear()
}
onDeactivated(leave)
onUnmounted(leave)
</script>

<style scoped lang="scss">
.application-center {
  max-width: 1480px;
  margin: 0 auto;
  padding: 0 10px 20px;
  color: var(--el-text-color-primary);
}
header, .tools, nav, .filters, button { display: flex; align-items: center; }
header { justify-content: space-between; gap: 12px; border-bottom: 1px solid var(--el-border-color); }
.tools { width: min(420px, 47%); gap: 8px; }
.tools :deep(.el-button + .el-button) { margin: 0; }
.tools :deep(.el-input) { min-width: 0; }
.tools :deep(.el-input__wrapper) { border-radius: 6px; }
.loading { margin-top: 32px; }
nav {
  gap: 22px;
  overflow-x: auto;
}
nav button, .filters button {
  border: none;
  color: var(--el-text-color-regular);
  background: none;
  font: inherit;
  font-size: 14px;
  white-space: nowrap;
  cursor: pointer;
  &:hover { color: var(--el-color-primary); }
}
nav button {
  gap: 7px;
  border-bottom: 2px solid transparent;
  padding: 12px 0;
  .el-icon { font-size: 17px; }
  span { font-size: 12px; padding: 1px 6px; border-radius: 6px; background: var(--el-fill-color-dark); }
  &[aria-pressed=true] {
    color: var(--el-color-primary);
    font-weight: 600;
    border-color: currentColor;
    span { background: var(--el-color-primary-light-9); }
  }
}
.filters {
  gap: 6px;
  flex-wrap: wrap;
  margin: 12px 0;
  button {
    padding: 5px 13px;
    border-radius: 6px;
    &[aria-pressed=true] { background: var(--el-color-primary); color: var(--el-color-white); }
  }
}
.applications {
  display: grid;
  gap: 12px;
  grid-template-columns: repeat(auto-fill, minmax(min(270px, 100%), 1fr));
}
@media (max-width: 960px) {
  nav { gap: 14px; }
  nav button { gap: 5px; .el-icon { display: none; } }
}
@media (max-width: 768px) {
  .application-center { padding: 0 2px 14px; }
  header { align-items: stretch; flex-direction: column; gap: 10px; border-bottom: none; }
  nav { gap: 8px; justify-content: space-between; border-bottom: 1px solid var(--el-border-color); }
  nav button { gap: 4px; padding: 8px 0; }
  .tools { width: 100%; }
  .filters { gap: 4px; margin: 10px 0; button { padding: 6px 10px; } }
  .applications { gap: 10px; }
}
</style>
