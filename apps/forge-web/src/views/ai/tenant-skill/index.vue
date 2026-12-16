<template>
  <SkillCenter :key="String(store.tenantId)" />
</template>

<script setup lang="ts">
import { provide } from 'vue'
import { useUserStore } from '@/stores/user'
import SkillCenter from '../skill/index.vue'
import { tenantCenterKey } from '../skill/useSkillCenter'

defineOptions({ name: 'AiTenantSkill' })
// 切换租户时销毁当前工作稿、试跑结果与弹窗，避免残留之前租户的内容。
const store = useUserStore()
provide(tenantCenterKey, true)
</script>
