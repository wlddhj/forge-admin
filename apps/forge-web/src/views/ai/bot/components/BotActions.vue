<template>
  <el-button type="primary" :link="!mobile" :size="mobile ? 'small' : 'default'" @click.stop="emit('history')">
    {{ mobile ? '记录' : project ? '记录与结果' : '记录与草稿' }}
  </el-button>
  <el-button v-if="!project && !active && hasPermission('ai:bot:edit') && hasPermission('ai:bot:toggle') && hasPermission('ai:bot:report')"
    :link="!mobile" :size="mobile ? 'small' : 'default'" :disabled="busy" @click.stop="emit('rule')">
    {{ mobile ? '规则' : '汇报规则' }}
  </el-button>
  <el-button v-if="canRun" type="primary" :link="!mobile" :size="mobile ? 'small' : 'default'"
    :disabled="busy || row.occupied >= row.dailyLimit" @click.stop="emit('trial')">
    试跑
  </el-button>
  <el-button v-if="hasPermission('ai:bot:toggle') && (active || canRun)" :link="!mobile"
    :type="active ? 'warning' : 'success'" :size="mobile ? 'small' : 'default'"
    :disabled="busy" @click.stop="emit('toggle')">
    {{ active ? '暂停' : '启用' }}
  </el-button>
  <el-button v-if="!active && hasPermission('ai:bot:edit') && (!project || canBindIdentity())" :link="!mobile" :size="mobile ? 'small' : 'default'"
    :disabled="busy" @click.stop="emit('edit')">
    编辑
  </el-button>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { BotJob } from '@/api/ai/bot'
import { hasPermission } from '@/directives/permission'
import { canBindIdentity, canQueryProject, GITHUB_PROJECT } from '../projectAccess'

// 桌面行和移动底栏共享权限。失去运行权限时仍可暂停，启用时后端还会校验业务权限。
const props = defineProps<{ row: BotJob; busy: boolean; mobile?: boolean }>()
const emit = defineEmits<{ history: []; trial: []; toggle: []; edit: []; rule: [] }>()
const active = computed(() => props.row.state === 'ACTIVE')
const project = computed(() => props.row.templateCode === GITHUB_PROJECT)
const canRun = computed(() => hasPermission('ai:bot:run') && hasPermission('ai:agent:run')
  && (!project.value || canQueryProject()))
</script>
