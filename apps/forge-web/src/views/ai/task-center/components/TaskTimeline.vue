<template>
  <section class="timeline" aria-label="任务时间线">
    <h4>时间线 <small v-if="detail.truncated">仅显示最近 {{ detail.events.length }} 条</small></h4>
    <p v-if="!detail.events.length" class="muted">暂无过程事件，提交和结束时间以原记录为准。</p>
    <ol v-else>
      <li v-for="event in newest" :key="event.sequence">
        <div class="headline">
          <span>{{ kindLabel(event.kind) }}</span>
          <dict-value v-if="event.state" :dict-type="DICT_TYPE.AI_TASK_STATE" :value="event.state" />
          <span v-if="event.completed != null && event.total">{{ event.completed }} / {{ event.total }}</span>
          <time>{{ formatDateTime(event.occurredAt, true) }}</time>
        </div>
        <div v-if="event.stage" class="description">{{ event.stage }}</div>
      </li>
    </ol>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import type { TaskDetail } from '@/api/ai/taskCenter'
import { formatDateTime } from '@/utils/dateFormat'

defineOptions({ name: 'TaskTimeline' })
const props = defineProps<{ detail: TaskDetail }>()
const { getDictLabel: kindLabel } = useDict(DICT_TYPE.AI_TASK_EVENT_KIND)
// 同一毫秒内可能有审批、恢复和终态多个事件，始终沿用服务端事件序号。
const newest = computed(() => [...props.detail.events].reverse())
</script>

<style scoped>
h4 { margin: 0 0 16px; }
small, time, .muted { color: var(--el-text-color-secondary); font-weight: 400; font-size: 12px; }
ol { padding: 0 0 0 5px; margin: 0; list-style: none; }
li { position: relative; padding: 0 0 18px 18px; border-left: 1px solid var(--el-border-color-lighter); }
li:last-child { border-color: transparent; }
li::before { content: ''; position: absolute; left: -5px; top: 5px; width: 9px; height: 9px; border-radius: 50%; background: var(--el-border-color); }
li:first-child::before { background: var(--el-color-primary); }
.headline { display: flex; align-items: center; gap: 6px 10px; flex-wrap: wrap; min-height: 20px; font-size: 13px; }
time { margin-left: auto; }
.description { margin-top: 4px; color: var(--el-text-color-regular); font-size: 13px; line-height: 1.6; overflow-wrap: anywhere; }
</style>
