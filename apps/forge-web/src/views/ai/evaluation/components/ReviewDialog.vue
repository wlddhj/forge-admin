<template>
  <el-dialog v-model="visible" title="人工复核" width="560px" append-to-body :fullscreen="isMobile" :close-on-click-modal="false">
    <div>样本 {{ item.sampleNo }} · {{ title }} · <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_SIDE" :value="item.side" /></div>
    <details class="question">
      <summary>查看题目与评分依据</summary>
      <SamplePreview :sample="sample" :strategy="strategy" />
    </details>
    <pre>{{ item.output || item.reason }}</pre>
    <div v-if="judgment" class="judge">
      <strong>AI 参考 {{ judgment.score }} 分 · {{ judgment.modelName }}</strong>
      <p>{{ judgment.reason }}</p>
      <span>请独立判断，参考分不影响试点门槛。</span>
    </div>
    <details v-else-if="canRun() && item.outcome !== 'FAILED'" class="judge" @toggle="loadModels">
      <summary>AI 辅助评分（选用）</summary>
      <p>裁判将读取本题、评分依据和当前回答，额外调用一次模型。结果仅供参考，保存后不能重复评分。</p>
      <el-select v-model="modelId" filterable :loading="loading" :disabled="judging" placeholder="选择裁判模型"
        no-data-text="暂无可用文本模型" @change="confirmed = false">
        <el-option v-for="m in models" :key="m.id" :value="m.id" :label="m.name + ' #' + m.id" />
      </el-select>
      <div class="consent">
        <el-checkbox v-model="confirmed" :disabled="judging">允许发送本题及回答给所选模型</el-checkbox>
        <el-button type="primary" plain size="small" :loading="judging"
          :disabled="!modelId || !confirmed || saving" @click="judge">
          请求评分
        </el-button>
      </div>
    </details>
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item label="复核结论" required>
        <el-radio-group v-model="verdict">
          <el-radio v-for="v in verdicts" :key="v.dictValue" :value="v.dictValue">{{ v.dictLabel }}</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="复核意见（提交后保留原判定，不能重复复核）" required>
        <el-input v-model="comment" type="textarea" :rows="3" maxlength="300" show-word-limit />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!verdict || !comment.trim()" @click="save">提交复核</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { evaluationApi, type Options, type ResultRow, type Sample, type Strategy, type Verdict } from '@/api/ai/evaluation'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'

import { canRun } from '../evaluation'
import SamplePreview from './SamplePreview.vue'

defineOptions({ name: 'ReviewDialog' })
const props = defineProps<{ id: string; title: string; item: ResultRow; sample: Sample; strategy?: Strategy }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: []; judged: [] }>()
const judgment = ref(props.item.judgment)
const loading = ref(false)
const judging = ref(false)
const models = ref<Options['models']>([])
const confirmed = ref(false)
const modelId = ref('')
const request = new AbortController()
onBeforeUnmount(() => request.abort())

/** 仅展开辅助评分时加载模型，缺少试跑权限或加载失败均保留人工复核入口。 */
async function loadModels(event: Event) {
  if (!(event.target as HTMLDetailsElement).open || loading.value || models.value.length || !canRun()) return
  loading.value = true
  try {
    models.value = (await evaluationApi.options(request.signal)).models
  } finally {
    loading.value = false
  }
}

/** 只提交所选模型编号。服务端按原题盲评，评分不回填人工结论和意见。 */
async function judge() {
  if (judging.value || saving.value || !confirmed.value || !modelId.value || judgment.value) return
  judging.value = true
  try {
    const result = await evaluationApi.judge(props.id, props.item.id, modelId.value, confirmed.value, request.signal)
    if (request.signal.aborted) return
    judgment.value = result
    emit('judged')
  } finally {
    judging.value = false
  }
}
const { isMobile } = useResponsive()
const { dictData: verdicts } = useDict(DICT_TYPE.AI_EVALUATION_VERDICT)
const verdict = ref<Verdict>()
const comment = ref('')
const saving = ref(false)
async function save() {
  if (!verdict.value || !comment.value.trim() || saving.value) return
  saving.value = true
  try {
    await evaluationApi.review(props.id, props.item.id, verdict.value, comment.value.trim())
    ElMessage.success('已保存复核意见')
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
summary { cursor: pointer; color: var(--el-color-primary); }
.question { margin-top: 8px; }
.judge { margin-bottom: 14px; padding: 12px; background: var(--el-fill-color-light); border-radius: 6px; overflow-wrap: anywhere; }
.judge p { margin: 8px 0; line-height: 1.6; }
.judge span { color: var(--el-text-color-secondary); font-size: 13px; }
.consent { display: flex; flex-wrap: wrap; justify-content: space-between; align-items: center; margin-top: 6px; }
pre { margin: 8px 0 12px; padding: 12px; background: var(--el-fill-color-light); white-space: pre-wrap; overflow-wrap: anywhere; max-height: 36vh; overflow: auto; }
</style>
