<template>
  <el-dialog v-model="visible" title="AI 生成样本" width="590px" top="6vh" :fullscreen="isMobile" append-to-body
    :close-on-click-modal="false">
    <el-form v-loading="loading" label-position="top" :disabled="generating" @submit.prevent>
      <el-form-item label="出题 Agent" required>
        <el-select v-model="agentId" :disabled="!!sourceRunId" no-data-text="未找到该场景下可用的业务 Agent">
          <el-option v-for="a in agents" :key="a.id" :value="a.id" :label="a.name" />
        </el-select>
      </el-form-item>
      <el-form-item :label="sourceRunId ? '请补充本次运行的脱敏事实和测试重点' : '希望验证什么情况？'" required>
        <el-input v-model="focus" type="textarea" :rows="3" maxlength="500" show-word-limit
          :placeholder="hint ? '例如，' + hint : '描述日常问题、信息缺失或边界情况'" />
      </el-form-item>
      <p>将使用所选 Agent 的决策模型生成一条合成题，产生一次模型调用。模型会收到公开职责、工具说明、示例、输出要求和测试重点。</p>
      <p v-if="sourceRunId">来源运行 #{{ sourceRunId }} 仅提供固定的回归方向。运行步骤、正文与编号不会发送给模型。</p>
      <el-checkbox v-model="confirmed">已核对测试重点，确认可发送给模型</el-checkbox>
    </el-form>
    <section v-if="candidate" class="result">
      <h4>{{ candidate.title }}</h4>
      <SamplePreview :sample="candidate" :strategy="strategy" />
      <p>请检查事实和评分短语。采用后仍可编辑，保存评测集后生效。</p>
    </section>
    <template #footer>
      <div class="actions">
        <el-button @click="visible = false">取消</el-button>
        <el-button :type="candidate ? 'default' : 'primary'" :loading="generating"
          :disabled="!confirmed || !focus.trim() || !agentId" @click="generate">
          {{ candidate ? '再生成' : '生成候选' }}
        </el-button>
        <el-button v-if="candidate && allowSingle" :disabled="generating" @click="adopt(true)">仅用此题</el-button>
        <el-button v-if="candidate" type="primary" :disabled="generating" @click="adopt(false)">{{ adoptLabel }}</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useResponsive } from '@/composables/useResponsive'
import { evaluationApi, type Options, type Sample, type Strategy } from '@/api/ai/evaluation'
import SamplePreview from './SamplePreview.vue'

defineOptions({ name: 'GenerateSampleDialog' })
/** 来源运行指定 Agent 时不能改选目标。只有明确采用才向父级传递候选，关闭不会触发保存。 */
const props = defineProps<{
  scenario: string; strategy?: Strategy; hint?: string; sourceRunId?: string; sourceAgentId?: string; adoptLabel: string; allowSingle: boolean
}>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [sample: Sample, single: boolean] }>()
const { isMobile } = useResponsive()
const focus = ref('')
const candidate = ref<Sample>()
const confirmed = ref(false)
const loading = ref(true)
const generating = ref(false)
const agentId = ref('')
const agents = ref<Options['agents']>([])
const request = new AbortController()
onBeforeUnmount(() => request.abort())
onMounted(async () => {
  try {
    const options = await evaluationApi.options(request.signal)
    agents.value = options.agents.filter(a => a.scenario === props.scenario && (!props.sourceAgentId || a.id === props.sourceAgentId))
    if (agents.value.length === 1) agentId.value = agents.value[0]!.id
  } finally {
    loading.value = false
  }
})

// 更换目标或改写测试重点需要重新确认，防止采纳上一次回答。
watch([focus, agentId], () => {
  confirmed.value = false
  candidate.value = undefined
})
async function generate() {
  if (!confirmed.value || !agentId.value || !focus.value.trim() || generating.value) return
  generating.value = true
  try {
    const sample = await evaluationApi.generate({
      scenario: props.scenario, agentId: agentId.value, sourceRunId: props.sourceRunId,
      confirmed: confirmed.value, focus: focus.value.trim()
    }, request.signal)
    if (!request.signal.aborted) candidate.value = sample
  } finally {
    generating.value = false
  }
}
function adopt(single: boolean) {
  if (!candidate.value || generating.value) return
  emit('success', candidate.value, single)
  visible.value = false
}
</script>

<style scoped>
p { color: var(--el-text-color-secondary); margin: 4px 0; font-size: 13px; line-height: 1.6; }
.result { overflow-wrap: anywhere; max-height: 34vh; overflow-y: auto; }
h4 { margin: 12px 0 8px; }
.actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: 8px; }
.actions .el-button { margin: 0; }
</style>
