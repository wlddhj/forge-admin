<template>
  <section class="library">
    <header>
      <nav aria-label="模板来源">
        <button type="button" :aria-pressed="!custom" @click="custom = false">
          系统内置 <span>{{ templates.length }}</span>
        </button>
        <button type="button" :aria-pressed="custom" @click="showDrafts">
          租户草稿 <span v-if="total != null && !applied">{{ total }}</span>
        </button>
      </nav>
      <el-button v-if="editable" type="primary" :icon="Plus" :disabled="!sources.length || busy"
        @click="open('new')">
        新建模板
      </el-button>
    </header>
    <p v-if="failure" role="alert">
      草稿加载失败，请核对权限或数据库升级状态。<el-button type="primary" link @click="load">重新加载</el-button>
    </p>
    <p v-else-if="!busy && !sources.length" class="note">暂无可配置的来源，请检查 Agent 启用状态、流程查询权限或 MCP 管理权限。</p>
    <template v-if="!custom">
      <p class="note">系统模板由业务模块提供。<template v-if="editable">复制为草稿后可自定义规则，原模板保持不变。</template></p>
      <p v-if="loading" role="status">正在读取系统模板…</p>
      <p v-else-if="failed" role="alert">系统模板读取失败 <el-button link type="primary" @click="emit('reload')">重试</el-button></p>
      <el-empty v-else-if="!templates.length" description="没有可用的内置模板" :image-size="72" />
      <div v-else class="entries">
        <article v-for="item in templates" :key="item.code">
          <div class="copy">
            <strong>{{ item.name }}</strong>
            <small>{{ item.description }}</small>
            <div class="meta">
              <span>{{ item.toolName }}</span><span>{{ item.capabilities.serviceIdentity ? '服务身份' : '本人权限' }}</span>
              <span>{{ item.capabilities.reportable ? '可审批汇报' : '仅本人查看' }}</span>
            </div>
          </div>
          <div class="actions">
            <el-button v-if="editable && source(item.code)" link type="primary" @click="open('base', undefined, item)">复制为草稿</el-button>
            <el-button v-if="hasPermission('ai:bot:edit')" link type="primary" @click="emit('choose', item)">新建岗位</el-button>
          </div>
        </article>
      </div>
    </template>
    <template v-else>
      <div class="filters">
        <span class="note">租户内授权成员共享。草稿暂不能试跑、发布或调度。</span>
        <form @submit.prevent="search">
          <el-input v-model="keyword" maxlength="80" placeholder="搜索草稿名称" clearable aria-label="草稿名称" @clear="search" />
          <el-button native-type="submit">搜索</el-button>
        </form>
      </div>
      <p v-if="busy" role="status">正在读取租户草稿…</p>
      <el-empty v-else-if="!failure && !rows.length" :image-size="72"
        :description="applied ? '没有匹配的草稿' : '暂无可见的模板草稿'" />
      <div v-else class="entries">
        <article v-for="row in rows" :key="row.id">
          <div class="copy">
            <strong>{{ row.name }}</strong>
            <small v-if="row.description">{{ row.description }}</small>
            <div class="meta">
              <span>{{ source(row.sourceCode)?.name }}</span><span>更新于 {{ formatDateTime(row.updateTime) }}</span>
            </div>
          </div>
          <div class="actions">
            <el-button link type="primary" @click="open('view', row)">查看</el-button>
            <el-button v-if="editable" link type="primary" @click="open('edit', row)">编辑</el-button>
            <el-button v-if="editable" link type="primary" @click="open('copy', row)">复制</el-button>
            <el-button v-if="hasPermission('ai:bot-template:delete')" link type="danger" :disabled="removing"
              @click="remove(row)">
              删除
            </el-button>
          </div>
        </article>
      </div>
      <div v-if="total && (total > 20 || pageSize !== 20)" class="pages">
        <TablePagination v-model:page-num="page" v-model:page-size="pageSize" :total="total" @change="load" />
      </div>
    </template>
    <BotDraftDialog v-if="editing" v-model="editing" :mode="mode" :sources="sources" :row="selected" :base="base"
      @success="saved" />
  </section>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { BotTemplate } from '@/api/ai/bot'
import { draftApi, type DraftSource, type DraftSummary } from '@/api/ai/botTemplateDraft'
import { hasPermission } from '@/directives/permission'
import { formatDateTime } from '@/utils/dateFormat'
import BotDraftDialog, { type DraftMode } from './BotDraftDialog.vue'

/** 仅挂载于自动化中心的岗位模板入口。选择内置模板仍交给原岗位表单，草稿没有 choose 事件。 */
defineProps<{ templates: BotTemplate[]; loading: boolean; failed: boolean }>()
const emit = defineEmits<{ choose: [item: BotTemplate]; reload: [] }>()
const editable = computed(() => hasPermission('ai:bot-template:edit'))
const custom = ref(false)
const sources = ref<DraftSource[]>([])
const source = (code: string) => sources.value.find(s => s.code === code)
const rows = ref<DraftSummary[]>([])
const keyword = ref('')
const applied = ref('')
const page = ref(1)
const pageSize = ref(20)
const total = ref<number>()
const busy = ref(false)
const failure = ref(false)
const removing = ref(false)
const editing = ref(false)
const selected = ref<DraftSummary>()
const base = ref<BotTemplate>()
const mode = ref<DraftMode>('new')
const lifetime = new AbortController()
let pending: AbortController | undefined

// 列表、来源和总数始终来自同一响应。切换账号或租户后，旧表单及确认框不能重放请求。
async function load(): Promise<void> {
  if (lifetime.signal.aborted) return
  pending?.abort()
  const request = new AbortController()
  pending = request
  busy.value = true
  failure.value = false
  try {
    const data = await draftApi.list(applied.value, page.value, pageSize.value, request.signal)
    if (request.signal.aborted) return
    const last = Math.max(1, Math.ceil(data.total / pageSize.value))
    if (page.value > last) {
      page.value = last
      return load()
    }
    sources.value = data.sources
    rows.value = data.list
    total.value = data.total
  } catch {
    if (request.signal.aborted) return
    failure.value = true
    sources.value = []
    rows.value = []
    total.value = undefined
  } finally {
    if (!request.signal.aborted) busy.value = false
  }
}
function showDrafts() {
  custom.value = true
  if (!busy.value) void load()
}
function search() {
  applied.value = keyword.value.trim()
  page.value = 1
  void load()
}
function open(action: DraftMode, row?: DraftSummary, template?: BotTemplate) {
  selected.value = row
  base.value = template
  mode.value = action
  editing.value = true
}
function saved() {
  custom.value = true
  keyword.value = ''
  search()
}
async function remove(row: DraftSummary) {
  if (removing.value || lifetime.signal.aborted) return
  removing.value = true
  try {
    const ok = await ElMessageBox.confirm('确认删除租户共享草稿「' + row.name + '」？', '删除草稿',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }).catch(() => false)
    if (!ok || lifetime.signal.aborted || !hasPermission('ai:bot-template:delete')) return
    await draftApi.remove(row, lifetime.signal)
    if (!lifetime.signal.aborted) ElMessage.success('草稿已删除')
    await load()
  } catch {
    if (!lifetime.signal.aborted) {
      ElMessage.warning('删除未完成，请刷新后核对草稿版本和权限')
      await load()
    }
  } finally {
    removing.value = false
  }
}
onMounted(load)
onBeforeUnmount(() => { pending?.abort(); lifetime.abort() })
</script>

<style scoped>
.library { min-width: 0; }
header, nav, article, .actions, .meta, .filters, form { display: flex; align-items: center; }
header, article, .filters { justify-content: space-between; gap: 12px; }
header { padding-bottom: 10px; border-bottom: 1px solid var(--el-border-color-light); }
nav { gap: 22px; }
nav button { position: relative; padding: 6px 0; border: 0; cursor: pointer; background: none; font: inherit; color: var(--el-text-color-regular); }
nav button[aria-pressed="true"] { color: var(--el-color-primary); font-weight: 600; }
nav button[aria-pressed="true"]::after { content: ''; position: absolute; inset: auto 0 -11px; height: 2px; background: currentColor; }
nav span { font-size: 12px; font-variant-numeric: tabular-nums; }
.note, small, .meta { font-size: 13px; color: var(--el-text-color-regular); line-height: 1.65; }
.note, .filters { margin: 12px 0; }
.filters .note { margin: 0; }
form { gap: 8px; width: 244px; }
.entries { max-height: 53vh; overflow-y: auto; }
article { padding: 15px 2px; border-bottom: 1px solid var(--el-border-color-lighter); }
article:last-child { border: 0; }
.copy { flex: 1; min-width: 0; overflow-wrap: anywhere; }
strong { color: var(--el-text-color-primary); font-size: 15px; }
small { display: block; margin: 4px 0; }
.meta { color: var(--el-text-color-secondary); font-size: 12px; flex-wrap: wrap; margin-top: 5px; }
.meta span + span::before { content: '·'; padding: 0 7px; }
.actions { flex-wrap: wrap; gap: 10px; }
.actions .el-button { margin: 0; }
.pages { overflow-x: auto; margin-top: 12px; }
@media (max-width: 680px) {
  article, .filters { flex-direction: column; align-items: stretch; gap: 8px; }
  .actions { justify-content: end; }
  form { width: 100%; }
  nav { gap: 12px; }
  header { gap: 5px; }
  header .el-button { padding: 6px 9px; }
  .entries { max-height: 46dvh; }
  .library { font-size: 13px; }
}
@media (max-width: 380px) { nav span { display: none; } }
</style>
