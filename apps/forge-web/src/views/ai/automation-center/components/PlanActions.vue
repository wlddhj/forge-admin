<template>
  <BotActions v-if="row.kind === 'BOT'" :row="row.bot" compact :mobile="mobile" :busy="busy"
    @history="emit('act', 'history')" @edit="emit('act', 'edit')" @trial="emit('act', 'run')"
    @toggle="emit('act', 'toggle')" @rule="emit('act', 'rule')" />
  <template v-else>
    <el-button :link="!mobile" type="primary" size="small" @click.stop="emit('act', 'history')">记录</el-button>
    <el-button v-if="hasPermission('ai:agent:job:run')" :link="!mobile" type="primary" size="small"
      :disabled="busy" @click.stop="emit('act', 'run')">
      执行
    </el-button>
    <template v-if="hasPermission('ai:agent:job:config')">
      <el-button :link="!mobile" :type="row.job.status === 1 ? 'warning' : 'success'" size="small"
        :disabled="busy" @click.stop="emit('act', 'toggle')">
        {{ row.job.status === 1 ? '停止' : '启用' }}
      </el-button>
      <el-button :link="!mobile" type="primary" size="small" :disabled="busy" @click.stop="emit('act', 'edit')">编辑</el-button>
      <el-button :link="!mobile" type="danger" size="small" :disabled="busy" @click.stop="emit('act', 'remove')">删除</el-button>
    </template>
  </template>
</template>

<script setup lang="ts">
import type { AutomationRow } from '@/api/ai/automationCenter'
import { hasPermission } from '@/directives/permission'
import BotActions from '../../bot/components/BotActions.vue'

/** 桌面与移动端共享操作。岗位沿用模板权限和额度规则，删除只开放给通用任务。 */
export type PlanAction = 'history' | 'edit' | 'run' | 'toggle' | 'remove' | 'rule'
defineProps<{ row: AutomationRow; busy: boolean; mobile?: boolean }>()
const emit = defineEmits<{ act: [action: PlanAction] }>()
</script>
