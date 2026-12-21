<template>
  <el-button type="primary" :link="!mobile" :size="mobile || compact ? 'small' : 'default'" @click.stop="emit('history')">
    {{ mobile || compact ? '记录' : row.capabilities?.reportable ? '记录与草稿' : '记录与结果' }}
  </el-button>
  <el-button v-if="row.capabilities?.reportable && !active && hasPermission('ai:bot:edit') && hasPermission('ai:bot:toggle') && hasPermission('ai:bot:report')"
    :link="!mobile" :size="mobile || compact ? 'small' : 'default'" :disabled="busy" @click.stop="emit('rule')">
    {{ mobile ? '规则' : '汇报规则' }}
  </el-button>
  <el-button v-if="canRun" type="primary" :link="!mobile" :size="mobile || compact ? 'small' : 'default'"
    :disabled="busy || row.occupied >= row.dailyLimit" @click.stop="emit('trial')">
    试跑
  </el-button>
  <el-button v-if="hasPermission('ai:bot:toggle') && (active || canRun)" :link="!mobile"
    :type="active ? 'warning' : 'success'" :size="mobile || compact ? 'small' : 'default'"
    :disabled="busy" @click.stop="emit('toggle')">
    {{ active ? '暂停' : '启用' }}
  </el-button>
  <el-button v-if="!active && row.capabilities && hasPermission('ai:bot:edit') && (!row.capabilities.serviceIdentity || canBindIdentity())" :link="!mobile" :size="mobile || compact ? 'small' : 'default'"
    :disabled="busy" @click.stop="emit('edit')">
    编辑
  </el-button>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { BotJob } from '@/api/ai/bot'
import { hasPermission } from '@/directives/permission'
import { canBindIdentity, canRunBot } from '../templateAccess'

// 自动化中心的 compact 只缩短记录按钮，桌面行和移动底栏共享权限。失去运行权限时仍可暂停，启用时后端还会校验业务权限。
const props = defineProps<{ row: BotJob; busy: boolean; mobile?: boolean; compact?: boolean }>()
const emit = defineEmits<{ history: []; trial: []; toggle: []; edit: []; rule: [] }>()
const active = computed(() => props.row.state === 'ACTIVE')
const canRun = computed(() => canRunBot(props.row.capabilities))
</script>
