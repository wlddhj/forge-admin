<template>
  <el-dialog v-model="visible" :title="row ? '保存为新版本' : '新建评测集'" width="820px" :fullscreen="isMobile"
    top="4vh" append-to-body destroy-on-close :close-on-click-modal="false">
    <el-form ref="formRef" v-loading="loading" :model="data" label-position="top" class="editor" @submit.prevent>
      <div class="pair">
        <el-form-item label="评测集名称" prop="name" :rules="required">
          <el-input v-model="data.name" maxlength="80" />
        </el-form-item>
        <el-form-item label="业务场景" required>
          <el-select :model-value="data.scenario" :disabled="!!row" @change="changeScenario">
            <el-option v-for="s in scenarios" :key="s.dictValue" :label="s.dictLabel" :value="s.dictValue" />
          </el-select>
        </el-form-item>
      </div>
      <div class="selector">
        <el-select v-model="index" aria-label="当前样本">
          <el-option v-for="(entry, i) in data.samples" :key="i" :value="i" :label="(i + 1) + '. ' + (entry.title || '未命名样本')" />
        </el-select>
        <span>{{ index + 1 }} / {{ data.samples.length }}</span>
        <el-button :disabled="data.samples.length >= 20" @click="add">添加样本</el-button>
        <el-button link type="danger" :disabled="data.samples.length < 2" @click="remove">移除</el-button>
      </div>
      <div v-if="sample" :key="index">
        <el-form-item label="样本标题" required><el-input v-model="sample.title" maxlength="80" /></el-form-item>
        <div class="pair">
          <el-form-item label="输入问题" required>
            <el-input v-model="sample.input" type="textarea" :rows="2" maxlength="2000" />
          </el-form-item>
          <el-form-item label="模拟工具返回" required>
            <el-input v-model="sample.mockResult" type="textarea" :rows="2" maxlength="4000" />
          </el-form-item>
          <el-form-item label="预期事实（每行一条）" required>
            <el-input v-model="expected" type="textarea" :rows="2" placeholder="结论必须包含全部短语" />
          </el-form-item>
          <el-form-item label="禁止结论（每行一条）" required>
            <el-input v-model="forbidden" type="textarea" :rows="2" placeholder="结论或建议命中任意一条即为事实错误" />
          </el-form-item>
          <el-form-item label="证据片段" required>
            <el-input v-model="sample.evidence" maxlength="240" placeholder="从模拟返回中逐字摘录" />
          </el-form-item>
          <el-form-item label="下一步应包含" required>
            <el-input v-model="sample.action" maxlength="160" placeholder="建议短语" />
          </el-form-item>
        </div>
      </div>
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
      <div class="tip">以上为候选组试点门槛。事实和建议按短语匹配，证据须能在模拟返回中找到。评分依据不会发送给模型。</div>
      <el-checkbox v-model="confirmed">确认全部样本为合成或经授权的脱敏内容</el-checkbox>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="loading || !confirmed" @click="save">保存评测集</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox, type FormInstance } from 'element-plus'
import { evaluationApi, type Scenario, type SetRow } from '@/api/ai/evaluation'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { example } from '../evaluation'

defineOptions({ name: 'DatasetDialog' })
const props = defineProps<{ row?: SetRow }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const { isMobile } = useResponsive()
const { dictData: scenarios } = useDict(DICT_TYPE.AI_EVALUATION_SCENARIO)
const formRef = ref<FormInstance>()
const required = { required: true, whitespace: true, message: '请填写评测集名称', trigger: 'blur' }
const percentages = [
  { field: 'minStructure', label: '结构通过 ≥ %' }, { field: 'minBusiness', label: '业务通过 ≥ %' },
  { field: 'maxRejected', label: '人工驳回 ≤ %' }
] as const
const data = ref(example(props.row?.scenario ?? 'WORKFLOW'))
const confirmed = ref(false)
const index = ref(0)
const sample = computed(() => data.value.samples[index.value]!)
const loading = ref(!!props.row)
const saving = ref(false)
const request = new AbortController()
onBeforeUnmount(() => request.abort())
onMounted(async () => {
  if (!props.row) return
  try {
    const previous = await evaluationApi.dataset(props.row.id, request.signal)
    if (!request.signal.aborted) data.value = previous
  } catch {
    visible.value = false
  } finally {
    loading.value = false
  }
})

function phrases(field: 'expected' | 'forbidden') {
  return computed({
    get: () => sample.value[field].join('\n'),
    set: (value: string) => { sample.value[field] = value.split('\n') }
  })
}
const expected = phrases('expected')
const forbidden = phrases('forbidden')

async function changeScenario(value: Scenario) {
  if (props.row || value === data.value.scenario) return
  const changed = JSON.stringify(data.value) !== JSON.stringify(example(data.value.scenario))
  if (changed && !await ElMessageBox.confirm('切换场景将替换未保存的样本和门槛，确定切换？', '切换场景').catch(() => false)) return
  index.value = 0
  data.value = example(value)
  confirmed.value = false
}
function add() {
  index.value = data.value.samples.push({ title: '', input: '', mockResult: '', expected: [], forbidden: [], evidence: '', action: '' }) - 1
  confirmed.value = false
}
async function remove() {
  if (!await ElMessageBox.confirm('确认移除当前样本？', '移除样本').catch(() => false)) return
  data.value.samples.splice(index.value, 1)
  index.value = Math.min(index.value, data.value.samples.length - 1)
  confirmed.value = false
}

/** 同时校验未显示的样本，出错时定位到对应项。只在提交副本上清理空白行。 */
async function save() {
  if (saving.value || !confirmed.value || !await formRef.value?.validate().catch(() => false)) return
  const { limits } = data.value
  if (!limits.maxTokens || percentages.some(({ field }) => limits[field] == null)) return ElMessage.warning('请补齐试点门槛')
  const clean = (list: string[]) => list.map(v => v.trim()).filter(Boolean)
  const samples = data.value.samples.map(s => ({ ...s, expected: clean(s.expected), forbidden: clean(s.forbidden) }))
  const invalid = samples.findIndex(s => ![s.title, s.input, s.action, s.evidence, s.mockResult].every(t => t.trim())
    || !s.mockResult.includes(s.evidence) || [s.expected, s.forbidden].some(list => !list.length || list.length > 10 || list.some(v => v.length > 160)))
  if (invalid !== -1) {
    index.value = invalid
    return ElMessage.warning(`请核对第 ${invalid + 1} 个样本，证据须摘自原文，每组短语 1 至 10 条，每条不超过 160 字`)
  }
  saving.value = true
  try {
    await evaluationApi.save({ ...data.value, samples }, confirmed.value, props.row?.id)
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
.editor :deep(.el-form-item) { margin-bottom: 13px; }
.pair, .limits { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 14px; }
.limits { grid-template-columns: repeat(5, minmax(0, 1fr)); }
.limits :deep(.el-input-number) { width: 100%; }
.selector { display: flex; gap: 10px; align-items: center; margin: 4px 0 14px; padding: 10px; background: var(--el-fill-color-light); border-radius: 6px; }
.selector .el-select { flex: 1; min-width: 0; }
.selector .el-button { margin: 0; }
.tip, .selector span { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; }
@media (max-width: 700px) {
  .pair { grid-template-columns: 1fr; }
  .limits { grid-template-columns: 1fr 1fr; }
  .selector { flex-wrap: wrap; }
  .selector .el-select { flex-basis: 100%; }
}
</style>
