<template>
  <el-dialog v-model="visible" :title="templatesOnly ? '岗位模板' : '新建自动化任务'"
    :width="library ? 'min(760px, 95vw)' : 'min(570px, 95vw)'" align-center append-to-body destroy-on-close>
    <section v-if="!templatesOnly && canCreateJob" class="choices">
      <h4>租户定时任务</h4>
      <p>按 Cron 表达式发送指令，不使用个人身份或个人文档。</p>
      <button type="button" class="choice" @click="chooseJob('agent')">
        <el-icon><ChatDotRound /></el-icon>
        <span><strong>指令任务</strong><small>由一个通用 Agent 执行固定指令</small></span>
        <el-icon><ArrowRight /></el-icon>
      </button>
      <button v-if="hasPermission('ai:team:query')" type="button" class="choice" @click="chooseJob('team')">
        <el-icon><UserFilled /></el-icon>
        <span><strong>团队任务</strong><small>由已启用的 Agent 团队协作执行</small></span>
        <el-icon><ArrowRight /></el-icon>
      </button>
    </section>
    <!-- 草稿只出现在管理入口。普通新建任务始终只接收原岗位接口返回的可执行模板。 -->
    <BotTemplateLibrary v-if="library && visible" :templates="templates" :loading="loading" :failed="failed"
      @reload="load" @choose="chooseBot" />
    <section v-else-if="canViewBots && !library" class="choices">
      <h4>BOT 巡检 · 已部署模板</h4>
      <p>{{ hasPermission('ai:bot:edit') ? '选择模板后设置周期、静默时段与每日额度。保存后默认暂停。' : '当前仅可查看模板。' }}</p>
      <p v-if="loading" role="status">正在读取岗位模板…</p>
      <p v-else-if="failed" role="alert">模板加载失败 <el-button link type="primary" @click="load">重新加载</el-button></p>
      <p v-else-if="!templates.length">没有可用模板，请核对岗位权限与部署状态。</p>
      <button v-for="template in templates" v-else :key="template.code" type="button" class="choice"
        :disabled="!hasPermission('ai:bot:edit')" @click="chooseBot(template)">
        <el-icon><AlarmClock /></el-icon>
        <span>
          <strong>{{ template.name }}</strong>
          <small>{{ template.description }}</small>
          <small>{{ template.capabilities.serviceIdentity ? '绑定服务身份' : '按本人权限' }} · {{ template.toolName }}
            · {{ template.capabilities.reportable ? '可审批汇报' : '仅本人查看' }}</small>
        </span>
        <el-icon v-if="hasPermission('ai:bot:edit')"><ArrowRight /></el-icon>
      </button>
    </section>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { AlarmClock, ArrowRight, ChatDotRound, UserFilled } from '@element-plus/icons-vue'
import { botApi, type BotTemplate } from '@/api/ai/bot'
import { hasPermission } from '@/directives/permission'
import BotTemplateLibrary from './BotTemplateLibrary.vue'
import type { BotTemplatePreset } from '../../bot/components/BotFormDialog.vue'

/** 新建入口只选择执行方式。岗位模板入口按独立授权提供草稿管理，只有内置模板可传给岗位表单。 */
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ templatesOnly: boolean; canCreateJob: boolean; canViewBots: boolean }>()
const emit = defineEmits<{ job: [target: 'agent' | 'team']; bot: [preset: BotTemplatePreset] }>()
const library = computed(() => props.templatesOnly && props.canViewBots && hasPermission('ai:bot-template:query'))
const templates = ref<BotTemplate[]>([])
const failed = ref(false)
const loading = ref(false)
let version = 0

async function load() {
  const request = ++version
  templates.value = []
  failed.value = false
  if (!visible.value || !props.canViewBots) return
  loading.value = true
  try {
    const list = await botApi.templates()
    if (request === version) templates.value = list.filter(item => item.capabilities)
  } catch {
    if (request === version) failed.value = true
  } finally {
    if (request === version) loading.value = false
  }
}
function chooseJob(target: 'agent' | 'team') {
  visible.value = false
  emit('job', target)
}
function chooseBot(template: BotTemplate) {
  const preset = { code: template.code, templates: templates.value }
  visible.value = false
  emit('bot', preset)
}
watch([visible, () => props.canViewBots], load, { immediate: true })
onBeforeUnmount(() => { version++ })
</script>

<style scoped>
.choices + .choices { margin-top: 22px; }
h4 { margin: 0; color: var(--el-text-color-primary); }
p, small { display: block; font-size: 13px; line-height: 1.6; color: var(--el-text-color-regular); }
p { margin: 5px 0 10px; }
.choice {
  display: flex; align-items: center; gap: 12px; width: 100%; padding: 12px; margin: 8px 0;
  text-align: left; font: inherit; border: 1px solid var(--el-border-color-lighter); border-radius: 7px;
  background: var(--el-bg-color); color: var(--el-text-color-primary); cursor: pointer;
}
.choice span { flex: 1; min-width: 0; overflow-wrap: anywhere; }
.choice strong { display: block; margin-bottom: 3px; }
.choice .el-icon { color: var(--el-color-primary); font-size: 18px; }
.choice .el-icon:last-child { color: var(--el-text-color-secondary); font-size: 14px; }
.choice:disabled { cursor: default; }
.choice:enabled:hover, .choice:focus-visible { background: var(--el-color-primary-light-9); border-color: var(--el-color-primary-light-5); }
</style>
