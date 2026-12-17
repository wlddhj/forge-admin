<template>
  <el-button v-if="allowed" link type="primary" size="small" @click="open = true">提炼经验</el-button>
  <ExperienceDialog v-if="open && allowed" v-model="open" :run-id="runId" />
</template>

<script setup lang="ts">
import { computed, onDeactivated, ref, watch } from 'vue'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'
import type { ExperienceId } from '@/api/ai/experience'
import ExperienceDialog from './ExperienceDialog.vue'

// 对话与运行详情共用。详情传入运行归属，跨用户查看权限不能转为验收权。
const props = defineProps<{ runId: ExperienceId; ownerId?: ExperienceId }>()
const user = useUserStore()
const open = ref(false)
const allowed = computed(() => (props.ownerId == null || String(props.ownerId) === String(user.userInfo?.userId))
  && hasPermission('ai:agent:query') && hasPermission('ai:experience:submit'))
watch([() => props.runId, allowed, () => user.tenantId, () => user.userInfo?.userId], () => { open.value = false })
onDeactivated(() => { open.value = false })
</script>
