<template>
  <div class="app-container">
    <el-result v-if="ready && !allowed" icon="warning" :title="tenant ? '请先切换到具体租户' : '仅平台管理员可以访问技能中心'" />
    <template v-else-if="ready">
      <el-card shadow="never" class="search-card">
        <el-form :model="query" inline @submit.prevent="search">
          <el-form-item label="技能">
            <el-input v-model="query.keyword" placeholder="名称或编码" clearable @clear="search" />
          </el-form-item>
          <el-form-item label="工作稿">
            <el-select v-model="query.state" clearable placeholder="全部状态" style="width: 140px">
              <el-option v-for="state in draftStates" :key="state.dictValue" :value="state.dictValue" :label="state.dictLabel" />
            </el-select>
          </el-form-item>
          <el-form-item>
            <el-button type="primary" native-type="submit">搜索</el-button>
            <el-button @click="reset">重置</el-button>
          </el-form-item>
        </el-form>
      </el-card>
      <el-card shadow="never" class="table-card">
        <vxe-toolbar ref="toolbarRef" custom>
          <template #buttons>
            <div class="skill-actions">
              <el-button v-permission="permission('edit')" type="primary" @click="openCreate(false)">新建技能</el-button>
              <el-button v-if="canGenerate" type="primary" plain :icon="MagicStick" @click="openCreate(true)">AI 创建技能</el-button>
              <el-button v-if="canContribute" plain @click="contributionOpen = true">
                {{ tenant ? '贡献授权' : '平台经验' }}
              </el-button>
              <el-button v-if="canReviewExperience" class="experience-entry" plain @click="experienceOpen = true">
                经验候选
                <template v-if="statistics">
                  <span class="entry-total">共 {{ statistics.total }} 条</span>
                  <span class="entry-pending">待审阅
                    <el-badge v-if="Number(statistics.pending) > 0" :value="String(statistics.pending)" type="danger" />
                    <span v-else>0</span>
                  </span>
                </template>
                <span v-else class="entry-total">{{ statistics === null ? '统计暂不可用' : '统计中…' }}</span>
              </el-button>
            </div>
            <span v-if="!isMobile" class="hint">{{ tenant
              ? '私有技能仅在当前租户生效。发布后可在 Agent 管理或 Agent 团队中按角色绑定。'
              : '发布后可绑定至全局 Agent，也可在版本与引用中分发给指定租户。' }}</span>
          </template>
          <template #tools>
            <vxe-button circle icon="vxe-icon-refresh" style="margin-right: 10px" @click="refresh" />
          </template>
        </vxe-toolbar>
        <vxe-table id="aiSkillTable" ref="tableRef" :data="rows" :loading="loading" :height="tableHeight"
          :custom-config="{ mode: 'modal' }" :row-config="{ isCurrent: true, isHover: true }"
          :column-config="{ resizable: true }" border="none" stripe show-overflow="tooltip" show-header-overflow="tooltip"
          @current-change="handleCurrentChange">
          <vxe-column type="seq" title="序号" width="60" :seq-method="seqMethod" />
          <vxe-column field="name" title="技能名称" min-width="160">
            <template #default="{ row }">
              <el-button type="primary" link @click.stop="open(row.id)">{{ row.name }}</el-button>
            </template>
          </vxe-column>
          <vxe-column field="code" title="编码" min-width="160" />
          <vxe-column field="description" title="适用场景" min-width="220" />
          <vxe-column field="state" title="工作稿" width="108">
            <template #default="{ row }">
              <dict-value :dict-type="DICT_TYPE.AI_SKILL_STATE" :value="row.state" />
            </template>
          </vxe-column>
          <vxe-column field="latestVersion" title="最近发布" width="102">
            <template #default="{ row }">{{ row.latestVersion ? 'v' + row.latestVersion : '未发布' }}</template>
          </vxe-column>
          <vxe-column field="updateTime" title="更新时间" width="164">
            <template #default="{ row }">{{ formatDateTime(row.updateTime) }}</template>
          </vxe-column>
          <vxe-column v-if="!isMobile" title="操作" width="118" fixed="right">
            <template #default="{ row }">
              <el-button type="primary" link @click.stop="open(row.id)">查看与管理</el-button>
            </template>
          </vxe-column>
        </vxe-table>
        <TablePagination v-model:page-num="query.pageNum" v-model:page-size="query.pageSize" :total="total" @change="getList" />
      </el-card>
      <MobileBottomActions v-if="isMobile" :show="!!selectedRow" :item="selectedRow" :item-title="selectedRow?.name"
        @cancel="clearCurrentRow">
        <template #actions="{ item }">
          <el-button type="primary" size="small" @click="open(item.id)">查看与管理</el-button>
        </template>
      </MobileBottomActions>
      <ContributionDrawer v-if="contributionOpen && canContribute" v-model="contributionOpen" :platform="!tenant" @success="created" />
      <ExperienceDrawer v-if="experienceOpen && canReviewExperience" v-model="experienceOpen"
        :statistics="statistics" @refresh="loadStatistics" @success="created" />
      <SkillFormDialog v-model="creating" :ai="useAi" @success="created" />
      <SkillDetailDrawer v-model="showDetail" :skill-id="skillId" @success="getList" />
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { MagicStick } from '@element-plus/icons-vue'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { experienceApi, type ExperienceStatistics } from '@/api/ai/experience'
import type { SkillId, SkillRow } from '@/api/ai/skill'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { useUserStore } from '@/stores/user'
import { isPlatformAdmin } from '@/utils/adminIdentity'
import { hasPermission } from '@/directives/permission'
import { formatDateTime } from '@/utils/dateFormat'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import ContributionDrawer from './components/ContributionDrawer.vue'
import ExperienceDrawer from './components/ExperienceDrawer.vue'
import SkillFormDialog from './components/SkillFormDialog.vue'
import SkillDetailDrawer from './components/SkillDetailDrawer.vue'
import { useSkillCenter } from './useSkillCenter'

const { tenant, skillApi, permission } = useSkillCenter()

defineOptions({ name: 'AiSkill' })
const { isMobile } = useResponsive()
const { enabled, loadIfNeeded } = useTenantConfig()
const store = useUserStore()
const ready = ref(false)
const allowed = computed(() => !enabled.value || (tenant ? !!store.tenantId : isPlatformAdmin(store.userInfo)))
const { dictData } = useDict(DICT_TYPE.AI_SKILL_STATE)
const draftStates = computed(() => dictData.value.filter(item =>
  ['DRAFT', 'REVIEW', 'APPROVED', 'PUBLISHED', 'RETURNED'].includes(item.dictValue)))
const query = reactive({ keyword: '', state: '', pageNum: 1, pageSize: 20 })
const { tableHeight } = useTableHeight()
const { seqMethod } = useTableSeq({
  currentPage: computed(() => query.pageNum),
  pageSize: computed(() => query.pageSize)
})
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const loading = ref(false)
const total = ref(0)
const rows = ref<SkillRow[]>([])
const { selectedRow, handleCurrentChange, clearCurrentRow, closeMobileActions } = useTableCurrentRow<SkillRow>(tableRef, isMobile)
const creating = ref(false)
const useAi = ref(false)
// v-permission 数组按任一匹配，调用模型需要同时满足本入口的三项权限。
const canGenerate = computed(() => ['query', 'edit', 'trial'].every(action => hasPermission(permission(action))))
// 租户候选不得出现在平台目录。采纳时还会单独校验私有技能编辑权。
const active = ref(true)
const canReviewExperience = computed(() => tenant && active.value && ready.value && allowed.value
  && hasPermission('ai:tenant-skill:query') && hasPermission('ai:experience:review'))
const experienceOpen = ref(false)
const contributionOpen = ref(false)
const canContribute = computed(() => tenant
  ? canReviewExperience.value && hasPermission('ai:experience:authorize')
  : active.value && ready.value && isPlatformAdmin(store.userInfo)
    && hasPermission('ai:skill:query') && hasPermission('ai:experience:platform'))
watch([canContribute, () => store.tenantId, () => store.userInfo?.userId], () => { contributionOpen.value = false })
const statistics = ref<ExperienceStatistics | null>()
const showDetail = ref(false)
const skillId = ref<SkillId>()
let requestId = 0
let statisticsRequest = 0

// 入口和抽屉使用同一份统计。技能搜索、翻页不改变候选范围，手动刷新和审阅操作才重新统计。
async function loadStatistics() {
  const current = ++statisticsRequest
  if (!canReviewExperience.value) return
  try {
    const result = await experienceApi.statistics()
    if (current === statisticsRequest) statistics.value = result
  } catch {
    if (current === statisticsRequest) statistics.value = null
  }
}

// 缓存页重新激活时同步其他入口的提交或撤回。切换身份和撤权时清除原统计并废弃旧请求。
watch([canReviewExperience, () => store.tenantId, () => store.userInfo?.userId], () => {
  experienceOpen.value = false
  statistics.value = undefined
  void loadStatistics()
})
onActivated(() => { active.value = true })
onDeactivated(() => { active.value = false })
onBeforeUnmount(() => { statisticsRequest++ })

function refresh() {
  void getList()
  void loadStatistics()
}

async function getList() {
  if (!ready.value || !allowed.value) return
  const current = ++requestId
  clearCurrentRow()
  loading.value = true
  try {
    const result = await skillApi.page({ ...query })
    if (current !== requestId) return
    rows.value = result.list
    total.value = result.total
  } finally {
    if (current === requestId) loading.value = false
  }
}

function search() {
  query.pageNum = 1
  void getList()
}

function reset() {
  query.keyword = ''
  query.state = ''
  search()
}

function open(id: SkillId) {
  closeMobileActions()
  skillId.value = id
  showDetail.value = true
}

function openCreate(ai: boolean) {
  if (ai && enabled.value && !store.tenantId) {
    ElMessage.warning('请先切换到具体租户，AI 运行记录将归属该租户')
    return
  }
  useAi.value = ai
  creating.value = true
}

function created(id: SkillId) {
  reset()
  open(id)
}

onMounted(async () => {
  // 平台身份确认前不请求技能列表，后端会再次校验用户类型。
  await loadIfNeeded()
  ready.value = true
  await nextTick()
  if (tableRef.value && toolbarRef.value) tableRef.value.connect(toolbarRef.value)
  await getList()
})
</script>

<style scoped>
.skill-actions { display: inline-flex; gap: 8px; flex-wrap: wrap; vertical-align: middle; }
.skill-actions .el-button { margin-left: 0; }
.experience-entry { padding-inline: 10px; }
.experience-entry :deep(> span) { flex-wrap: wrap; gap: 4px 8px; }
.entry-total, .entry-pending { font-size: 13px; font-variant-numeric: tabular-nums; }
.entry-total { color: var(--el-text-color-secondary); }
.entry-pending { display: inline-flex; align-items: center; gap: 4px; }
.hint { font-size: 13px; color: var(--el-text-color-secondary); margin-left: 14px; }
</style>
