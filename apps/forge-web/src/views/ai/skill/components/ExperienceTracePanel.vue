<template>
  <section v-loading="loading" class="trace">
    <el-alert v-if="failed" type="error" :closable="false" title="追溯加载失败，请重新打开。" />
    <template v-if="trace">
      <div class="line">
        <strong>{{ trace.code }}</strong>
        <DictValue :dict-type="DICT_TYPE.AI_SKILL_STATE" :value="trace.state" />
        <span>{{ trace.unchanged ? '当前稿与采纳时一致' : '采纳后已改稿' }}</span>
      </div>
      <p class="hint" :title="trace.draftHash">初始工作稿指纹 {{ trace.draftHash.slice(0, 12) }} · 停用和改绑沿用技能中心流程。</p>
      <p v-if="!trace.versions.length">暂未发布。试跑、送审并发布后可在此追踪固定版本。</p>
      <template v-else-if="!platform">
        <p class="hint">
          {{ trace.costVisible ? '引用统计来自已发出的运行调用，同一次调用可引用多项技能。' : '查看实际引用和费用需要租户账单权限。' }}
          {{ trace.evaluationVisible ? '对照取该版本作为候选的最新已完成批次，展示自动通过数。' : '查看对照需要评测中心查询和报告权限。' }}
        </p>
      </template>
      <article v-for="v in trace.versions" :key="v.ref">
        <div class="line">
          <strong>{{ v.ref }}</strong>
          <DictValue :dict-type="DICT_TYPE.AI_SKILL_STATE" :value="v.state" />
          <span>{{ v.original ? '采纳原稿' : '改稿版本' }}</span>
        </div>
        <p v-if="v.usage">
          {{ v.usage.runs }} 次运行 · {{ v.usage.calls }} 次调用 · 已计费 {{ money(v.usage.spent) }}
          <span v-if="Number(v.usage.unsettled)"> · {{ v.usage.unsettled }} 笔待核对</span>
        </p>
        <template v-if="v.comparison">
          <p>评测 #{{ v.comparison.batchId }} · 基准 {{ v.comparison.baseline || '未绑定技能' }}</p>
          <table>
            <thead><tr><th>分组</th><th>通过 / 样本</th><th>平均耗时</th><th>估算总费用</th></tr></thead>
            <tbody>
              <tr v-for="(score, index) in [v.comparison.base, v.comparison.candidate]" :key="index">
                <td>{{ index ? '候选' : '基准' }}</td>
                <td>{{ score.passed }} / {{ score.samples }}</td>
                <td>{{ score.averageMs }} ms</td>
                <td>{{ money(score.cost) }}</td>
              </tr>
            </tbody>
          </table>
          <el-radio v-if="authorize && v.original && v.state === 'ACTIVE'" v-model="batch" :value="v.comparison.batchId">
            已核对，使用评测 #{{ v.comparison.batchId }} 授权
          </el-radio>
        </template>
        <p v-else-if="trace.evaluationVisible" class="hint">暂无配对结果。可在评测中心选择「技能版本」，将此版本设为候选。</p>
      </article>
    </template>
  </section>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, watch } from 'vue'
import { methodApi, type ExperienceTrace } from '@/api/ai/experiencePlus'
import type { ExperienceId } from '@/api/ai/experience'
import { DICT_TYPE } from '@/constants/dict'
import DictValue from '@/components/DictValue.vue'

const props = defineProps<{ id: ExperienceId; platform?: boolean; authorize?: boolean }>()
const batch = defineModel<ExperienceId>('batch')
const trace = ref<ExperienceTrace>()
const loading = ref(false)
const failed = ref(false)
let revision = 0

// 保留小额调用的精度，缺价不可视为免费。
function money(value: number | null) {
  return value == null ? '未知' : '¥' + Number(value).toLocaleString('zh-CN', { maximumFractionDigits: 9 })
}

// 切换候选时必须重新指定对应的评测依据。
watch([() => props.id, () => props.platform], async () => {
  const token = ++revision
  batch.value = undefined
  trace.value = undefined
  loading.value = true
  failed.value = false
  try {
    const result = await methodApi.trace(props.id, props.platform)
    if (token === revision) trace.value = result
  } catch {
    if (token === revision) failed.value = true
  } finally {
    if (token === revision) loading.value = false
  }
}, { immediate: true })
onBeforeUnmount(() => { revision++ })
</script>

<style scoped>
.trace { min-height: 100px; line-height: 1.65; overflow-wrap: anywhere; }
.line { display: flex; align-items: center; flex-wrap: wrap; gap: 6px; }
article { padding: 12px 0; border-top: 1px solid var(--el-border-color-lighter); }
p { margin: 6px 0; }
.hint { color: var(--el-text-color-secondary); font-size: 13px; }
table { width: 100%; border-collapse: collapse; font-size: 13px; text-align: left; font-variant-numeric: tabular-nums; }
th { background: var(--el-fill-color-light); font-weight: 500; }
td, th { padding: 5px; border-bottom: 1px solid var(--el-border-color-lighter); }
</style>
