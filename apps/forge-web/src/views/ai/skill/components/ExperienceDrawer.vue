<template>
  <el-drawer v-model="visible" title="经验候选" size="min(650px, 100%)" append-to-body destroy-on-close>
    <div class="queue">
      <div class="line summary">
        <span v-if="statistics" aria-live="polite">
          当前租户共 {{ statistics.total }} 条，{{ statistics.pending }} 条待审阅，<strong>你可审阅 {{ statistics.reviewable }} 条</strong>
        </span>
        <span v-else>{{ statistics === null ? '统计加载失败，请刷新重试。' : '正在统计经验候选…' }}</span>
        <el-button :loading="loading" @click="refresh">刷新</el-button>
      </div>
      <!-- 全部包含所有终态。筛选只切换明细，统计始终显示整个租户的数量。 -->
      <div class="filters" role="group" aria-label="候选状态">
        <button v-for="item in filters" :key="item.value" type="button" class="filter"
          :aria-pressed="state === item.value" @click="filterBy(item.value)">
          <span class="label">
            <i v-if="item.value" aria-hidden="true" :style="{ backgroundColor: 'var(--el-color-' + getTagType(item.value) + ')' }" />
            {{ item.label }}
          </span>
          <strong>{{ item.count ?? '—' }}</strong>
        </button>
      </div>
      <p class="intro">仅展示已确认分享的方法。本人提交的候选由他人审阅。采纳只创建技能草稿，不影响线上绑定。</p>
      <section v-loading="loading" class="records">
        <el-alert v-if="failed" title="候选加载失败，请检查权限后刷新。" type="error" :closable="false" />
        <el-empty v-else-if="!loading && !rows.length" :image-size="80" description="当前筛选下没有经验候选" />
        <article v-for="row in rows" :key="String(row.id)">
          <div class="line">
            <strong>{{ row.title }}</strong>
            <dict-value :dict-type="DICT_TYPE.AI_EXPERIENCE_STATE" :value="row.state" />
          </div>
          <p>{{ row.description }}</p>
          <div class="meta">候选 #{{ row.id }} · 来源运行 #{{ row.runId }} · {{ formatDateTime(row.createTime, true) }} 提交</div>
          <div class="line actions">
            <span v-if="row.mine && row.state === 'PENDING'">本人提交，需他人审阅</span>
            <el-button v-else-if="row.skillId" link type="primary" @click="showSkill(row.skillId)">查看技能 {{ row.skillCode }}</el-button>
            <dict-value v-else-if="row.reason" :dict-type="DICT_TYPE.AI_EXPERIENCE_REASON" :value="row.reason" />
            <el-button v-if="row.skillId && row.id" link type="primary" @click="traceId = row.id">版本与效果</el-button>
            <el-button type="primary" size="small" :plain="row.mine || row.state !== 'PENDING'" @click="open(row)">
              {{ row.state === 'PENDING' && !row.mine ? '审阅方法' : '查看方法' }}
            </el-button>
          </div>
        </article>
      </section>
      <ExperienceTraceDialog v-if="traceId" :id="traceId" :model-value="true" @update:model-value="traceId = undefined" />
      <ExperienceDialog v-if="detail && selected" v-model="detail" :candidate="selected" :run-id="selected.runId"
        @success="handled" />
    </div>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { experienceApi, type Experience, type ExperienceStatistics } from '@/api/ai/experience'
import type { SkillId } from '@/api/ai/skill'
import { useDict } from '@/composables/useDict'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import ExperienceTraceDialog from './ExperienceTraceDialog.vue'
import ExperienceDialog from '../../components/ExperienceDialog.vue'

// 统计由租户技能页共享，undefined 表示首次加载，null 表示失败。两种情况下仍可独立筛选列表。
const props = defineProps<{ statistics?: ExperienceStatistics | null }>()
const visible = defineModel<boolean>({ required: true })
// 打开、手动刷新或处理成功后通知入口重查统计。采纳和查看已有草稿沿用打开技能详情的事件。
const emit = defineEmits<{ refresh: []; success: [skillId: SkillId] }>()
const store = useUserStore()
const allowed = computed(() => hasPermission('ai:tenant-skill:query') && hasPermission('ai:experience:review'))
const { dictData: states, getTagType } = useDict(DICT_TYPE.AI_EXPERIENCE_STATE)
const filters = computed(() => {
  const stats = props.statistics
  const counts: Record<string, number | string | undefined> = {
    PENDING: stats?.pending, ADOPTED: stats?.adopted, REJECTED: stats?.rejected, WITHDRAWN: stats?.withdrawn
  }
  return [
    { value: '', label: '全部', count: stats?.total },
    ...states.value.map(item => ({ value: item.dictValue, label: item.dictLabel, count: counts[item.dictValue] }))
  ]
})
const state = ref('PENDING')
const page = ref(1)
const size = ref(20)
const total = ref(0)
const loading = ref(false)
const failed = ref(false)
const detail = ref(false)
const traceId = ref<Experience['id']>()
const selected = ref<Experience>()
const rows = ref<Experience[]>([])
let request = 0

// 快速切换筛选、关闭或身份变化时，旧响应不得写回当前租户。
function clear() {
  request++
  rows.value = []
  traceId.value = selected.value = undefined
  loading.value = failed.value = detail.value = false
}

async function load() {
  clear()
  if (!visible.value || !allowed.value) return
  const token = request
  loading.value = true
  try {
    const result = await experienceApi.page(state.value || undefined, page.value, size.value)
    if (token !== request) return
    rows.value = result.list
    total.value = Number(result.total)
  } catch {
    if (token === request) {
      failed.value = true
      total.value = 0
    }
  } finally {
    if (token === request) loading.value = false
  }
}

function reset() {
  page.value = 1
  total.value = 0
  void load()
}

function filterBy(value: string) {
  if (state.value === value) return
  state.value = value
  reset()
}

function refresh() {
  emit('refresh')
  void load()
}

function open(row: Experience) {
  selected.value = row
  detail.value = true
}

function close() {
  clear()
  visible.value = false
}

function showSkill(id: SkillId) {
  close()
  emit('success', id)
}

function handled(id?: SkillId) {
  emit('refresh')
  if (id != null) showSkill(id)
  else reset()
}

watch(visible, open => {
  if (!open) return clear()
  state.value = 'PENDING'
  emit('refresh')
  reset()
}, { immediate: true })
watch([() => store.tenantId, () => store.userInfo?.userId, allowed], close)
onDeactivated(close)
onBeforeUnmount(clear)
</script>

<style scoped>
.queue { color: var(--el-text-color-regular); font-size: 14px; line-height: 1.6; }
.summary > span { flex: 1; }
.summary strong { color: var(--el-color-primary); white-space: nowrap; }
.filters { display: flex; flex-wrap: wrap; gap: 8px; margin: 12px 0; }
.filter {
  flex: 1 0 80px; display: grid; justify-items: center; gap: 3px; padding: 9px 6px;
  font: inherit; color: var(--el-text-color-regular); background: var(--el-bg-color);
  border: 1px solid var(--el-border-color); border-radius: 8px; cursor: pointer;
}
.filter:hover, .filter:focus-visible { border-color: var(--el-color-primary); }
.filter[aria-pressed="true"] {
  color: var(--el-color-primary); border-color: currentColor; background: var(--el-color-primary-light-9);
}
.label { display: inline-flex; align-items: center; gap: 5px; font-size: 13px; }
.label i { width: 7px; height: 7px; border-radius: 50%; }
.filter strong { font-size: 20px; line-height: 1.2; font-variant-numeric: tabular-nums; }
.filter[aria-pressed="true"] strong { color: inherit; }
@media (max-width: 500px) {
  .filters { gap: 4px; }
  .filter { flex-basis: 0; padding: 8px 2px; }
  .label { gap: 3px; font-size: 12px; white-space: nowrap; }
  .label i { width: 5px; height: 5px; }
  .filter strong { font-size: 18px; }
}
.intro { color: var(--el-text-color-secondary); font-size: 13px; margin: 0; }
.line { display: flex; justify-content: space-between; gap: 8px; flex-wrap: wrap; align-items: center; }
.records { margin-top: 12px; min-height: 140px; }
article { padding: 16px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
strong { color: var(--el-text-color-primary); font-size: 15px; }
article p { margin: 6px 0; }
.actions { margin-top: 12px; font-size: 13px; }
.actions > :last-child { margin-left: auto; }
.meta { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
