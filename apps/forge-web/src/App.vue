<template>
  <router-view />
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { useUserStore } from '@/stores/user'
import { useTenantConfig } from '@/composables/useTenantConfig'

const user = useUserStore()
const businessAi = useBusinessAiStore()
// 状态请求独立于登录、路由和权限加载。令牌续期不重置身份，账号或租户变化立即撤下入口。
watch(() => user.token && user.userInfo ? `${user.userInfo.userId}/${user.tenantId ?? ''}` : '',
  key => businessAi.bindSession(key), { immediate: true, flush: 'sync' })
onBeforeUnmount(() => businessAi.bindSession(''))

// 启动时拉取后端多租户配置,决定是否显示租户相关 UI
onMounted(async () => {
  const { loadIfNeeded } = useTenantConfig()
  await loadIfNeeded()
})
</script>

<style>
#app {
  width: 100%;
  height: 100%;
}
</style>
