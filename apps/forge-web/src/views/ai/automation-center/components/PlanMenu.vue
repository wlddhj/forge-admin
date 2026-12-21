<template>
  <div class="commands">
    <el-button v-if="canCreate" type="primary" :icon="Plus" @click="emit('create')">新建任务</el-button>
    <el-button v-if="readBots" @click="emit('templates')">岗位模板</el-button>
    <el-button v-if="mobile && hasMore" :aria-expanded="expanded" @click="expanded = !expanded">
      {{ expanded ? '收起' : '更多' }}
    </el-button>
    <template v-if="!mobile || expanded">
      <el-button v-if="identity" @click="emit('identity')">服务身份</el-button>
      <el-button v-if="canReport" @click="emit('reports')">汇报记录</el-button>
      <router-link v-if="hasPermission('ai:task-center:query')" to="/ai/task-center?view=SCHEDULED">执行记录</router-link>
      <router-link v-if="hasPermission('ai:cost:query')" to="/ai/cost">成本与预算</router-link>
      <router-link v-if="readBots && hasPermission('ai:bot:approve')" to="/my/agent-todos">我的待办</router-link>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { hasPermission } from '@/directives/permission'
import { canBindIdentity } from '../../bot/templateAccess'

/** 仅提供当前来源允许的操作与跳转，手机默认收起辅助入口，保留任务列表的可用高度。 */
const props = defineProps<{ canCreate: boolean; readBots: boolean; canReport: boolean; mobile: boolean }>()
const emit = defineEmits<{ create: []; templates: []; identity: []; reports: [] }>()
const expanded = ref(false)
const identity = computed(() => props.readBots && canBindIdentity())
const hasMore = computed(() => identity.value || props.canReport || (props.readBots && hasPermission('ai:bot:approve'))
  || hasPermission('ai:task-center:query') || hasPermission('ai:cost:query'))
</script>

<style scoped>
.commands { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.commands .el-button { margin: 0; }
.commands a { color: var(--el-color-primary); text-decoration: none; font-size: 14px; margin-inline: 4px; }
.commands a:hover { text-decoration: underline; }
@media (max-width: 768px) {
  .commands { gap: 6px; }
  .commands .el-button { padding: 6px; font-size: 13px; }
}
@media (max-width: 380px) {
  .commands .el-button { padding-inline: 4px; font-size: 12px; }
  .commands :deep(.el-button .el-icon) { display: none; }
  .commands :deep(.el-button .el-icon + span) { margin-left: 0; }
}
</style>
