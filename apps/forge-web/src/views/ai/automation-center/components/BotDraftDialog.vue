<template>
  <el-dialog v-model="visible" :title="titles[mode]" width="min(640px, 96vw)" align-center append-to-body
    destroy-on-close :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <div v-if="loading" role="status">正在读取草稿…</div>
    <p v-else-if="failed" role="alert">草稿读取失败，请关闭后刷新列表，核对权限和来源。</p>
    <div v-else class="wizard">
      <ol v-if="!view" aria-label="配置步骤">
        <li v-for="(label, index) in steps" :key="label" :aria-current="index === step ? 'step' : undefined"
          :class="{ done: index < step }">
          <span>{{ index + 1 }}</span>{{ label }}
        </li>
      </ol>
      <div ref="body" class="content">
        <el-form v-if="!view" ref="formRef" :model="draft" :rules="rules" label-position="top"
          @input="error = ''" @change="error = ''" @submit.prevent>
          <template v-if="step === 0">
            <el-form-item label="模板名称" prop="name">
              <el-input v-model="draft.name" placeholder="例如，重点流程积压巡检" maxlength="80" show-word-limit />
            </el-form-item>
            <el-form-item label="用途说明">
              <el-input v-model="draft.description" type="textarea" :rows="3" maxlength="300" show-word-limit
                placeholder="选填，说明适合谁用、想解决什么问题" />
            </el-form-item>
            <p class="hint">本租户内有权限的成员可共同维护。请勿填写凭据、外部地址或脚本。</p>
          </template>
          <template v-else-if="step === 1">
            <el-form-item label="只读数据来源" prop="sourceCode">
              <div class="sources">
                <button v-for="item in sources" :key="item.code" type="button" :aria-pressed="item.code === draft.sourceCode"
                  @click="changeSource(item)">
                  <strong>{{ item.name }}</strong><small>{{ item.profile.scope }}</small>
                </button>
              </div>
            </el-form-item>
            <p v-if="profile && sources.length > 1" class="switch-note">切换来源会重置查询范围、阈值和分析要求。</p>
            <el-form-item v-if="profile?.maxRank" label="展示排名" required>
              <div class="inline">
                前 <el-input-number v-model="config.topN" :min="1" :max="profile.maxRank"
                  :precision="0" controls-position="right" aria-label="展示排名" /> 项，最多 {{ profile.maxRank }} 项
              </div>
            </el-form-item>
            <template v-else-if="profile">
              <el-form-item label="抽查列表" required>
                <el-checkbox-group v-model="config.tools">
                  <el-checkbox v-for="item in profile.lists" :key="item.code" :value="item.code">{{ item.label }}</el-checkbox>
                </el-checkbox-group>
              </el-form-item>
              <p class="hint">此处只定义查询范围，不绑定仓库或凭据。实际查询还须匹配同一公开仓库的服务身份授权。</p>
            </template>
          </template>
          <template v-else-if="step === 2">
            <div class="source-note">{{ source?.name }} · {{ range }}</div>
            <el-form-item label="分析要求" prop="rules.focus">
              <el-input v-model="config.focus" type="textarea" :rows="4" maxlength="500" show-word-limit
                placeholder="写明要核对的指标、判断标准及无数据时的处理方式" />
            </el-form-item>
            <template v-if="profile?.maxRank">
              <el-checkbox :model-value="thresholds" @change="toggleThresholds">按每个流程的积压件数标记风险</el-checkbox>
              <div v-if="thresholds" class="levels">
                <label>关注 · 超过 <el-input-number v-model="config.attention" :precision="0" :min="1" :max="999999"
                  controls-position="right" aria-label="关注阈值" /> 件</label>
                <label>严重 · 超过 <el-input-number v-model="config.critical" :precision="0" :min="1" :max="1000000"
                  controls-position="right" aria-label="严重阈值" /> 件</label>
              </div>
            </template>
            <p v-else class="hint">{{ profile?.scope }}</p>
          </template>
          <template v-else>
            <el-form-item label="结果标题">
              <el-input v-model="config.title" :placeholder="draft.name" maxlength="80" show-word-limit />
            </el-form-item>
            <el-form-item label="输出栏目" required>
              <div class="fields">
                <el-checkbox v-model="config.overview">巡检概况</el-checkbox>
                <el-checkbox v-model="config.details">数据明细</el-checkbox>
                <el-checkbox v-model="config.advice">核对建议</el-checkbox>
              </div>
            </el-form-item>
          </template>
        </el-form>
        <section v-if="view || step === 3" class="review">
          <strong>{{ draft.name }}</strong>
          <p v-if="draft.description">{{ draft.description }}</p>
          <dl>
            <dt>数据来源</dt><dd>{{ source?.name }} · {{ range }}</dd>
            <template v-if="thresholds">
              <dt>风险标记</dt><dd>超过 {{ config.attention }} 件关注，超过 {{ config.critical }} 件严重</dd>
            </template>
            <dt>分析要求</dt><dd>{{ config.focus }}</dd>
            <dt>结果标题</dt><dd>{{ config.title.trim() || draft.name }}</dd>
            <dt>输出栏目</dt><dd>{{ output || '请选择栏目' }}</dd>
          </dl>
          <p class="hint">仅保存配置，不查询业务数据、不调用模型、不启动任务。</p>
        </section>
      </div>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">{{ view || failed ? '关闭' : '取消' }}</el-button>
      <template v-if="!loading && !failed && !view">
        <el-button v-if="step > 0" :disabled="saving" @click="go(step - 1)">上一步</el-button>
        <el-button type="primary" :loading="saving" @click="advance">{{ step === 3 ? '保存草稿' : '下一步' }}</el-button>
      </template>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import type { BotTemplate } from '@/api/ai/bot'
import { draftApi, type DraftInput, type DraftSource, type DraftSummary } from '@/api/ai/botTemplateDraft'

/** 每次打开重新挂载。base 只提供内置模板的公开说明，copy 和 edit 通过 row.id 重新加载当前修订。 */
export type DraftMode = 'new' | 'base' | 'copy' | 'edit' | 'view'
const props = defineProps<{ mode: DraftMode; sources: DraftSource[]; row?: DraftSummary; base?: BotTemplate }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const titles = { new: '新建岗位模板', base: '复制内置模板', copy: '复制租户草稿', edit: '编辑模板草稿', view: '模板草稿详情' }
const steps = ['基本信息', '数据来源', '分析规则', '输出配置']
const view = props.mode === 'view'
const step = ref(0)
const body = ref<HTMLElement>()
const formRef = ref<FormInstance>()
const loading = ref(!!props.row)
const failed = ref(false)
const saving = ref(false)
const error = ref('')
const thresholds = ref(false)
const lifetime = new AbortController()
const draft = ref<DraftInput>({
  name: '', description: '', sourceCode: '', revision: 0,
  rules: { topN: null, tools: [], attention: null, critical: null, focus: '', title: '', overview: true, details: true, advice: true }
})
const config = computed(() => draft.value.rules)
const source = computed(() => props.sources.find(s => s.code === draft.value.sourceCode))
const profile = computed(() => source.value?.profile)
const range = computed(() => profile.value?.maxRank ? '前 ' + config.value.topN + ' 项'
  : profile.value?.lists.filter(s => config.value.tools.includes(s.code)).map(s => s.label).join('、'))
const output = computed(() => [config.value.overview && '巡检概况', config.value.details && '数据明细',
  config.value.advice && '核对建议'].filter(Boolean).join('、'))
const rules: FormRules = {
  name: [{ required: true, whitespace: true, message: '请填写模板名称' }],
  sourceCode: [{ required: true, message: '请选择只读数据来源' }],
  'rules.focus': [{ required: true, whitespace: true, message: '请填写分析要求' }]
}

function toggleThresholds(on: unknown) {
  thresholds.value = on === true
  config.value.attention = thresholds.value ? 20 : null
  config.value.critical = thresholds.value ? 50 : null
}
// 来源互斥。切换后清空旧工具、排名与阈值，分析要求改用新来源的提示，避免错误沿用判断条件。
function changeSource(item: DraftSource) {
  if (item.code === draft.value.sourceCode) return
  draft.value.sourceCode = item.code
  config.value.topN = item.profile.maxRank ? Math.min(5, item.profile.maxRank) : null
  config.value.tools = []
  config.value.focus = item.profile.example
  toggleThresholds(false)
  error.value = ''
  formRef.value?.clearValidate('sourceCode')
}
function copyName(name: string) {
  // 与前后端 80 个 UTF-16 单元的上限一致，避开代理对中间的截断点。
  let prefix = ''
  for (const char of name) {
    if (prefix.length + char.length > 76) break
    prefix += char
  }
  return prefix + '（副本）'
}

onMounted(async () => {
  try {
    if (props.row) {
      const item = await draftApi.detail(props.row.id, lifetime.signal)
      if (lifetime.signal.aborted) return
      draft.value = item
      if (!source.value) { failed.value = true; return }
      thresholds.value = item.rules.attention != null
      if (props.mode === 'copy') {
        draft.value.name = copyName(item.name)
        draft.value.revision = 0
      }
    } else if (props.base) {
      const item = props.sources.find(s => s.code === props.base?.code)
      if (!item) { failed.value = true; return }
      changeSource(item)
      draft.value.name = copyName(props.base.name)
      draft.value.description = props.base.description
      config.value.topN = item.profile.maxRank || null
      config.value.tools = item.profile.lists.map(s => s.code)
    } else if (props.sources.length === 1) changeSource(props.sources[0])
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
})
onBeforeUnmount(() => lifetime.abort())

function go(next: number) {
  error.value = ''
  step.value = next
  if (body.value) body.value.scrollTop = 0
}
async function advance() {
  if (saving.value || !formRef.value) return
  const current = step.value
  error.value = ''
  const valid = await formRef.value.validate().catch(() => false)
  // 校验期间点了上一步、连续点击或已经切换租户时，旧步骤不能推进或重复提交。
  if (!valid || current !== step.value || saving.value || lifetime.signal.aborted) return
  const r = config.value
  if (step.value === 1) {
    const limit = profile.value?.maxRank
    if (limit && (!r.topN || r.topN > limit)) error.value = '请设置展示排名'
    else if (!limit && !r.tools.length) error.value = '请至少选择一个列表'
  }
  if (step.value === 2 && thresholds.value && (!r.attention || !r.critical || r.attention >= r.critical)) {
    error.value = '请填写两个阈值，严重阈值须高于关注阈值'
  }
  if (error.value) return
  if (step.value < 3) return go(step.value + 1)
  if (!output.value) { error.value = '请至少选择一个输出栏目'; return }
  saving.value = true
  try {
    // 复制始终发起新增，绝不会向原模板提交更新。
    await draftApi.save(props.mode === 'edit' ? props.row?.id : undefined, draft.value, lifetime.signal)
    if (lifetime.signal.aborted) return
    ElMessage.success('模板草稿已保存')
    visible.value = false
    emit('success')
  } catch (e) {
    if (!lifetime.signal.aborted) error.value = e instanceof Error ? e.message : '保存失败，请核对权限与修订号'
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.wizard { color: var(--el-text-color-regular); }
ol, li, .inline, .levels, .fields { display: flex; align-items: center; }
ol { margin: 0 0 22px; padding: 0; justify-content: space-between; list-style: none; gap: 4px; }
li { gap: 6px; font-size: 14px; color: var(--el-text-color-secondary); }
li span { display: grid; place-items: center; width: 22px; height: 22px; border-radius: 50%; background: var(--el-fill-color); }
li.done, li[aria-current] { color: var(--el-color-primary); }
li[aria-current] { font-weight: 600; }
li[aria-current] span { color: white; background: var(--el-color-primary); }
.content { max-height: 57dvh; overflow-y: auto; padding: 2px 3px; }
.sources { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr)); gap: 10px; width: 100%; }
.sources button { padding: 12px; border: 1px solid var(--el-border-color); border-radius: 7px; cursor: pointer; text-align: left; background: var(--el-bg-color); color: var(--el-text-color-primary); font: inherit; line-height: 1.55; }
.sources button:hover, .sources button[aria-pressed="true"] { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.sources button[aria-pressed="true"] strong { color: var(--el-color-primary); }
small, .hint, .error { display: block; font-size: 13px; line-height: 1.6; margin: 4px 0 0; color: var(--el-text-color-regular); }
.switch-note { margin: -6px 0 12px; font-size: 13px; color: var(--el-text-color-regular); }
.source-note { margin-bottom: 15px; color: var(--el-text-color-secondary); font-size: 13px; }
.error { color: var(--el-color-danger); overflow-wrap: anywhere; }
.inline, .levels, .fields { flex-wrap: wrap; gap: 8px; }
.levels { justify-content: space-between; margin-top: 8px; }
.el-input-number { width: 120px; }
.review { padding: 14px; border-radius: 7px; background: var(--el-fill-color-light); overflow-wrap: anywhere; line-height: 1.6; }
.review p { margin: 5px 0; white-space: pre-wrap; }
dl { display: grid; grid-template-columns: max-content 1fr; gap: 6px 14px; margin: 10px 0; }
dt { color: var(--el-text-color-secondary); }
dd { margin: 0; white-space: pre-wrap; }
@media (max-width: 510px) {
  li { flex-direction: column; font-size: 12px; }
  .fields { gap: 0 10px; }
  .fields .el-checkbox { margin: 0; }
}
</style>
