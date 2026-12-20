<template>
  <el-dialog v-model="visible" title="创建 Agent" class="agent-creation" :width="isMobile ? '95%' : '760px'"
    align-center append-to-body :show-close="!busy" :close-on-click-modal="false" :close-on-press-escape="!busy">
    <div ref="wizard" class="wizard">
      <ol aria-label="创建步骤">
        <li v-for="(label, index) in steps" :key="label" :aria-current="step === index ? 'step' : undefined"
          :class="{ complete: step > index }">
          <span><el-icon v-if="step > index"><Check /></el-icon><template v-else>{{ index + 1 }}</template></span>
          {{ label }}
        </li>
      </ol>
      <el-skeleton v-if="loading || (step === 2 && previewing)" :rows="5" animated />
      <el-empty v-else-if="!templates.length" description="暂时无法加载应用模板">
        <el-button @click="load">重新加载</el-button>
      </el-empty>
      <template v-else-if="step === 0">
        <p class="hint">选择模板后可修改指导和技能。配置全平台共享，工具由各租户单独授权。</p>
        <div class="templates" role="group" aria-label="应用模板">
          <button v-for="item in templates" :key="item.code" type="button" :aria-pressed="selected?.code === item.code"
            @click="choose(item)">
            <span class="title">
              <el-icon class="icon"><component :is="icons[item.code] || EditPen" /></el-icon>
              <strong>{{ item.name }}</strong>
              <el-icon v-if="selected?.code === item.code" class="checked"><CircleCheckFilled /></el-icon>
            </span>
            <span>{{ item.description }}</span>
            <small>{{ item.skills.map(skill => skill.name).join(' · ') || '不预设技能' }}</small>
          </button>
        </div>
      </template>
      <template v-else-if="draft && selected && step === 1">
        <el-form label-position="top" :disabled="busy" @submit.prevent>
          <el-form-item label="Agent 名称" required>
            <el-input v-model="draft.agentName" maxlength="100" show-word-limit placeholder="便于在应用中心识别的名称" />
          </el-form-item>
          <el-form-item label="应用简介">
            <el-input v-model="draft.description" maxlength="500" placeholder="说明适合处理什么任务" />
          </el-form-item>
          <el-form-item label="任务指导" required>
            <el-input v-model="draft.systemPrompt" type="textarea" :rows="4" maxlength="16000" show-word-limit
              placeholder="描述角色、工作步骤和回答要求。请勿填写令牌、个人信息或租户业务数据。" />
          </el-form-item>
          <div class="settings">
            <el-form-item label="决策与总结模型">
              <el-select v-if="canChooseModel" v-model="draft.modelId" clearable filterable
                placeholder="跟随默认文本模型" aria-label="决策与总结模型">
                <el-option v-for="model in models" :key="model.id" :label="model.modelName" :value="model.id" />
              </el-select>
              <span v-else>跟随默认文本模型</span>
            </el-form-item>
            <el-form-item label="最大步数" required>
              <el-input-number v-model="draft.maxSteps" :min="1" :max="50" :precision="0" controls-position="right" />
            </el-form-item>
          </div>
          <el-form-item v-if="selected.skills.length" label="内置技能（可取消）">
            <el-checkbox-group v-model="draft.skillBindings">
              <el-checkbox v-for="skill in selected.skills" :key="skill.ref" :value="skill.ref">
                {{ skill.name }} <small>{{ skill.ref }}</small>
              </el-checkbox>
            </el-checkbox-group>
          </el-form-item>
        </el-form>
        <p class="hint">名称、简介和任务指导全平台共享。请勿填写令牌、个人信息或租户业务数据。</p>
      </template>
      <template v-else-if="view && draft && selected">
        <section class="snapshot" aria-label="启用前预览">
          <strong>{{ view.agentName }}</strong>
          <dl>
            <dt>模型</dt>
            <dd>{{ modelLabel }} · 总结沿用决策模型 · 最多 {{ view.budget.maxSteps }} 步</dd>
            <dt>技能</dt><dd>{{ skillNames || '未绑定' }}</dd>
            <dt>工具</dt>
            <dd>
              全部关闭。<template v-if="selected.tools.length">建议按需授权「{{ selected.tools.map(tool => tool.name).join('、') }}」。</template>
              <template v-else>创建后可在「智能体管理 → 白名单」逐项授权。</template>
            </dd>
          </dl>
          <details>
            <summary>查看所需权限{{ selected.tools.length ? '与授权步骤' : '' }}</summary>
            <p>从应用中心对话需具备应用查询、对话列表、查看、新建和 Agent 查询、运行权限。</p>
            <code>ai:application:query · ai:chat:list · ai:chat:query · ai:chat:create · ai:agent:query · ai:agent:run</code>
            <div v-for="tool in selected.tools" :key="tool.name" class="suggestion">
              <strong>{{ tool.name }}</strong>
              <p>{{ tool.setup }}</p>
              <code>{{ tool.permissions.join(' · ') }}</code>
            </div>
          </details>
        </section>
        <el-alert v-if="view.issues.length" type="warning" :closable="false" :title="view.issues.join('。')" />
        <el-alert v-else-if="!canTrial" type="warning" :closable="false" title="还需 Agent 运行和试跑权限才能试跑并创建。" />
        <AgentTrialPanel v-else :view="view" :disabled="saving" :creation="{ draft, sample: selected.sample }"
          @tested="acceptTrial" @busy="trialBusy = $event" />
        <p v-if="expired" class="error" role="alert">试跑凭证已失效，请重新预览并试跑。</p>
      </template>
      <p v-if="failure" class="error" role="alert">{{ failure }}</p>
    </div>
    <template #footer>
      <div class="actions">
        <el-checkbox v-if="tested" v-model="confirmed" :disabled="busy">已核对结果，确认全局启用</el-checkbox>
        <div class="buttons">
          <el-button v-if="step" :disabled="busy" @click="back">上一步</el-button>
          <el-button v-else @click="visible = false">取消</el-button>
          <el-button v-if="!step" type="primary" :disabled="!selected || loading" @click="step = 1">下一步</el-button>
          <el-button v-else-if="step === 1" type="primary" :disabled="!ready" :loading="previewing" @click="preview">
            预览配置
          </el-button>
          <template v-else>
            <el-button :disabled="busy" :loading="previewing" @click="preview">刷新预览</el-button>
            <el-button type="primary" :loading="saving" :disabled="!confirmed || !tested || busy || !canTrial"
              @click="publish">
              创建并启用
            </el-button>
          </template>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, type Component } from 'vue'
import { Check, CircleCheckFilled, Connection, Document, EditPen, Reading } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { agentCreationApi, type AgentTemplate, type CreatedAgent, type CreationDraft, type TestedAgent } from '@/api/ai/agentCreation'
import type { AgentCapability } from '@/api/ai/agentCapability'
import { modelApi, AI_MODEL_TYPE_TEXT, type ModelConfigResponse } from '@/api/ai/model'
import { hasPermission } from '@/directives/permission'
import { useResponsive } from '@/composables/useResponsive'
import AgentTrialPanel from './AgentTrialPanel.vue'

/** 每次打开新建独立实例。只有创建事务成功才通知调用页，取消或退出不保存草稿。 */
const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [agent: CreatedAgent] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const wizard = ref<HTMLElement>()
const steps = ['选择模板', '配置能力', '试跑启用']
const icons: Record<string, Component> = { meeting: Document, documents: Reading, github: Connection }
const step = ref(0)
const loading = ref(false)
const templates = ref<AgentTemplate[]>([])
const selected = ref<AgentTemplate>()
const draft = ref<CreationDraft>()
const models = ref<Pick<ModelConfigResponse, 'id' | 'modelName'>[]>([])
const view = ref<AgentCapability>()
const tested = ref<TestedAgent>()
const confirmed = ref(false)
const expired = ref(false)
const failure = ref('')
const previewing = ref(false)
const trialBusy = ref(false)
const saving = ref(false)
const busy = computed(() => previewing.value || trialBusy.value || saving.value)
const canChooseModel = computed(() => hasPermission('ai:model:query'))
const canTrial = computed(() => hasPermission('ai:agent:run') && hasPermission('ai:agent:trial'))
const ready = computed(() => !!draft.value?.agentName.trim() && !!draft.value.systemPrompt.trim() && !!draft.value.maxSteps)
const modelLabel = computed(() => {
  const model = view.value?.models.find(item => item.node === 'decision')
  if (!model?.modelName) return '暂无可用模型'
  return model.modelName + (model.binding === 'ID' ? '（指定）' : '（跟随默认）')
})
const skillNames = computed(() => view.value?.skills.map(item =>
  selected.value?.skills.find(skill => skill.ref === item.ref)?.name || item.ref).join('、'))
let active = true
let expiry: ReturnType<typeof setTimeout> | undefined

// 窄屏下各步骤共用弹窗滚动区。切换步骤后先展示新内容顶部的配置或风险说明。
watch(step, () => {
  const body = wizard.value?.parentElement
  if (body) body.scrollTop = 0
}, { flush: 'post' })

async function load() {
  loading.value = true
  try {
    const catalog = await agentCreationApi.templates()
    if (!active) return
    templates.value = catalog
    if (catalog.length) choose(catalog[0])
  } catch {
    templates.value = []
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
  // 只有模型查询权限持有人可选固定模型。向导不保留完整的模型配置或凭据字段。
  if (canChooseModel.value) {
    modelApi.list(AI_MODEL_TYPE_TEXT).then(response => {
      if (active) models.value = response.data.filter(m => m.status === 1).map(({ id, modelName }) => ({ id, modelName }))
    }).catch(() => { models.value = [] })
  }
})
onBeforeUnmount(() => {
  active = false
  clearTimeout(expiry)
})

function choose(item: AgentTemplate) {
  if (selected.value?.code === item.code) return
  selected.value = item
  draft.value = {
    template: item.code, agentName: item.name, description: item.description, systemPrompt: item.systemPrompt,
    modelId: null, maxSteps: item.maxSteps, skillBindings: item.skills.map(skill => skill.ref)
  }
}

// 指令、技能、模型或样例变更后不允许沿用上一次的结果和确认。
function acceptTrial(value?: TestedAgent) {
  clearTimeout(expiry)
  confirmed.value = expired.value = false
  failure.value = ''
  tested.value = value
  if (value) {
    expiry = setTimeout(() => {
      tested.value = undefined
      confirmed.value = false
      expired.value = true
    }, Math.max(0, value.expiresAt * 1000 - Date.now()))
  }
}
watch(canTrial, enabled => {
  if (!enabled) {
    trialBusy.value = false
    acceptTrial()
  }
})

function back() {
  if (busy.value) return
  acceptTrial()
  view.value = undefined
  step.value--
}

async function preview() {
  if (!draft.value || !ready.value || busy.value) return
  previewing.value = true
  acceptTrial()
  view.value = undefined
  try {
    const data = await agentCreationApi.preview(draft.value)
    if (!active) return
    view.value = data
    step.value = 2
  } catch {
    step.value = 1
    failure.value = '预览失败，请核对配置与编辑权限。'
  } finally {
    previewing.value = false
  }
}

async function publish() {
  if (!draft.value || !tested.value || !confirmed.value || !canTrial.value || busy.value) return
  saving.value = true
  try {
    const agent = await agentCreationApi.publish(draft.value, tested.value.receipt)
    if (!active) return
    ElMessage.success('已创建并启用「' + agent.agentName + '」。工具默认关闭。')
    visible.value = false
    emit('success', agent)
  } catch {
    failure.value = '未确认创建成功。请先查看列表，配置变更时重新预览并试跑。'
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
:global(.el-dialog.agent-creation) { display: flex; flex-direction: column; max-height: calc(100dvh - 32px); padding: 0; }
:global(.agent-creation .el-dialog__header) { padding: 16px 44px 14px 20px; border-bottom: 1px solid var(--el-border-color-lighter); }
:global(.agent-creation .el-dialog__body) { padding: 16px 20px; overflow-y: auto; overscroll-behavior: contain; }
:global(.agent-creation .el-dialog__footer) { padding: 12px 20px; border-top: 1px solid var(--el-border-color-lighter); }
.wizard { --preview-gap: 12px; --preview-pad: 14px; --preview-muted: var(--el-text-color-secondary);
  display: grid; gap: 14px; grid-template-columns: minmax(0, 1fr); overflow-wrap: anywhere; }
ol { margin: 0; padding: 0; display: flex; list-style: none; }
li, .title, .actions, .buttons { display: flex; align-items: center; }
li { color: var(--el-text-color-secondary); gap: 6px; font-size: 13px; white-space: nowrap; }
li:not(:last-child) { flex: 1; }
li:not(:last-child)::after { content: ''; flex: 1; height: 1px; background: var(--el-border-color); margin: 0 12px; }
li span { border-radius: 50%; width: 22px; height: 22px; background: var(--el-fill-color); display: grid; place-items: center; }
li.complete, li[aria-current] { color: var(--el-color-primary); }
li.complete span, li[aria-current] span { background: var(--el-color-primary); color: white; }
.templates { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.templates button {
  grid-template-rows: auto 1fr auto;
  cursor: pointer; font: inherit; display: grid; text-align: left; gap: 10px; padding: 16px; color: var(--el-text-color-regular);
  border: 1px solid var(--el-border-color); border-radius: 10px; background: var(--el-bg-color); line-height: 1.55;
}
.templates button:hover, .templates [aria-pressed=true] { border-color: var(--el-color-primary); }
.templates [aria-pressed=true], .icon { background: var(--el-color-primary-light-9); }
.title { gap: 10px; color: var(--el-text-color-primary); font-size: 15px; }
.icon { width: 32px; height: 32px; border-radius: 8px; color: var(--el-color-primary); font-size: 18px; }
.checked { margin-left: auto; color: var(--el-color-primary); font-size: 18px; }
small, .hint, dt, code { color: var(--el-text-color-secondary); font-size: 13px; }
p, dl, dd { margin: 0; }
.settings { display: grid; grid-template-columns: minmax(0, 1fr) 148px; gap: 16px; }
.settings .el-input-number { width: 100%; }
.wizard :deep(.el-form > .el-form-item:last-child) { margin-bottom: 0; }
.wizard :deep(.notice p) { margin-bottom: 0; }
.snapshot { background: var(--el-fill-color-light); border-radius: 8px; padding: 14px; line-height: 1.65; }
dl { display: grid; grid-template-columns: 48px 1fr; gap: 4px; margin: 8px 0; }
summary { color: var(--el-color-primary); cursor: pointer; font-size: 13px; }
details p { margin-top: 6px; }
.suggestion { margin-top: 8px; }
.error { color: var(--el-color-danger); }
.wizard :deep(.sheet) { min-width: 0; padding: 14px; border: 1px solid var(--el-border-color-lighter); border-radius: 8px; }
.wizard :deep(.sheet h3) { display: flex; gap: 6px; align-items: center; margin: 0; font-size: 14px; }
.actions { flex-wrap: wrap; justify-content: flex-end; gap: 6px; }
.actions .el-checkbox { margin-right: auto; }
.buttons { gap: 8px; flex-wrap: wrap; justify-content: flex-end; }
.buttons .el-button { margin: 0; }
@media (max-width: 540px) {
  :global(.agent-creation .el-dialog__body) { padding: 12px; }
  :global(.agent-creation .el-dialog__footer) { padding: 10px 12px; }
  li { gap: 4px; font-size: 12px; }
  li:not(:last-child)::after { margin: 0 4px; }
  .templates, .settings { grid-template-columns: minmax(0, 1fr); }
  .settings { gap: 0; }
  .templates button { padding: 12px; gap: 6px; }
  .buttons .el-button { padding-inline: 10px; }
}
</style>
