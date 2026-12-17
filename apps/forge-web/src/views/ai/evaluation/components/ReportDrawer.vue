<template>
  <el-drawer v-model="visible" :title="'评测报告 #' + id" :size="isMobile ? '100%' : 'min(1100px, 94vw)'"
    append-to-body destroy-on-close>
    <div v-loading="loading" class="report">
      <template v-if="report">
        <div class="line">
          <strong>{{ report.batch.name }} v{{ report.batch.revision }}</strong>
          <span>{{ report.batch.scenarioName || report.batch.scenario }}</span>
          <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_FACTOR" :value="report.batch.factor" />
          <dict-value v-if="report.batch.state !== 'ARCHIVED'" :dict-type="DICT_TYPE.AI_TASK_STATE" :value="report.batch.state" />
          <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_PILOT" :value="report.batch.pilotState" />
          <span class="hint">任务 #{{ report.batch.taskId }} · {{ formatDateTime(report.batch.createdAt, true) }}</span>
          <span v-if="report.batch.originId" class="hint">重跑自 #{{ report.batch.originId }}</span>
        </div>
        <div v-if="active(report.batch)" class="line progress">
          <el-progress :percentage="Math.floor(report.batch.completed * 50 / report.batch.sampleCount)" />
          {{ report.batch.completed }} / {{ report.batch.sampleCount * 2 }} 次调用
        </div>
        <template v-if="report.rollout">
          <PilotMetrics :report="report" :rollout="report.rollout" />
          <strong>离线评测结果</strong>
        </template>
        <ReportMetrics :report="report" />
        <section v-if="limits" class="gate">
          <strong>试点条件</strong> 结构 ≥ {{ limits.minStructure }}% · 业务 ≥ {{ limits.minBusiness }}% · 人工驳回 ≤ {{ limits.maxRejected }}%
          · 总 token ≤ {{ limits.maxTokens }} <span v-if="limits.maxCost">· 费用 ≤ ¥{{ limits.maxCost }}</span>
          <div v-if="report.batch.pilotState === 'NONE'" :class="report.blockers.length ? 'hint' : 'passed'">
            {{ report.blockers.length ? report.blockers.join('，') : '候选已通过门槛，可由有权限的人员确认试点。' }}
          </div>
        </section>
        <div class="line filters">
          <strong>逐项对比</strong>
          <el-radio-group v-model="filter" size="small" aria-label="结果筛选">
            <el-radio-button v-for="f in filters" :key="f.value" :value="f.value">{{ f.label }} {{ f.count }}</el-radio-button>
          </el-radio-group>
        </div>
        <el-empty v-if="!shown.length" description="没有符合条件的样本" :image-size="64" />
        <article v-for="pair in shown" :key="pair.number">
          <div class="line">
            <strong>{{ pair.number }}. {{ pair.sample.title }}</strong>
            <el-tag v-if="regressed(pair)" size="small" type="danger">退化</el-tag>
          </div>
          <details>
            <summary>{{ pair.sample.input }}</summary>
            <p v-if="pair.sample.sourceRunId">来源运行 #{{ pair.sample.sourceRunId }}</p>
            <SamplePreview :sample="pair.sample" :strategy="report.dataset.strategy" />
          </details>
          <div class="columns">
            <section v-for="side in sides" :key="side" class="answer">
              <div class="line">
                <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_SIDE" :value="side === 'base' ? 'BASE' : 'CANDIDATE'" />
                <dict-value v-if="pair[side]" :dict-type="DICT_TYPE.AI_EVALUATION_OUTCOME" :value="pair[side]?.outcome" />
                <template v-if="pair[side]">
                  <span class="hint">{{ pair[side]?.durationMs }} ms · {{ usage(pair[side]) }}</span>
                  <el-button v-if="!pair[side]?.verdict && hasPermission('ai:evaluation:review')" type="primary" link
                    @click="review(pair[side], pair.sample.title)">
复核
</el-button>
                </template>
              </div>
              <template v-if="pair[side]">
                <AnswerComparison :strategy="report.dataset.strategy" :answer="pair[side]!" :reference="pair[side === 'base' ? 'candidate' : 'base']" />
                <div :class="pair[side]?.outcome === 'PASS' ? 'hint' : 'bad'">{{ pair[side]?.reason }}</div>
                <div v-if="pair[side]?.judgment" class="review">
                  <strong>AI 参考 {{ pair[side]!.judgment!.score }} 分</strong>
                  <span class="hint"> · {{ pair[side]!.judgment!.modelName }} · {{ formatDateTime(pair[side]!.judgment!.judgedAt, true) }}</span>
                  <div>{{ pair[side]!.judgment!.reason }}</div>
                </div>
                <div v-if="pair[side]?.verdict" class="review">
                  <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_VERDICT" :value="pair[side]?.verdict" />
                  {{ pair[side]?.comment }} <span class="hint">{{ formatDateTime(pair[side]?.reviewedAt, true) }}</span>
                </div>
              </template>
              <p v-else class="hint">{{ active(report.batch) ? '等待结果' : '未执行' }}</p>
            </section>
          </div>
        </article>
      </template>
      <el-empty v-else-if="!loading" description="报告不可用，请检查访问权限或重试" />
    </div>
    <template #footer>
      <div class="line footer">
        <el-button :loading="loading" @click="load()">刷新</el-button>
        <template v-if="report">
          <el-button v-if="hasPermission('ai:evaluation:export')" :loading="exporting" @click="download">导出 JSON</el-button>
          <el-button v-if="canRun() && !active(report.batch)" :loading="rerunning" @click="rerun">按原配置重跑</el-button>
          <template v-if="canPilot">
            <el-button v-if="report.batch.pilotState === 'NONE'" type="primary" :disabled="!!report.blockers.length"
              @click="decide('pilot')">
              试点
            </el-button>
            <template v-else-if="report.batch.pilotState === 'ACTIVE'">
              <el-button type="danger" plain @click="decide('rollback')">回退试点</el-button>
              <el-button v-if="canRelease" type="primary" :disabled="report.rollout?.releaseBlockers.length !== 0"
                @click="decide('release')">
                正式发布
              </el-button>
            </template>
            <el-button v-else-if="canRelease && report.batch.pilotState === 'RELEASED'" type="danger" plain
              @click="decide('withdraw')">
              撤回发布
            </el-button>
          </template>
        </template>
      </div>
    </template>
    <ReviewDialog v-if="reviewing && item && report" :id="id" v-model="reviewing" :item="item" :title="title"
      :sample="report.dataset.samples[item.sampleNo - 1]!" :strategy="report.dataset.strategy" @judged="load()" @success="updated" />
    <PilotDialog v-if="piloting && report" v-model="piloting" :report="report" :action="action" @success="updated" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { evaluationApi, type PilotAction, type Report, type ResultRow, type Ticket } from '@/api/ai/evaluation'
import { useResponsive } from '@/composables/useResponsive'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { isPlatformAdmin } from '@/utils/adminIdentity'
import { formatDateTime } from '@/utils/dateFormat'
import { active, canRun, pairs, regressed, type Pair } from '../evaluation'
import SamplePreview from './SamplePreview.vue'
import AnswerComparison from './AnswerComparison.vue'
import ReportMetrics from './ReportMetrics.vue'
import ReviewDialog from './ReviewDialog.vue'
import PilotMetrics from './PilotMetrics.vue'
import PilotDialog from './PilotDialog.vue'

defineOptions({ name: 'ReportDrawer' })
const props = defineProps<{ id: string }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: []; rerun: [ticket: Ticket] }>()
const { isMobile } = useResponsive()
const { enabled } = useTenantConfig()
const user = useUserStore()
const sides = ['base', 'candidate'] as const
const report = shallowRef<Report>()
const loading = ref(false)
const rerunning = ref(false)
const exporting = ref(false)
const reviewing = ref(false)
const piloting = ref(false)
const action = ref<PilotAction>('pilot')
const title = ref('')
const item = shallowRef<ResultRow>()
const limits = computed(() => report.value?.dataset.limits)
const canPilot = computed(() => hasPermission('ai:evaluation:publish') && hasPermission('ai:agent:query')
  && (report.value?.batch.factor === 'SKILL'
    ? hasPermission('ai:tenant-skill:bind') && hasPermission('ai:tenant-skill:query')
    : hasPermission('ai:agent:config') && (!enabled.value || isPlatformAdmin(user.userInfo))))
// 正式发布和撤回需要独立授权，原试点权限只能开始或回退试点。
const canRelease = computed(() => canPilot.value && hasPermission('ai:evaluation:release'))
const filter = ref('all')
const all = computed(() => report.value ? pairs(report.value) : [])
const tests: Record<string, (pair: Pair) => boolean> = {
  all: () => true,
  worse: regressed,
  failed: p => sides.some(side => p[side]?.outcome === 'FAILED'),
  pending: p => sides.some(side => !!p[side] && !p[side]?.verdict)
}
const filters = computed(() => [
  { value: 'all', label: '全部' }, { value: 'worse', label: '退化' },
  { value: 'failed', label: '调用失败' }, { value: 'pending', label: '待复核' }
].map(f => ({ ...f, count: all.value.filter(tests[f.value]!).length })))
const shown = computed(() => all.value.filter(tests[filter.value]!))
const lifetime = new AbortController()
let pending: AbortController | undefined
let timer: ReturnType<typeof setTimeout> | undefined

/** 只在运行期间轮询当前批次。响应失效或权限被收回时清空已有正文。 */
async function load(background = false) {
  clearTimeout(timer)
  pending?.abort()
  const request = new AbortController()
  pending = request
  loading.value = !background
  try {
    const value = await evaluationApi.report(props.id, request.signal)
    if (request.signal.aborted) return
    report.value = value
    if (active(value.batch)) timer = setTimeout(() => void load(true), 3500)
  } catch {
    if (!request.signal.aborted) {
      report.value = undefined
      reviewing.value = piloting.value = false
    }
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}
onMounted(() => void load())
onBeforeUnmount(() => {
  lifetime.abort()
  pending?.abort()
  clearTimeout(timer)
})

function usage(row?: ResultRow) {
  return row?.inputTokens == null || row.outputTokens == null ? '用量未知' : (row.inputTokens + row.outputTokens) + ' token'
}
function review(row: ResultRow | undefined, name: string) {
  if (!row) return
  item.value = row
  title.value = name
  reviewing.value = true
}
function decide(next: PilotAction) {
  action.value = next
  piloting.value = true
}
function updated() {
  emit('success')
  void load()
}
async function rerun() {
  if (!await ElMessageBox.confirm('按本次样本和配置重新调用两组模型并生成新报告，确认继续？', '按原配置重跑').catch(() => false)
    || lifetime.signal.aborted) return
  rerunning.value = true
  try {
    const ticket = await evaluationApi.rerun(props.id)
    if (lifetime.signal.aborted) return
    ElMessage.success('已提交新批次')
    emit('rerun', ticket)
  } finally {
    rerunning.value = false
  }
}

/** 仅下载服务端重新授权后的原始 JSON，保留多行回答和完整指纹。 */
async function download() {
  exporting.value = true
  try {
    const data = await evaluationApi.export(props.id, lifetime.signal)
    if (lifetime.signal.aborted) return
    const url = URL.createObjectURL(new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' }))
    const link = document.createElement('a')
    link.href = url
    link.download = 'evaluation-' + props.id + '.json'
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
  } finally {
    exporting.value = false
  }
}
</script>

<style scoped>
.report { min-height: 160px; line-height: 1.65; font-size: 14px; overflow-wrap: anywhere; color: var(--el-text-color-regular); }
.line { display: flex; flex-wrap: wrap; gap: 6px 10px; align-items: center; }
.line .el-button { margin: 0; }
.footer { justify-content: flex-end; }
.progress, .report > .line:first-child { margin-bottom: 12px; }
.progress .el-progress { flex: 1; }
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.gate { border-radius: 6px; padding: 10px 12px; margin: 14px 0; font-size: 13px; background-color: var(--el-fill-color-light); }
.bad { color: var(--el-color-danger); }
.passed { color: var(--el-color-success); }
.filters { justify-content: space-between; }
article { padding: 16px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
details { margin: 6px 0 10px; font-size: 13px; white-space: pre-wrap; }
summary { cursor: pointer; }
p { margin: 5px 0; }
.columns { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.answer { padding: 12px; border: 1px solid var(--el-border-color-light); border-radius: 6px; font-size: 13px; }
.answer .el-button { margin-left: auto; }
.review { padding-top: 8px; margin-top: 8px; border-top: 1px dashed var(--el-border-color); }
@media (max-width: 700px) {
  .columns { grid-template-columns: minmax(0, 1fr); }
  .footer { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .footer .el-button:last-child:nth-child(odd) { grid-column: 1 / -1; }
  .filters :deep(.el-radio-button__inner) { padding: 6px; }
}
</style>
