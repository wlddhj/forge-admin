<template>
  <el-drawer v-model="visible" :title="draft ? '预览配置变更' : 'Agent 能力预览'" size="min(760px, 100%)"
    header-class="agent-preview-head" body-class="agent-preview-body" footer-class="agent-preview-foot"
    :close-on-click-modal="false" :close-on-press-escape="!locked" :show-close="!locked" append-to-body destroy-on-close>
    <template #header>
      <div class="identity">
        <el-icon class="avatar" :size="26" aria-hidden="true"><Cpu /></el-icon>
        <div class="agent">
          <div class="name">
            <h2 :title="view?.agentName || row?.agentName">{{ view?.agentName || row?.agentName }}</h2>
            <dict-value v-if="view" :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="Number(view.enabled)" />
          </div>
          <div class="context">
            <span>{{ draft ? '预览配置变更' : 'Agent 能力预览' }}</span>
            <span v-if="view">{{ view.globalOnly ? '平台默认' : '当前租户' }}</span>
            <span v-if="row?.executionMode === 'BUSINESS'">业务调用</span>
          </div>
        </div>
        <el-radio-group v-if="row?.executionMode !== 'BUSINESS'" v-model="scheduled" class="entry"
          :disabled="locked" aria-label="调用入口" @change="load">
          <el-radio-button :value="false">用户对话</el-radio-button>
          <el-radio-button :value="true">定时任务</el-radio-button>
        </el-radio-group>
      </div>
    </template>
    <div v-loading="loading" class="capability">
      <el-alert v-if="failed" type="error" show-icon title="无法生成预览，请核对配置、权限或刷新重试。" :closable="false" />
      <template v-if="view">
        <el-alert v-for="item in view.issues" :key="item" type="warning" show-icon :title="item" :closable="false" />
        <el-tabs v-model="tab" class="preview-tabs">
          <el-tab-pane v-if="draft" :label="'变更对比 (' + view.changes.length + ')'" name="diff">
            <el-empty v-if="!view.changes.length" description="与已保存的配置一致" :image-size="80" />
            <div v-for="change in view.changes" :key="change.field" class="change">
              <strong>{{ change.field }}</strong>
              <div><small>当前</small><span>{{ change.before }}</span></div>
              <div class="proposed"><small>拟保存</small><span>{{ change.after }}</span></div>
            </div>
          </el-tab-pane>
          <el-tab-pane name="overview">
            <template #label><el-icon aria-hidden="true"><Grid /></el-icon>生效能力</template>
            <AgentCapabilitySummary :view="view" />
          </el-tab-pane>
          <el-tab-pane v-if="canTrial && row" name="trial" :disabled="!!view.issues.length">
            <template #label><el-icon aria-hidden="true"><VideoPlay /></el-icon>只读试跑</template>
            <AgentTrialPanel :id="row.id" :view="view" :draft="draft" @busy="busy = $event" />
          </el-tab-pane>
        </el-tabs>
      </template>
    </div>
    <template #footer>
      <div class="foot">
        <span v-if="draft" class="save-note">本次修改将保存到全局配置</span>
        <el-button text :icon="Refresh" :disabled="locked || loading" @click="load">刷新预览</el-button>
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
import { Cpu, Grid, Refresh, VideoPlay } from '@element-plus/icons-vue'
import { DICT_TYPE } from '@/constants/dict'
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
/* 抽屉挂载到 body，使用仅分配给该抽屉的插槽类控制边距。 */
:global(.el-drawer__header.agent-preview-head) {
  padding: 22px 24px 12px;
  margin: 0;
  gap: 20px;
}
:global(.el-drawer__body.agent-preview-body) {
  padding: 0;
  background: var(--el-fill-color-lighter);
}
:global(.el-drawer__footer.agent-preview-foot) {
  padding: 12px 24px calc(12px + var(--safe-area-inset-bottom, 0px));
  border-top: 1px solid var(--el-border-color-lighter);
}
.identity, .name, .context, .foot { display: flex; align-items: center; }
.identity { min-width: 0; gap: 14px; }
.identity .avatar {
  flex: none;
  width: 46px;
  height: 46px;
  border-radius: 13px;
  color: var(--el-color-primary);
  background: color-mix(in srgb, currentColor 11%, transparent);
}
.agent { min-width: 0; flex: 1; }
.name { gap: 8px; }
.name h2 {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  overflow-wrap: anywhere;
  font-size: 20px;
  font-weight: 600;
  line-height: 1.4;
}
.name :deep(.dict-value-container) { flex: none; }
.context { flex-wrap: wrap; gap: 4px 10px; margin-top: 4px; color: var(--el-text-color-regular); font-size: 13px; }
.context span + span { border-left: 1px solid var(--el-border-color); padding-left: 10px; }
.entry { flex: none; padding: 3px; border-radius: 9px; background: var(--el-fill-color); }
.entry :deep(.el-radio-button .el-radio-button__inner) {
  padding: 8px 14px;
  background: transparent;
  border: 0;
  border-radius: 6px;
  box-shadow: none;
  font-size: 13px;
}
.entry :deep(.el-radio-button.is-active .el-radio-button__inner) {
  background: var(--el-bg-color-overlay);
  color: var(--el-color-primary);
  box-shadow: var(--el-box-shadow-lighter);
  font-weight: 600;
}
.capability {
  --preview-gap: 16px;
  --preview-pad: 20px;
  --preview-muted: color-mix(in srgb, var(--el-text-color-regular) 72%, var(--el-text-color-secondary));
  height: 100%;
  display: flex;
  flex-direction: column;
  font-size: 14px;
  line-height: 1.55;
  color: var(--el-text-color-regular);
}
.capability > .el-alert { width: auto; margin: 10px var(--preview-pad); flex: none; }
/* 每个标签独立滚动，切到试跑时输入框不会沿用工具列表的滚动位置。 */
.preview-tabs { flex: 1; min-height: 160px; }
.preview-tabs :deep(.el-tabs__header) {
  flex: none;
  padding: 0 24px;
  margin: 0;
  background: var(--el-drawer-bg-color);
  border-bottom: 1px solid var(--el-border-color-light);
}
.preview-tabs :deep(.el-tabs__nav-wrap::after) { display: none; }
.preview-tabs :deep(.el-tabs__item) { height: 46px; font-size: 15px; gap: 7px; }
.preview-tabs :deep(.el-tabs__item.is-active) { font-weight: 600; }
.preview-tabs :deep(.el-tabs__item .el-icon) { font-size: 17px; }
.preview-tabs :deep(.el-tabs__content) { flex: 1; }
.preview-tabs :deep(.el-tab-pane) { height: 100%; overflow: auto; padding: var(--preview-gap) var(--preview-pad); }
.preview-tabs :deep(.sheet) {
  min-width: 0;
  padding: var(--preview-gap) var(--preview-pad);
  background: var(--el-drawer-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
}
.preview-tabs :deep(.sheet h3) {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.preview-tabs :deep(.sheet h3 .el-icon) { color: var(--el-color-primary); font-size: 18px; }
.preview-tabs :deep(.sheet h3 small) { margin-left: auto; font-weight: 400; }
.change { padding: 14px; display: grid; gap: 7px; background: var(--el-drawer-bg-color); }
.change + .change { border-top: 1px solid var(--el-border-color); }
.change div { display: grid; gap: 12px; grid-template-columns: 46px 1fr; line-height: 1.5; overflow-wrap: anywhere; }
.change small, .save-note { font-size: 13px; color: var(--preview-muted, var(--el-text-color-regular)); }
.proposed { color: var(--el-color-primary); }
.foot { flex-wrap: wrap; gap: 10px; }
.foot .el-button { margin: 0; }
.foot .el-button.is-text { margin-right: auto; padding-inline: 0; }
@media (max-width: 600px) {
  :global(.el-drawer__header.agent-preview-head) { padding: 16px 16px 8px; align-items: flex-start; gap: 12px; }
  :global(.el-drawer__footer.agent-preview-foot) { padding-inline: 16px; }
  .identity { display: grid; grid-template-columns: 40px minmax(0, 1fr); gap: 10px; }
  .identity .avatar { width: 40px; height: 40px; }
  .name h2 { font-size: 17px; }
  .context { font-size: 12px; gap: 6px; }
  .context span + span { padding-left: 6px; }
  .entry { grid-column: 1 / -1; justify-self: start; }
  .entry :deep(.el-radio-button .el-radio-button__inner) { padding: 9px 18px; }
  .capability { --preview-pad: 12px; --preview-gap: 12px; }
  .preview-tabs :deep(.el-tabs__header) { padding-inline: 16px; }
  .preview-tabs :deep(.el-tabs__item) { padding: 0 10px; font-size: 14px; }
  .preview-tabs :deep(.el-tabs__item .el-icon) { display: none; }
  .foot { gap: 6px; }
  .foot .el-button { padding: 8px 10px; }
  .save-note { flex: 100%; text-align: left; }
}
</style>
