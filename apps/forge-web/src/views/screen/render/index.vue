<template>
  <iframe
    v-if="ready"
    :src="goViewUrl"
    class="screen-iframe"
    allow="fullscreen"
  />
  <div v-else class="screen-render">
    <span class="loading">{{ error || '加载中...' }}</span>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, watch, computed } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getPublicScreenByCode, getScreenByCode } from '@/api/screen'
import { applyScreenTheme } from '@/themes/screen'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const userStore = useUserStore()
const ready = ref(false)
const error = ref('')
const publicTenant = computed(() => {
  const tenant = route.query.tenantId
  return typeof tenant === 'string' && /^\d+$/.test(tenant) ? tenant : ''
})

const goViewUrl = computed(() => {
  const code = route.params.code
  const base = import.meta.env.DEV ? 'http://localhost:8001' : '/screen-app'
  const query = new URLSearchParams({ code: String(code), runtime: '1' })
  if (publicTenant.value) {
    query.set('publicTenant', publicTenant.value)
  } else {
    if (userStore.token) query.set('token', userStore.token)
    if (userStore.tenantId != null) query.set('tenantId', String(userStore.tenantId))
  }
  return `${base}/#/chart/preview/forge?${query}`
})

const load = async () => {
  ready.value = false
  error.value = ''
  const fullPath = route.fullPath
  try {
    const code = String(route.params.code)
    const detail = publicTenant.value
      ? await getPublicScreenByCode(publicTenant.value, code)
      : await getScreenByCode(code)
    if (fullPath !== route.fullPath) return
    if (detail.theme) applyScreenTheme(detail.theme as any)
    ready.value = true
  } catch (e: any) {
    if (fullPath !== route.fullPath) return
    error.value = '大屏加载失败'
    if (e?.response?.status === 401 || e?.response?.status === 403) {
      ElMessage.error('无权访问该大屏')
    } else if (e?.response?.status === 404) {
      ElMessage.error('大屏不存在')
    } else {
      ElMessage.error('大屏加载失败')
    }
  }
}

onMounted(load)
watch(() => route.fullPath, load)
</script>

<style scoped>
.screen-iframe { width: 100vw; height: 100vh; border: none; display: block; }
.screen-render { width: 100vw; height: 100vh; display: flex; align-items: center; justify-content: center; background: var(--screen-bg, #000); }
.loading { color: var(--screen-text-primary, #e0e6f1); }
</style>
