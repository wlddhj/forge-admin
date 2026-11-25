<template>
  <iframe
    v-if="goViewUrl"
    :src="goViewUrl"
    class="screen-iframe"
    allow="fullscreen"
    @error="handleError"
  />
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { ElMessage } from 'element-plus'

const route = useRoute()
const userStore = useUserStore()

const goViewUrl = computed(() => {
  const code = route.params.code
  const query = new URLSearchParams({ token: userStore.token })
  if (userStore.tenantId != null) query.set('tenantId', String(userStore.tenantId))
  const base = import.meta.env.DEV
    ? 'http://localhost:8001'
    : '/screen-app'
  query.set('code', String(code))
  if (typeof route.query.id === 'string') query.set('previewId', route.query.id)
  return `${base}/#/chart/preview/forge?${query}`
})

const handleError = () => {
  ElMessage.error('goView 预览加载失败')
}
</script>

<style scoped>
.screen-iframe { width: 100vw; height: 100vh; border: none; display: block; }
</style>
