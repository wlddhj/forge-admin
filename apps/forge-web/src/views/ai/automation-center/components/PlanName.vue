<template>
  <div class="heading">
    <button type="button" class="name" :title="row.name" @click.stop="emit('history')">{{ row.name }}</button>
    <dict-value v-if="summary" :dict-type="DICT_TYPE.AI_BOT_STATE" :value="row.state" />
  </div>
  <div class="summary" :title="target">{{ typeLabel ? typeLabel + ' · ' : '' }}{{ target }}</div>
  <template v-if="summary">
    <div v-if="row.bot" class="summary">
      {{ row.bot.firstTime }} 起 · 每 {{ row.bot.intervalHours }} 小时<span v-if="mobile"> · 今日 {{ row.bot.occupied }}/{{ row.bot.dailyLimit }} 次</span>
    </div>
    <div v-else class="summary">Cron · {{ row.job.cronExpression }}</div>
  </template>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { AutomationRow } from '@/api/ai/automationCenter'
import type { BotJob } from '@/api/ai/bot'
import { DICT_TYPE } from '@/constants/dict'

/** 任务行保留来源对象和联合行键。名称打开历史，手机点击摘要的其他区域可以选中整行。 */
export type PlanRow = AutomationRow & { key: string; name: string; state: BotJob['state'] }
const props = defineProps<{ row: PlanRow; summary: boolean; mobile: boolean; typeLabel?: string }>()
const emit = defineEmits<{ history: [] }>()
const target = computed(() => props.row.bot ? props.row.bot.templateName : props.row.job.teamCode || props.row.job.agentCode || '')
</script>

<style scoped>
.heading { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.name {
  padding: 0; border: 0; background: transparent; cursor: pointer; color: var(--el-color-primary); font: inherit;
  min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; text-align: left; line-height: 22px;
}
.name:hover { text-decoration: underline; }
.summary { color: var(--el-text-color-secondary); font-size: 12px; line-height: 18px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
