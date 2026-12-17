<template>
  <el-drawer v-model="visible" :title="platform ? '平台经验' : '贡献授权'" size="min(630px, 100%)" append-to-body destroy-on-close>
    <div class="line">
      <el-select v-if="platform" v-model="state" clearable placeholder="全部状态" aria-label="平台处理状态"
        class="filter" @change="reset">
        <el-option v-for="item in options" :key="item.dictValue" :label="item.dictLabel" :value="item.dictValue" />
      </el-select>
      <strong v-else>本租户待授权的申请</strong>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>
    <p>{{ platform ? '这里只展示获准贡献的通用副本。贡献者和租户授权人需要回避。' : '仅显示本人主动申请的贡献。批准前请核对方法及对应的已发布版本评测。' }}</p>
    <section v-loading="loading">
      <el-alert v-if="failed" type="error" :closable="false" title="加载失败，请刷新重试。" />
      <el-empty v-else-if="!loading && !records.length" :image-size="72" description="暂无符合条件的记录" />
      <article v-for="record in records" :key="String(record.requestId)">
        <div class="line">
          <strong>{{ record.candidate.title }}</strong>
          <DictValue :dict-type="DICT_TYPE.AI_CONTRIBUTION_STATE" :value="record.state" />
        </div>
        <p>{{ record.candidate.description }}</p>
        <div v-if="isCopy(record.candidate)">
          <small>副本 #{{ record.candidate.id }} · {{ formatDateTime(record.candidate.createTime, true) }}</small>
          <p v-if="similar(record.candidate)">本页有其他同类方法，请核对后决定是否采纳。</p>
        </div>
        <small v-else>候选 #{{ record.candidate.id }} · {{ record.candidate.skillCode }} · {{ formatDateTime(record.requestedAt, true) }} 申请</small>
        <div class="line actions">
          <el-button v-if="record.candidate.skillId" link type="primary" @click="handled(record.candidate.skillId)">
            查看技能 {{ record.candidate.skillCode }}
          </el-button>
          <el-button v-if="record.state === 'ADOPTED' && record.candidate.id" link type="primary" @click="traceId = record.candidate.id">
            版本与效果
          </el-button>
          <el-button v-if="record.reviewable" type="primary" size="small" @click="selected = record.original">
            {{ platform ? '审阅副本' : '审核授权' }}
          </el-button>
          <small v-else-if="record.state === 'PENDING' || record.state === 'REQUESTED'">需由其他人处理</small>
        </div>
      </article>
    </section>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
    </template>
    <ContributionReviewDialog v-if="selected" :model-value="true" :record="selected"
      @update:model-value="selected = undefined" @success="handled" />
    <ExperienceTraceDialog v-if="traceId" :id="traceId" :model-value="true" platform @update:model-value="traceId = undefined" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { contributionApi, type ExperienceCopy, type Sharing } from '@/api/ai/experiencePlus'
import type { Experience, ExperienceId } from '@/api/ai/experience'
import type { SkillId } from '@/api/ai/skill'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import ContributionReviewDialog from './ContributionReviewDialog.vue'
import ExperienceTraceDialog from './ExperienceTraceDialog.vue'

// 所在技能中心固定数据范围。列表不跨范围查询，平台页不接收原候选字段。
const props = defineProps<{ platform: boolean }>()
const emit = defineEmits<{ success: [id: SkillId] }>()
const visible = defineModel<boolean>({ required: true })
const { dictData } = useDict(DICT_TYPE.AI_CONTRIBUTION_STATE)
const options = computed(() => dictData.value.filter(d => ['PENDING', 'ADOPTED', 'REJECTED'].includes(d.dictValue)))
const rows = ref<Array<Sharing | ExperienceCopy>>([])
const records = computed(() => rows.value.map(row => 'candidate' in row
  ? { ...row, reviewable: !row.candidate.mine, original: row }
  : { requestId: row.id, candidate: row, requestedAt: null, state: row.state, reviewable: row.reviewable, original: row }))
const state = ref('PENDING')
const page = ref(1)
const size = ref(20)
const total = ref(0)
const loading = ref(false)
const failed = ref(false)
const selected = ref<Sharing | ExperienceCopy>()
const traceId = ref<ExperienceId>()
let revision = 0

function isCopy(row: Experience | ExperienceCopy): row is ExperienceCopy {
  return 'samples' in row
}

// 只在已加载、当前可见的平台副本内提示重复。
function similar(copy: ExperienceCopy) {
  return records.value.some(r => r.candidate.id !== copy.id && r.candidate.description === copy.description)
}

async function load() {
  const token = ++revision
  rows.value = []
  selected.value = traceId.value = undefined
  if (!visible.value) return
  loading.value = true
  failed.value = false
  try {
    const data = props.platform
      ? await contributionApi.copies(page.value, size.value, state.value || undefined)
      : await contributionApi.queue(page.value, size.value)
    if (token !== revision) return
    rows.value = data.list
    total.value = Number(data.total)
  } catch {
    if (token === revision) failed.value = true
  } finally {
    if (token === revision) loading.value = false
  }
}

function reset() {
  page.value = 1
  total.value = 0
  void load()
}

function handled(id?: SkillId) {
  if (!id) return reset()
  visible.value = false
  emit('success', id)
}

watch([visible, () => props.platform], reset, { immediate: true })
onBeforeUnmount(() => { revision++ })
</script>

<style scoped>
.line { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.filter { width: 190px; }
section { min-height: 130px; }
article { border-top: 1px solid var(--el-border-color-lighter); padding: 16px 0; }
.actions { margin-top: 10px; }
p { line-height: 1.6; margin: 10px 0; }
small { color: var(--el-text-color-secondary); }
</style>
