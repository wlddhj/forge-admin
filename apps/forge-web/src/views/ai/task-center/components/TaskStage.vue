<template>
  <div class="stage">
    <div v-if="row.stage || ratio == null" :title="row.stage || undefined" class="message">
      <el-icon v-if="row.state === 'RUNNING' && ratio == null" class="is-loading" aria-label="执行中"><Loading /></el-icon>
      {{ row.stage || stateLabel(row.state) }}
    </div>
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
import { Loading } from '@element-plus/icons-vue'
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
.message .is-loading { color: var(--el-color-primary); vertical-align: -2px; }
@media (prefers-reduced-motion: reduce) { .message .is-loading { animation: none; } }
.window, .progress { font-size: 12px; color: var(--el-text-color-secondary); }
.progress { display: flex; gap: 10px; align-items: center; }
.el-progress { flex: 1; max-width: 150px; }
</style>
