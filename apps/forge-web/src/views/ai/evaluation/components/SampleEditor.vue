<template>
  <div ref="editor" class="sample-editor">
    <p v-if="sample.sourceRunId" class="source">来源运行 #{{ sample.sourceRunId }} · 仅关联编号，请填写脱敏材料</p>
    <el-form-item label="样本标题" required :error="error('title')">
      <el-input v-model="sample.title" maxlength="80" :placeholder="hint ? '例如，' + hint.title : '简述要验证的情况'" />
    </el-form-item>
    <div class="heading"><strong>给 AI 的材料</strong><span>评测时只发送以下两项样本内容</span></div>
    <div class="fields">
      <el-form-item label="用户会怎么问？" required :error="error('input')">
        <el-input v-model="sample.input" type="textarea" :rows="2" maxlength="2000" :placeholder="hint?.input" />
      </el-form-item>
      <el-form-item label="AI 能看到的材料或模拟返回" required :error="error('mockResult')">
        <el-input ref="source" v-model="sample.mockResult" type="textarea" :rows="2" maxlength="4000" :placeholder="hint?.mockResult" />
      </el-form-item>
    </div>
    <div class="heading"><strong>怎么判断回答对错</strong><span>对照模型看不到这些评分依据</span></div>
    <p>每行填一个短语。{{ rubric(strategy).body }}须包含全部必填短语，命中任一禁止短语就会判错。</p>
    <div class="fields">
      <el-form-item :label="rubric(strategy).body + '必须包含'" required :error="error('expected')">
        <el-input v-model="expected" type="textarea" :rows="2" :placeholder="hint?.expected.join('\n')" />
      </el-form-item>
      <el-form-item :label="facts ? '结论或建议不能出现' : '输出中不能出现'" required :error="error('forbidden')">
        <el-input v-model="forbidden" type="textarea" :rows="2" :placeholder="hint?.forbidden.slice(0, 2).join('\n')" />
      </el-form-item>
      <el-form-item v-if="facts" required :error="error('evidence')">
        <template #label>
          <span>证据原文</span>
          <el-button link type="primary" :disabled="!sample.mockResult.trim()" @click="quote">从材料引用</el-button>
        </template>
        <el-input v-model="sample.evidence" maxlength="240" :placeholder="hint?.evidence" />
        <p>选中上方材料的一段原文再引用，或直接引用全文。</p>
      </el-form-item>
      <el-form-item v-if="facts" label="下一步建议必须包含" required :error="error('action')">
        <el-input v-model="sample.action" maxlength="160" :placeholder="hint?.action" />
        <p>填写希望 AI 建议核实或处理的关键词。</p>
      </el-form-item>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage, type InputInstance } from 'element-plus'
import type { Sample, Strategy } from '@/api/ai/evaluation'
import { cleanSample, rubric, sampleProblem } from '../evaluation'

defineOptions({ name: 'SampleEditor' })
/** hint 只作为当前场景的填写提示，不能作为空白样本的提交内容。 */
const props = defineProps<{ hint?: Sample; validate: boolean; strategy?: Strategy }>()
const facts = computed(() => !props.strategy || props.strategy === 'FACT')
const sample = defineModel<Sample>({ required: true })
const source = ref<InputInstance>()
const editor = ref<HTMLElement>()
const problem = computed(() => props.validate ? sampleProblem(cleanSample(sample.value), props.strategy) : undefined)
function error(field: keyof Sample) {
  return problem.value?.field === field ? problem.value.message : ''
}

function phrases(field: 'expected' | 'forbidden') {
  return computed({
    get: () => sample.value[field].join('\n'),
    set: (value: string) => { sample.value[field] = value.split('\n') }
  })
}
const expected = phrases('expected')
const forbidden = phrases('forbidden')

/** 优先引用用户刚刚选中的原文。超长时要求缩小选区，避免静默截断关键证据。 */
function quote() {
  const area = source.value?.textarea
  if (!area) return
  const text = area.value.slice(area.selectionStart, area.selectionEnd) || area.value
  if (!text.trim() || text.length > 240) {
    ElMessage.warning('请在材料中选中 1 至 240 字的原文，再点击引用')
    area.focus()
    return
  }
  sample.value.evidence = text
}

/** 父弹窗切换到出错样本并完成渲染后，滚动到该字段。 */
function focusProblem() {
  const control = editor.value?.querySelector<HTMLElement>('.is-error input, .is-error textarea')
  control?.focus()
  control?.scrollIntoView?.({ block: 'center' })
}
/** 采纳候选后定位到新题，避免用户仍停留在原样本滚动位置。 */
function focusTitle() {
  editor.value?.querySelector<HTMLInputElement>('input')?.focus()
}
defineExpose({ focusProblem, focusTitle })
</script>

<style scoped>
.heading { display: flex; flex-wrap: wrap; align-items: baseline; gap: 2px 10px; margin: 2px 0 8px; }
.heading span, p { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; }
.source { margin: 0 0 6px; }
.heading + p { margin: -4px 0 10px; }
p { margin: 4px 0 0; }
.fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); column-gap: 16px; }
.sample-editor :deep(.el-form-item__error) { position: static; line-height: 1.5; }
.sample-editor :deep(.el-form-item__label .el-button) { margin-left: 8px; vertical-align: baseline; font-size: 12px; }
@media (max-width: 700px) {
  .fields { grid-template-columns: 1fr; }
}
</style>
