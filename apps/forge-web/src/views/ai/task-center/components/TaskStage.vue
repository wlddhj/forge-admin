<template>
  <div class="stage">
    <div v-if="row.stage" :title="row.stage" class="message">{{ row.stage }}</div>
    <div v-else-if="!row.windowTime && ratio == null">{{ stateLabel(row.state) }}</div>
    <div v-if="row.windowTime" class="window">
      {{ row.source === 'BOT' ? '岗位' : '任务' }} #{{ row.targetId }} · {{ formatDateTime(row.windowTime, true) }}
      · {{ triggerLabel }} · 尝试 #{{ row.attemptNo }}
    </div>
    <div v-if="ratio != null" class="progress">
      <el-progress :percentage="ratio" :show-text="false" :stroke-width="5" />
      <span>{{ row.completed }} / {{ row.total }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import type { TaskRow } from '@/api/ai/taskCenter'
import { formatDateTime } from '@/utils/dateFormat'
import { progress } from '../presentation'

defineOptions({ name: 'TaskStage' })
const props = defineProps<{ row: TaskRow }>()
const { getDictLabel: stateLabel } = useDict(DICT_TYPE.AI_TASK_STATE)
const { getDictLabel: jobTrigger } = useDict(DICT_TYPE.AI_JOB_TRIGGER)
const { getDictLabel: botTrigger } = useDict(DICT_TYPE.AI_BOT_TRIGGER)
const triggerLabel = computed(() => (props.row.source === 'BOT' ? botTrigger : jobTrigger)(props.row.triggerType ?? ''))
const ratio = computed(() => progress(props.row))
</script>

<style scoped>
.stage { font-size: 13px; overflow-wrap: anywhere; white-space: normal; line-height: 1.5; }
.message { display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; overflow: hidden; }
.window, .progress { font-size: 12px; color: var(--el-text-color-secondary); }
.progress { display: flex; gap: 10px; align-items: center; }
.el-progress { flex: 1; max-width: 150px; }
</style>
