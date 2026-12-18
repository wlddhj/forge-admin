<template>
  <section v-loading="loading" class="tasks">
    <header>
      <h3>{{ title }} <span v-if="total">{{ total }}</span></h3>
      <el-button link type="primary" @click="router.push('/ai/task-center')">任务中心</el-button>
    </header>
    <p v-if="failed">加载失败，<el-button link type="primary" @click="load">重新加载</el-button></p>
    <p v-else-if="!rows.length && !loading">{{ view === 'PENDING' ? '暂无需要你审批的待办' : '还没有可见的任务' }}</p>
    <button v-for="row in rows" :key="row.source + ':' + row.recordId" type="button" @click="open(row)">
      <span><strong :title="row.title">{{ row.title }}</strong><small>{{ formatDateTime(row.createdAt, true) }}</small></span>
      <DictValue :dict-type="DICT_TYPE.AI_TASK_STATE" :value="row.state" />
    </button>
    <TaskDetailDrawer v-if="selected && showing" v-model="showing" :row="selected"
      @change="emit('change')" @revoked="revoked" @draft="openDraft" @run="openRun" />
    <BotDraftDialog v-if="draft && viewing" v-model="viewing" :row="draft" />
    <RunDetailDrawer :key="context" ref="drawer" />
  </section>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { taskCenterApi, type TaskRow } from '@/api/ai/taskCenter'
import type { ScheduleId } from '@/api/ai/schedule'
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import RunDetailDrawer from '../../agent/run/components/RunDetailDrawer.vue'
import TaskDetailDrawer from '../../task-center/components/TaskDetailDrawer.vue'
import BotDraftDialog from '../../task-center/components/BotDraftDialog.vue'

const props = defineProps<{ view: 'MINE' | 'PENDING'; title: string; refresh: number }>()
const emit = defineEmits<{ change: [] }>()
const router = useRouter()
const loading = ref(false)
const failed = ref(false)
const total = ref(0)
const rows = ref<TaskRow[]>([])
const selected = ref<TaskRow>()
const showing = ref(false)
const draft = ref<TaskRow>()
const viewing = ref(false)
const context = ref(0)
const drawer = ref<InstanceType<typeof RunDetailDrawer>>()
let request: AbortController | undefined

function open(row: TaskRow) {
  selected.value = row
  showing.value = true
}
function openDraft(row: TaskRow) {
  draft.value = row
  viewing.value = true
}
function openRun(id: ScheduleId) {
  void drawer.value?.open(id)
}

// 任务中心判定失权时立即卸载所有关联详情，同步刷新两个视图。
function revoked() {
  context.value++
  selected.value = draft.value = undefined
  showing.value = viewing.value = false
  emit('change')
}

// 复用任务中心本人视图和审批视图，不能从汇总数字推断可见任务。
async function load() {
  request?.abort()
  const current = request = new AbortController()
  loading.value = true
  failed.value = false
  rows.value = []
  total.value = 0
  try {
    const page = await taskCenterApi.list({ view: props.view, pageNum: 1, pageSize: 5 }, current.signal)
    if (current.signal.aborted) return
    rows.value = page.records
    total.value = page.total
  } catch {
    if (!current.signal.aborted) failed.value = true
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}

watch(() => props.refresh, load, { immediate: true })
onBeforeUnmount(() => request?.abort())
</script>

<style scoped>
h3 span { color: var(--el-color-primary); font-size: 13px; padding-left: 4px; }
button:not(.el-button) {
  display: flex; align-items: center; gap: 12px; width: 100%; padding: 10px 0;
  border: 0; border-top: 1px solid var(--el-border-color-lighter); cursor: pointer;
  color: var(--el-text-color-primary); background: none; text-align: left; font: inherit;
}
button:hover strong { color: var(--el-color-primary); }
button > span:first-child { min-width: 0; flex: 1; }
strong { font-weight: 500; display: block; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
small { display: block; margin-top: 3px; color: var(--el-text-color-secondary); }
</style>
