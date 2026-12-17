<template>
  <el-drawer v-model="visible" title="经验候选" size="min(650px, 100%)" append-to-body destroy-on-close>
    <div class="queue">
      <p class="intro">只展示当前租户已确认分享的方法。采纳后新建技能草稿，已有技能和线上绑定保持不变。</p>
      <div class="line">
        <el-select v-model="state" clearable placeholder="全部状态" aria-label="候选状态" style="width: 150px" @change="reset">
          <el-option v-for="item in states" :key="item.dictValue" :label="item.dictLabel" :value="item.dictValue" />
        </el-select>
        <el-button :loading="loading" @click="load">刷新</el-button>
      </div>
      <section v-loading="loading" class="records">
        <el-alert v-if="failed" title="候选加载失败，请检查权限后刷新。" type="error" :closable="false" />
        <el-empty v-else-if="!loading && !rows.length" :image-size="80" description="当前筛选下没有经验候选" />
        <article v-for="row in rows" :key="String(row.id)">
          <div class="line">
            <strong>{{ row.title }}</strong>
            <dict-value :dict-type="DICT_TYPE.AI_EXPERIENCE_STATE" :value="row.state" />
          </div>
          <p>{{ row.description }}</p>
          <div class="meta">候选 #{{ row.id }} · 来源运行 #{{ row.runId }} · {{ formatDateTime(row.createTime, true) }} 提交</div>
          <div class="line actions">
            <span v-if="row.mine && row.state === 'PENDING'">本人提交，需他人审阅</span>
            <el-button v-else-if="row.skillId" link type="primary" @click="showSkill(row.skillId)">查看技能 {{ row.skillCode }}</el-button>
            <dict-value v-else-if="row.reason" :dict-type="DICT_TYPE.AI_EXPERIENCE_REASON" :value="row.reason" />
            <el-button type="primary" size="small" :plain="row.mine || row.state !== 'PENDING'" @click="open(row)">
              {{ row.state === 'PENDING' && !row.mine ? '审阅方法' : '查看方法' }}
            </el-button>
          </div>
        </article>
      </section>
      <ExperienceDialog v-if="detail && selected" v-model="detail" :candidate="selected" :run-id="selected.runId"
        @success="handled" />
    </div>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { experienceApi, type Experience } from '@/api/ai/experience'
import type { SkillId } from '@/api/ai/skill'
import { useDict } from '@/composables/useDict'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import ExperienceDialog from '../../components/ExperienceDialog.vue'

// 仅在租户技能页挂载。采纳或查看已有草稿时通知目录打开该租户的技能详情。
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [skillId: SkillId] }>()
const store = useUserStore()
const allowed = computed(() => hasPermission('ai:tenant-skill:query') && hasPermission('ai:experience:review'))
const { dictData: states } = useDict(DICT_TYPE.AI_EXPERIENCE_STATE)
const state = ref('PENDING')
const page = ref(1)
const size = ref(20)
const total = ref(0)
const loading = ref(false)
const failed = ref(false)
const detail = ref(false)
const selected = ref<Experience>()
const rows = ref<Experience[]>([])
let request = 0

// 快速切换筛选、关闭或身份变化时，旧响应不得写回当前租户。
function clear() {
  request++
  rows.value = []
  selected.value = undefined
  loading.value = failed.value = detail.value = false
}

async function load() {
  clear()
  if (!visible.value || !allowed.value) return
  const token = request
  loading.value = true
  try {
    const result = await experienceApi.page(state.value || undefined, page.value, size.value)
    if (token !== request) return
    rows.value = result.list
    total.value = Number(result.total)
  } catch {
    if (token === request) {
      failed.value = true
      total.value = 0
    }
  } finally {
    if (token === request) loading.value = false
  }
}

function reset() {
  page.value = 1
  total.value = 0
  void load()
}

function open(row: Experience) {
  selected.value = row
  detail.value = true
}

function close() {
  clear()
  visible.value = false
}

function showSkill(id: SkillId) {
  close()
  emit('success', id)
}

function handled(id?: SkillId) {
  if (id != null) showSkill(id)
  else reset()
}

watch(visible, open => {
  if (!open) return clear()
  state.value = 'PENDING'
  reset()
}, { immediate: true })
watch([() => store.tenantId, () => store.userInfo?.userId, allowed], close)
onDeactivated(close)
onBeforeUnmount(clear)
</script>

<style scoped>
.queue { color: var(--el-text-color-regular); font-size: 14px; line-height: 1.6; }
.intro { padding: 12px 15px; border-radius: 8px; background: var(--el-fill-color-light); margin: 0 0 18px; }
.line { display: flex; justify-content: space-between; gap: 8px; flex-wrap: wrap; align-items: center; }
.records { margin-top: 12px; min-height: 140px; }
article { padding: 16px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
strong { color: var(--el-text-color-primary); font-size: 15px; }
article p { margin: 6px 0; }
.actions { margin-top: 12px; font-size: 13px; }
.actions > :last-child { margin-left: auto; }
.meta { color: var(--el-text-color-secondary); font-size: 12px; }
</style>
