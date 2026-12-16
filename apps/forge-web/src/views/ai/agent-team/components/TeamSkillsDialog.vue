<template>
  <el-dialog v-model="visible" :title="'角色技能 · ' + team?.teamName" width="540px" class="dialog-form-responsive"
    append-to-body destroy-on-close :close-on-click-modal="false">
    <el-alert type="info" :closable="false" title="每个角色最多绑定 3 项。独立 Agent 的绑定不会带入团队，角色之间也不共享技能。" />
    <div v-for="role in roles" :key="role.id" class="role">
      <div>
        <strong>{{ role.agentName }}</strong>
        <p>{{ role.description }}</p>
      </div>
      <el-button type="primary" link @click="select(role)">配置技能</el-button>
    </div>
    <AgentSkillDrawer v-if="team" v-model="editing" :row="selected" :team-id="team.id" />
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import type { AgentTeam } from '@/api/ai/agentTeam'
import AgentSkillDrawer from '@/views/ai/agent/config/components/AgentSkillDrawer.vue'

/** 仅对已保存的团队角色进行单独绑定，用稳定的 Agent 编号定位各个专家。 */
const props = defineProps<{ modelValue: boolean; team?: AgentTeam }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const editing = ref(false)
const selected = ref<{ id: number; agentName: string }>()
const roles = computed(() => [
  { id: 0, agentName: '团队主管', description: '分派任务与汇总结果' },
  ...(props.team?.members ?? []).map(member => ({
    id: member.agentId,
    agentName: member.agentName || '专家 #' + member.agentId,
    description: member.memberRole
  }))
])

function select(role: { id: number; agentName: string }) {
  selected.value = role
  editing.value = true
}
</script>

<style scoped>
.role { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 14px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.role p { margin-top: 6px; color: var(--el-text-color-secondary); overflow-wrap: anywhere; }
</style>
