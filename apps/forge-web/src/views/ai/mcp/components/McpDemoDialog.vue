<template>
  <el-dialog v-model="visible" title="内置演示 · 业务查询" :width="isMobile ? '94%' : '540px'" append-to-body>
    <el-alert type="info" :closable="false" show-icon title="使用模拟数据，不连接外部系统，也不保存授权。" />
    <div v-if="failed" class="status">演示暂时不可用，请重新打开。</div>
    <div v-else-if="!tools.length" class="status">正在连接内置服务并发现工具…</div>
    <template v-else>
      <p>已发现 {{ tools.length }} 个工具，其中 {{ tools.filter(item => !item.reason).length }} 个可试用。</p>
      <section v-for="tool in tools" :key="tool.name">
        <div class="line">
          <strong>{{ tool.title }}</strong>
          <el-button v-if="!tool.reason" type="primary" link :loading="pending === tool.name"
            :disabled="!!pending" :aria-label="'试查' + tool.title" @click="run(tool.name)">
            试查
          </el-button>
          <el-tag v-else type="info" size="small">已拦截</el-tag>
        </div>
        <code>{{ tool.name }}</code>
        <p v-if="tool.reason">{{ tool.reason }}</p>
        <p v-else-if="results[tool.name]" class="output" role="status">{{ results[tool.name] }}</p>
      </section>
    </template>
    <template #footer><el-button @click="visible = false">关闭</el-button></template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { mcpApi, type McpTool } from '@/api/ai/mcp'
import { useResponsive } from '@/composables/useResponsive'

/** 演示仅访问内置的两个接口，关闭时销毁目录和所有试查结果。 */
const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const tools = ref<McpTool[]>([])
const results = ref<Record<string, string>>({})
const pending = ref('')
const failed = ref(false)
const request = new AbortController()

onMounted(async () => {
  try {
    tools.value = await mcpApi.demoTools(request.signal)
  } catch {
    failed.value = true
  }
})
async function run(name: string) {
  if (pending.value || !tools.value.some(t => t.name === name && !t.reason)) return
  pending.value = name
  try {
    results.value[name] = (await mcpApi.demo(name, request.signal)).message
  } catch {
    results.value[name] = '试查失败，请重试。'
  } finally {
    pending.value = ''
  }
}
onBeforeUnmount(() => request.abort())
</script>

<style scoped>
.line { display: flex; align-items: center; justify-content: space-between; margin-bottom: 4px; }
section { padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); }
code, p, .status { font-size: 13px; color: var(--el-text-color-secondary); line-height: 1.6; }
.status, section p { margin: 8px 0 0; }
.output { color: var(--el-text-color-primary); background: var(--el-fill-color-light); padding: 8px 12px; border-radius: 6px; }
</style>
