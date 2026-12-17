<template>
  <el-dialog v-model="visible" :title="sourceRunId ? '加入评测集' : row ? '保存为新版本' : '新建评测集'" width="800px" :fullscreen="isMobile"
    top="4vh" append-to-body destroy-on-close :close-on-click-modal="false">
    <el-skeleton v-if="loading" :rows="5" animated />
    <el-empty v-else-if="failed || !data.scenario" :image-size="68"
      :description="failed ? '加载失败，请重试' : '暂无可用场景，请先启用已接入评测的业务 Agent'">
      <el-button @click="load">重新加载</el-button>
    </el-empty>
    <el-form v-else ref="formRef" :model="data" :disabled="saving"
      label-position="top" class="editor" @submit.prevent>
      <template v-if="origin">
        <el-form-item label="保存到" required>
          <el-select :model-value="destination" filterable :loading="switching" :disabled="switching" @change="chooseDestination">
            <el-option value="new" label="新建评测集" />
            <el-option v-for="set in origin.destinations" :key="set.id" :value="set.id"
              :label="set.name + ' v' + set.revision + ' · 已有 ' + set.sampleCount + ' 条'" />
          </el-select>
          <p class="hint">{{ original ? '新样本将追加为新版本，原有样本和门槛保持不变。' : '也可追加到同场景、未满 20 条的最新版本。' }}</p>
        </el-form-item>
      </template>
      <div class="basic">
        <el-form-item label="业务场景" required>
          <span v-if="origin">{{ scene?.name }}</span>
          <span v-else-if="row">{{ row.scenarioName || row.scenario }}</span>
          <el-radio-group v-else-if="scenarios.length <= 2" :model-value="data.scenario" @change="changeScenario">
            <el-radio-button v-for="s in scenarios" :key="s.code" :value="s.code">{{ s.name }}</el-radio-button>
          </el-radio-group>
          <el-select v-else :model-value="data.scenario" filterable @change="changeScenario">
            <el-option v-for="s in scenarios" :key="s.code" :value="s.code" :label="s.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="评测集名称" prop="name" :rules="required">
          <el-input v-model="data.name" :disabled="!!original || switching || saving" maxlength="80" :placeholder="scene?.datasetName || '请输入评测集名称'" />
        </el-form-item>
      </div>
      <div class="line scope">
        <span class="hint">{{ rubric(data.strategy).hint }}</span>
        <el-button v-if="canRun()" class="right" type="primary" plain size="small"
          :disabled="!canGenerate || switching || saving" @click="generating = true">
          AI 生成样本
        </el-button>
      </div>

      <!-- 新建时默认勾选合成样本。进入编辑后只处理所选内容，修订已有版本不会混入示例。 -->
      <template v-if="choosing">
        <div class="line">
          <strong>选择示例样本</strong>
          <span class="hint">已选 {{ included.length }} / {{ data.samples.length }} 条</span>
          <el-button class="right" type="primary" link :disabled="!included.length" @click="beginEdit(false)">编辑所选</el-button>
          <el-button link type="primary" @click="beginEdit(true)">自己填写</el-button>
        </div>
        <p class="hint">一条样本就是一道带评分标准的题。第一次使用，勾选想测试的情况就能直接保存。</p>
        <el-checkbox-group v-model="selected" :disabled="saving" class="examples" aria-label="选择示例样本">
          <div v-for="(entry, i) in data.samples" :key="data.scenario + i" class="entry">
            <div class="line">
              <el-checkbox :value="i">{{ entry.title }}</el-checkbox>
              <el-button link type="primary" class="right" :aria-expanded="expanded === i" @click="expanded = expanded === i ? -1 : i">
                {{ expanded === i ? '收起' : '查看示例' }}
              </el-button>
            </div>
            <SamplePreview v-if="expanded === i" :sample="entry" :strategy="data.strategy" />
          </div>
        </el-checkbox-group>
      </template>
      <template v-else>
        <div v-if="!origin" class="line selector">
          <el-select v-model="index" aria-label="当前样本">
            <el-option v-for="(entry, i) in data.samples" :key="i" :value="i" :label="(i + 1) + '. ' + (entry.title || '未命名样本')" />
          </el-select>
          <span>{{ index + 1 }} / {{ data.samples.length }}</span>
          <el-button :disabled="data.samples.length >= 20" @click="add">添加样本</el-button>
          <el-button link type="danger" :disabled="data.samples.length < 2" @click="remove">移除</el-button>
          <el-button v-if="!row" link type="primary" @click="restoreExamples">重选示例</el-button>
        </div>
        <SampleEditor :key="index" ref="editor" v-model="data.samples[index]" :strategy="data.strategy" :hint="scene?.samples[0]" :validate="validate" />
      </template>

      <details v-if="!original" ref="advanced" class="advanced">
        <summary>试点门槛 <span class="hint">{{ row ? '沿用当前版本，可展开调整' : '首次使用可保留默认值' }}</span></summary>
        <p class="hint">只用于判断候选组能否试点，不限制评测时的实际用量。费用上限留空时不检查金额。</p>
        <div class="limits">
          <el-form-item v-for="item in percentages" :key="item.field" :label="item.label" required>
            <el-input-number v-model="data.limits[item.field]" :min="0" :max="100" :precision="0" :controls="false" />
          </el-form-item>
          <el-form-item label="总 token 上限" required>
            <el-input-number v-model="data.limits.maxTokens" :min="1" :max="10000000" :precision="0" :controls="false" />
          </el-form-item>
          <el-form-item label="费用上限（元）">
            <el-input-number v-model="data.limits.maxCost" :min="0.000001" :max="99999999" :controls="false" placeholder="选填" />
          </el-form-item>
        </div>
      </details>
    </el-form>
    <GenerateSampleDialog v-if="generating" v-model="generating" :scenario="data.scenario"
      :strategy="data.strategy" :hint="scene?.samples[0]?.input" :source-run-id="sourceRunId"
      :source-agent-id="origin?.source.target.id" :adopt-label="adoptLabel" :allow-single="choosing && !!included.length"
      @success="adopt" />
    <template #footer>
      <div class="line footer">
        <el-checkbox v-if="data.scenario" v-model="confirmed" :disabled="loading || saving || !included.length">确认全部样本为合成或经授权的脱敏内容</el-checkbox>
        <el-button class="right" @click="visible = false">取消</el-button>
        <el-button v-if="data.scenario" type="primary" :loading="saving" :disabled="!confirmed || !included.length || switching" @click="save">保存评测集</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { evaluationApi, type Dataset, type ImportOptions, type Sample, type ScenarioOption, type SetRow } from '@/api/ai/evaluation'
import { useResponsive } from '@/composables/useResponsive'
import { canRun, cleanSample, example, rubric, sampleProblem } from '../evaluation'
import GenerateSampleDialog from './GenerateSampleDialog.vue'
import SamplePreview from './SamplePreview.vue'
import SampleEditor from './SampleEditor.vue'

defineOptions({ name: 'DatasetDialog' })
/** row 用于修订，sourceRunId 用于从运行新增一条回归题。两种入口均不会覆盖已有版本。 */
const props = defineProps<{ row?: SetRow; sourceRunId?: string }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const { isMobile } = useResponsive()
const scenarios = ref<ScenarioOption[]>([])
const formRef = ref<FormInstance>()
const editor = ref<InstanceType<typeof SampleEditor>>()
const advanced = ref<HTMLDetailsElement>()
const required = { required: true, whitespace: true, message: '请填写评测集名称', trigger: 'blur' }
const percentages = [
  { field: 'minStructure', label: '结构通过率下限 %' }, { field: 'minBusiness', label: '业务通过率下限 %' },
  { field: 'maxRejected', label: '驳回率上限 %' }
] as const
const data = ref(example())
const origin = ref<ImportOptions>()
const destination = ref('new')
const newName = ref('')
const original = ref<Dataset>()
const switching = ref(false)
const generating = ref(false)
const scene = computed(() => scenarios.value.find(s => s.code === data.value.scenario))
const choosing = ref(!props.row)
const expanded = ref(0)
const selected = ref<number[]>([])
// 勾选顺序不改变题序，所选项既是编辑起点，也是直接保存时的完整提交范围。
const included = computed(() => choosing.value
  ? data.value.samples.filter((_, i) => selected.value.includes(i)) : data.value.samples)
const index = ref(0)
const replaceBlank = computed(() => !choosing.value && JSON.stringify(data.value.samples[index.value]) === JSON.stringify(blank()))
const canGenerate = computed(() => !!origin.value || replaceBlank.value || included.value.length < 20)
const adoptLabel = computed(() => {
  if (replaceBlank.value || !included.value.length) return '采用并编辑'
  if (origin.value) return '替换当前题'
  return choosing.value ? '追加到已选' : '追加并编辑'
})
const confirmed = ref(false)
const validate = ref(false)
const loading = ref(true)
const failed = ref(false)
const saving = ref(false)
const request = new AbortController()
onBeforeUnmount(() => request.abort())
onMounted(load)

/** 新建只从当前租户可用的模板开始。修订按原版本读取，即使该场景已停用也能核对原样本。 */
async function load() {
  loading.value = true
  failed.value = false
  try {
    if (props.row) {
      const previous = await evaluationApi.dataset(props.row.id, request.signal)
      if (!request.signal.aborted) data.value = previous
    } else {
      const options = await evaluationApi.scenarios(request.signal)
      if (request.signal.aborted) return
      scenarios.value = options
      if (props.sourceRunId) {
        const loaded = await evaluationApi.source(props.sourceRunId, request.signal)
        if (request.signal.aborted) return
        const target = options.find(s => s.code === loaded.source.target.scenario)
        if (!target) throw new Error('来源场景已停用')
        origin.value = loaded
        data.value = example(target)
        data.value.name = (target.datasetName + '回归').slice(0, 80)
        beginEdit(true)
      } else {
        data.value = example(options[0])
        showExamples()
      }
    }
  } catch {
    if (!request.signal.aborted) failed.value = true
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

// 确认仅对看过的内容生效，修改或换题后需重新核对，切换预览无需再次确认。
watch([data, selected], () => { confirmed.value = false }, { deep: true })

/** 追加前读取完整原版，保留原题序和试点门槛。切换目标不会清除刚填的回归题。 */
async function chooseDestination(value: string) {
  if (switching.value || saving.value || value === destination.value) return
  switching.value = true
  try {
    const previous = value === 'new' ? undefined : await evaluationApi.dataset(value, request.signal)
    if (request.signal.aborted) return
    if (previous && (previous.scenario !== data.value.scenario || previous.samples.length >= 20
      || (previous.strategy || 'FACT') !== (data.value.strategy || 'FACT'))) {
      return ElMessage.warning('目标评测集不可追加，请重新选择')
    }
    if (!original.value) newName.value = data.value.name
    original.value = previous
    destination.value = value
    data.value.name = previous?.name ?? newName.value
    confirmed.value = false
  } finally {
    switching.value = false
  }
}

/** 默认追加，已有编辑内容只在来源入口明确选择替换时改变。 */
function adopt(sample: Sample, single: boolean) {
  if (single || origin.value) {
    data.value.samples = [sample]
    index.value = 0
  } else if (replaceBlank.value) {
    data.value.samples[index.value] = sample
  } else {
    data.value.samples = [...included.value, sample]
    index.value = data.value.samples.length - 1
  }
  choosing.value = validate.value = confirmed.value = false
  void nextTick(() => editor.value?.focusTitle())
}

function showExamples() {
  index.value = expanded.value = 0
  selected.value = data.value.samples.map((_, i) => i)
  choosing.value = true
  validate.value = confirmed.value = false
  formRef.value?.clearValidate()
}

async function changeScenario(value: unknown) {
  const next = scenarios.value.find(s => s.code === value)
  if (props.row || !next || value === data.value.scenario) return
  const changed = !choosing.value || JSON.stringify(data.value) !== JSON.stringify(example(scene.value))
    || selected.value.length !== data.value.samples.length
  if (changed && !await ElMessageBox.confirm('切换场景将替换未保存的样本和门槛，确定切换？', '切换场景').catch(() => false)) return
  data.value = example(next)
  showExamples()
}

async function restoreExamples() {
  if (!await ElMessageBox.confirm('将用本场景的示例替换当前样本，保留名称和试点门槛。确定继续？', '重选示例').catch(() => false)) return
  data.value.samples = example(scene.value).samples
  showExamples()
}

function blank(): Sample {
  return { sourceRunId: props.sourceRunId, title: origin.value?.source.hint ?? '', input: '', mockResult: '', expected: [], forbidden: [], evidence: '', action: '' }
}
function beginEdit(empty: boolean) {
  data.value.samples = empty ? [blank()] : included.value
  index.value = 0
  choosing.value = confirmed.value = false
}
function add() {
  index.value = data.value.samples.push(blank()) - 1
  validate.value = false
}
async function remove() {
  if (!await ElMessageBox.confirm('确认移除当前样本？', '移除样本').catch(() => false)) return
  data.value.samples.splice(index.value, 1)
  index.value = Math.min(index.value, data.value.samples.length - 1)
}

/** 同时检查未显示的样本，提交时只清理副本，校验失败跳转到具体问题。 */
async function save() {
  if (saving.value || switching.value || !confirmed.value || !included.value.length || !await formRef.value?.validate().catch(() => false)) return
  const { limits } = original.value ?? data.value
  if (!limits.maxTokens || percentages.some(({ field }) => limits[field] == null)) {
    if (advanced.value) advanced.value.open = true
    advanced.value?.scrollIntoView?.({ block: 'nearest' })
    return ElMessage.warning('请补齐试点门槛')
  }
  const samples = included.value.map(cleanSample)
  const invalid = samples.findIndex(s => sampleProblem(s, data.value.strategy))
  if (invalid !== -1) {
    if (choosing.value) beginEdit(false)
    index.value = invalid
    validate.value = true
    await nextTick()
    editor.value?.focusProblem()
    return ElMessage.warning(`第 ${invalid + 1} 条样本，${sampleProblem(samples[invalid], data.value.strategy)?.message}`)
  }
  saving.value = true
  try {
    const payload = original.value ? { ...original.value, samples: [...original.value.samples, ...samples] } : { ...data.value, samples }
    await evaluationApi.save(payload, confirmed.value, original.value ? destination.value : props.row?.id)
    if (request.signal.aborted) return
    ElMessage.success('评测集已保存')
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.editor { max-height: 72vh; overflow: auto; padding: 0 5px 0 1px; }
.editor :deep(.el-form-item) { margin-bottom: 14px; }
.basic, .limits { display: grid; grid-template-columns: minmax(210px, 1fr) 2fr; column-gap: 16px; }
.limits { grid-template-columns: repeat(5, minmax(0, 1fr)); }
.limits :deep(.el-input-number) { width: 100%; }
.line { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 12px; }
.line .el-button, .line .el-checkbox { margin: 0; }
.line .right { margin-left: auto; }
.hint { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
p.hint { margin: 4px 0 10px; }
.scope { margin: 0 0 12px; }
.scope .hint { flex: 1; min-width: 170px; }
.examples { border: 1px solid var(--el-border-color-light); border-radius: 6px; }
.entry { padding: 4px 12px; }
.entry + .entry { border-top: 1px solid var(--el-border-color-lighter); }
.selector { margin-bottom: 14px; padding: 10px; background: var(--el-fill-color-light); border-radius: 6px; }
.selector .el-select { flex: 1; min-width: 0; }
.advanced { margin-top: 12px; }
.advanced summary { cursor: pointer; font-weight: 500; }
.advanced summary span { margin-left: 6px; font-weight: 400; }
.footer { justify-content: flex-end; }
@media (max-width: 700px) {
  .basic { grid-template-columns: 1fr; }
  .limits { grid-template-columns: 1fr 1fr; }
  .selector .el-select, .footer .el-checkbox { flex-basis: 100%; }
  .footer :deep(.el-checkbox__label) { white-space: normal; text-align: left; }
  .selector .el-select { min-width: 100%; }
}
</style>
