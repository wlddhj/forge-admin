<template>
  <el-form-item label="服务身份" required>
    <el-select v-model="selected" filterable clearable placeholder="选择已启用的服务身份" :loading="loading"
      aria-label="服务身份" @change="choose">
      <el-option v-for="item in available" :key="item.id" :value="item.id"
        :label="item.name + ' · ' + item.repository + ' · v' + item.revision" />
    </el-select>
    <p v-if="failure" role="alert" class="help warning">读取失败，请重新打开岗位设置。</p>
    <p v-else-if="!loading && !available.length" class="help">
      请先在「服务身份」中启用身份，确保所有授权工具均在当前模板支持范围内。
    </p>
    <p v-else-if="stale && !selected" class="help warning">原身份或授权版本已失效，请重新核对后选择。</p>
    <section v-if="current" class="summary">
      <div class="line">
        <strong>{{ current.repository }}</strong>
        <span>今日剩余 {{ Math.max(0, current.dailyLimit - current.used) }} / {{ current.dailyLimit }} 次</span>
      </div>
      <div>{{ current.titles.join('、') }} · 每轮 {{ current.titles.length }} 次 MCP 调用</div>
      <div v-if="current.authenticated">部分或全部工具使用服务令牌核验公开状态。</div>
      <div v-if="current.dailyLimit < current.titles.length" class="warning">单轮调用次数超过身份每日上限，请先调整授权或上限。</div>
      <div v-else-if="current.dailyLimit - current.used < current.titles.length" class="warning">今日剩余额度不足一轮，上海时间零点重置。</div>
    </section>
  </el-form-item>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { botIdentityApi, type BotIdentity, type BotToolOption } from '@/api/ai/botIdentity'
import type { BotAssignment, BotJob } from '@/api/ai/bot'

/** 只回传已核对的身份与版本。打开编辑时不自动同名替换，不把仓库、工具或调用参数交给岗位保存接口。 */
const assignment = defineModel<BotAssignment>()
const props = defineProps<{ row?: BotJob; supportedTools: string[] }>()
const selected = ref<string>()
const loading = ref(true)
const stale = ref(false)
const failure = ref(false)
let active = true

function option(item: BotIdentity, options: BotToolOption[]) {
  const tools = options.filter(o => item.bindings.some(b =>
    b.code === o.binding.code && b.serviceRevision === o.binding.serviceRevision))
  if (!item.enabled || item.invalidCount || !tools.length || tools.length !== item.bindings.length) return []
  if (!tools.every(tool => props.supportedTools.includes(tool.toolName))) return []
  return [{
    id: item.id, name: item.name, revision: item.revision, dailyLimit: item.dailyLimit, used: item.used,
    repository: tools[0].repository, titles: tools.map(t => t.title),
    authenticated: tools.some(t => t.authenticatedVerification)
  }]
}
const available = ref<ReturnType<typeof option>>([])
const current = computed(() => available.value.find(item => item.id === selected.value))

function choose() {
  const item = current.value
  assignment.value = item && item.dailyLimit >= item.titles.length
    ? { identityId: item.id, identityRevision: item.revision } : undefined
}

onBeforeUnmount(() => { active = false })
onMounted(async () => {
  try {
    // 读取本地目录，不测试服务，也不消耗调用额度。每次新开表单都重新核对当前租户授权。
    let page = 1
    const size = 1000
    while (active) {
      const data = await botIdentityApi.list(page, size)
      if (!active || !data.online) return
      available.value.push(...data.list.flatMap(row => option(row, data.options)))
      if (data.list.length < size || page * size >= Number(data.total)) break
      page++
    }
    if (props.row) {
      const saved = available.value.find(item => item.id === String(props.row?.identityId)
        && item.revision === props.row?.identityRevision)
      stale.value = !saved
      selected.value = saved?.id
      choose()
    }
  } catch {
    failure.value = true
    available.value = []
  } finally {
    loading.value = false
  }
})
</script>

<style scoped>
.summary { width: 100%; margin-top: 8px; padding: 9px 12px; background: var(--el-fill-color-light); border-radius: 6px;
  line-height: 1.7; font-size: 13px; color: var(--el-text-color-regular); overflow-wrap: anywhere; }
.line { display: flex; justify-content: space-between; gap: 4px 12px; flex-wrap: wrap; }
.line span, .help { color: var(--el-text-color-secondary); font-size: 12px; }
.help { margin: 5px 0 0; line-height: 1.6; }
.warning { color: var(--el-color-warning); }
</style>
