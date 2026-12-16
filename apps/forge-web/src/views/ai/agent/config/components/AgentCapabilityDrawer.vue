<template>
  <el-drawer v-model="visible" :title="draft ? '预览配置变更' : 'Agent 能力预览'" size="min(720px, 100%)"
    :close-on-click-modal="false" :close-on-press-escape="!locked" :show-close="!locked" append-to-body destroy-on-close>
    <div v-loading="loading" class="capability">
      <div class="scope">
        <strong>{{ view?.agentName || row?.agentName }}</strong>
        <el-radio-group v-if="row?.executionMode !== 'BUSINESS'" v-model="scheduled" size="small"
          :disabled="locked" aria-label="调用入口" @change="load">
          <el-radio-button :value="false">用户对话</el-radio-button>
          <el-radio-button :value="true">定时任务</el-radio-button>
        </el-radio-group>
        <el-tag v-else effect="plain">业务调用</el-tag>
      </div>
      <el-alert v-if="failed" type="error" title="无法生成预览，请核对配置、权限或刷新重试。" :closable="false" />
      <template v-if="view">
        <div class="context">
          <el-tag :type="view.enabled ? 'success' : 'info'" size="small">
            {{ view.enabled ? '已启用' : '已停用' }}
          </el-tag>
          {{ view.globalOnly ? '平台默认' : '当前租户' }}
          <span v-if="draft">· 本次修改将保存到全局配置</span>
        </div>
        <el-alert v-for="item in view.issues" :key="item" type="warning" :title="item" :closable="false" />
        <el-tabs v-model="tab">
          <el-tab-pane v-if="draft" :label="'变更对比 (' + view.changes.length + ')'" name="diff">
            <el-empty v-if="!view.changes.length" description="与已保存的配置一致" :image-size="80" />
            <div v-for="change in view.changes" :key="change.field" class="change">
              <strong>{{ change.field }}</strong>
              <div><small>当前</small><span>{{ change.before }}</span></div>
              <div class="proposed"><small>拟保存</small><span>{{ change.after }}</span></div>
            </div>
          </el-tab-pane>
          <el-tab-pane label="生效能力" name="overview">
            <AgentCapabilitySummary :view="view" />
          </el-tab-pane>
          <el-tab-pane v-if="canTrial && row" label="只读试跑" name="trial" :disabled="!!view.issues.length">
            <AgentTrialPanel :id="row.id" :view="view" :draft="draft" @busy="busy = $event" />
          </el-tab-pane>
        </el-tabs>
      </template>
    </div>
    <template #footer>
      <div class="foot">
        <el-button :disabled="locked || loading" @click="load">刷新预览</el-button>
        <el-button :disabled="locked" @click="visible = false">{{ draft ? '返回编辑' : '关闭' }}</el-button>
        <el-button v-if="draft" type="primary" :loading="saving" :disabled="busy || !view?.changes.length"
          @click="view && emit('save', view.revision)">
          确认保存
        </el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { AgentConfig } from '@/api/ai/agent'
import { agentCapabilityApi, type AgentCapability, type AgentDraft } from '@/api/ai/agentCapability'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import AgentCapabilitySummary from './AgentCapabilitySummary.vue'
import AgentTrialPanel from './AgentTrialPanel.vue'

/** 由列表打开时只读，编辑页传入草稿时先显示差异，并将保存交还原表单。 */
const props = defineProps<{ modelValue: boolean; row?: AgentConfig; draft?: AgentDraft; saving?: boolean }>()
/** 保存时只发出已确认的基准版本，父组件提交同一份草稿。 */
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; save: [revision: string] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const store = useUserStore()
const canTrial = computed(() => hasPermission('ai:agent:query') && hasPermission('ai:agent:run') && hasPermission('ai:agent:trial'))
const scheduled = ref(false)
const view = ref<AgentCapability>()
const tab = ref('overview')
const loading = ref(false)
const failed = ref(false)
const busy = ref(false)
const locked = computed(() => busy.value || !!props.saving)
let generation = 0

// 切换身份、入口、草稿和列表行时清掉上次样例，忽略乱序返回的旧预览。
async function load() {
  const current = ++generation
  view.value = undefined
  failed.value = false
  busy.value = false
  if (!props.modelValue || !props.row) return
  loading.value = true
  tab.value = props.draft ? 'diff' : 'overview'
  try {
    const response = await agentCapabilityApi.preview(props.row.id, scheduled.value, props.draft)
    if (generation === current) view.value = response
  } catch {
    if (generation === current) failed.value = true
  } finally {
    if (generation === current) loading.value = false
  }
}

watch(() => [props.modelValue, props.row?.id, store.tenantId, props.draft], () => {
  scheduled.value = false
  void load()
}, { immediate: true })
</script>

<style scoped>
.capability { min-height: 180px; font-size: 14px; color: var(--el-text-color-regular); }
.scope, .context, .foot { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.scope { justify-content: space-between; margin-bottom: 10px; }
.scope strong { font-size: 18px; color: var(--el-text-color-primary); overflow-wrap: anywhere; }
.context { font-size: 13px; color: var(--el-text-color-secondary); margin-bottom: 10px; }
.change { padding: 14px 0; display: grid; gap: 7px; }
.change + .change { border-top: 1px solid var(--el-border-color); }
.change div { display: grid; gap: 12px; grid-template-columns: 46px 1fr; line-height: 1.5; overflow-wrap: anywhere; }
.change small { font-size: 13px; color: var(--el-text-color-secondary); }
.proposed { color: var(--el-color-primary); }
.foot { justify-content: flex-end; }
.foot .el-button { margin: 0; }
@media (max-width: 520px) {
  .foot { gap: 6px; }
  .foot .el-button { padding: 8px 10px; }
  .capability :deep(.el-tabs__item) { padding: 0 10px; }
}
</style>
