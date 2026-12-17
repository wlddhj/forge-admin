<template>
  <el-drawer v-model="visible" class="skill-detail-drawer" :size="isMobile ? '100%' : 'min(920px, 100vw)'"
    :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy" destroy-on-close>
    <template #header="{ titleId }">
      <div class="skill-heading">
        <el-icon class="skill-icon" aria-hidden="true"><Collection /></el-icon>
        <h2 :id="titleId">{{ detail?.skill.name || '技能详情' }}</h2>
        <dict-value v-if="detail" :dict-type="DICT_TYPE.AI_SKILL_STATE" :value="detail.skill.state" />
      </div>
    </template>
    <section v-loading="loading || busy" class="skill-detail" :element-loading-text="pendingText">
      <el-result v-if="failed" icon="warning" title="技能详情加载失败">
        <template #extra><el-button @click="load">重新加载</el-button></template>
      </el-result>
      <template v-if="detail">
        <p v-if="detail.skill.description" class="description">{{ detail.skill.description }}</p>
        <dl class="skill-meta">
          <div><dt>技能编码</dt><dd><code>{{ detail.skill.code }}</code></dd></div>
          <div><dt>修订号</dt><dd>{{ detail.skill.revision }}</dd></div>
          <div><dt>作者</dt><dd>#{{ detail.authorId }}</dd></div>
          <div><dt>内容指纹</dt><dd><code :title="detail.fingerprint">{{ detail.fingerprint.slice(0, 12) }}</code></dd></div>
        </dl>
        <el-tabs v-model="tab" class="skill-tabs" :class="{ 'history-open': tab === 'history' }">
          <el-tab-pane label="工作稿" name="draft">
            <el-alert v-if="detail.skill.state === 'REVIEW' && !detail.canReview" title="本稿须由作者和送审人以外的审核员审核。"
              type="info" :closable="false" />
            <el-alert v-if="detail.skill.state === 'RETURNED' && lastReview" type="warning" :title="lastReview" :closable="false" />
            <el-alert v-if="detail.skill.state === 'APPROVED' && lastReview" type="success" :title="lastReview" :closable="false" />
            <h3 class="draft-title">方法说明</h3>
            <pre class="instructions">{{ detail.instructions }}</pre>
            <p class="hint">保存工作稿后，先试跑并核对输出，再送交其他管理员审核。发布只增加可绑定版本。</p>
          </el-tab-pane>
          <el-tab-pane label="对照试跑" name="trial">
            <SkillTrialReport v-if="detail.trial" :trial="detail.trial" />
            <el-empty v-else description="当前修订尚未试跑。使用两个虚构样例，对照最近可用版本与当前工作稿。" />
          </el-tab-pane>
          <el-tab-pane :label="`版本与引用 (${detail.versions.length})`" name="versions">
            <SkillVersions :detail="detail" @copy="edit" @success="refresh" />
          </el-tab-pane>
          <el-tab-pane label="操作记录" name="history" class="history-pane" lazy>
            <SkillHistoryTable :history="detail.history" />
          </el-tab-pane>
        </el-tabs>
        <SkillFormDialog v-model="editing" :detail="detail" :source="source" @success="afterEdit" />
        <SkillReviewDialog v-model="reviewing" :detail="detail" :approve="approve" @success="refresh" />
      </template>
    </section>
    <template #footer>
      <div v-if="detail" class="actions">
        <el-button :icon="Refresh" class="refresh" text aria-label="刷新" :disabled="busy || loading" @click="load">刷新</el-button>
        <el-button v-if="detail.skill.state !== 'REVIEW'" v-permission="permission('edit')" :disabled="busy" @click="edit()">
          {{ detail.skill.state === 'PUBLISHED' ? '修订新版' : '编辑工作稿' }}
        </el-button>
        <template v-if="detail.skill.state === 'DRAFT'">
          <el-button v-permission="permission('trial')" :disabled="busy" @click="act('trial')">对照试跑</el-button>
          <el-button v-permission="permission('edit')" type="primary" :disabled="busy || !trialPassed" @click="act('submit')">送审</el-button>
        </template>
        <template v-if="detail.canReview">
          <el-button v-permission="permission('review')" :disabled="busy" @click="openReview(false)">退回修改</el-button>
          <el-button v-permission="permission('review')" :disabled="busy" type="primary" @click="openReview(true)">审核通过</el-button>
        </template>
        <el-button v-if="detail.skill.state === 'APPROVED'" v-permission="permission('publish')" type="primary"
          :disabled="busy" @click="act('publish')">
          发布新版
        </el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { Collection, Refresh } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { SkillId, SkillDetail, SkillVersion } from '@/api/ai/skill'
import { DICT_TYPE } from '@/constants/dict'
import { useResponsive } from '@/composables/useResponsive'
import SkillFormDialog from './SkillFormDialog.vue'
import SkillHistoryTable from './SkillHistoryTable.vue'
import SkillReviewDialog from './SkillReviewDialog.vue'
import SkillTrialReport from './SkillTrialReport.vue'
import SkillVersions from './SkillVersions.vue'
import { useSkillCenter } from '../useSkillCenter'

const { skillApi, permission } = useSkillCenter()

/** 打开或切换技能时重新加载受限正文，旧请求不能覆盖新技能。 */
const props = defineProps<{ modelValue: boolean; skillId?: SkillId }>()
/** 任一写操作成功后通知父页面刷新目录。 */
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const detail = ref<SkillDetail>()
const tab = ref('draft')
const busy = ref(false)
const loading = ref(false)
const failed = ref(false)
const editing = ref(false)
const reviewing = ref(false)
const approve = ref(false)
const source = ref<SkillVersion>()
const pendingText = ref('')
const trialPassed = computed(() => {
  const trial = detail.value?.trial
  return trial && trial.fingerprint === detail.value?.fingerprint && trial.candidate.length > 0 &&
    trial.candidate.every(item => item.valid)
})
const lastReview = computed(() => detail.value?.history.find(item => ['RETURN', 'APPROVE'].includes(item.action))?.comment)
let generation = 0

async function load() {
  const current = ++generation
  failed.value = false
  detail.value = undefined
  if (!props.modelValue || !props.skillId) return
  loading.value = true
  try {
    const response = await skillApi.detail(props.skillId)
    if (current === generation) detail.value = response
  } catch {
    if (current === generation) failed.value = true
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(() => [props.modelValue, props.skillId], () => {
  tab.value = 'draft'
  editing.value = false
  reviewing.value = false
  void load()
}, { immediate: true })

function refresh() {
  emit('success')
  return load()
}

function edit(version?: SkillVersion) {
  source.value = version
  editing.value = true
}

function afterEdit() {
  tab.value = 'draft'
  void refresh()
}

function openReview(accepted: boolean) {
  approve.value = accepted
  reviewing.value = true
}

async function act(action: 'trial' | 'submit' | 'publish') {
  const item = detail.value?.skill
  if (!item || busy.value) return
  const messages = {
    trial: '本次将把技能正文和虚构样例发送至默认文本模型，共调用 4 次并计入用量。确认内容已脱敏后继续。',
    submit: '送审后工作稿将锁定，需由其他审核员核对内容和试跑结果。',
    publish: '发布后本版本不可修改，现有 Agent 仍使用已绑定版本。'
  }
  const titles = { trial: '对照试跑', submit: '提交审核', publish: '发布版本' }
  const current = generation
  const ok = await ElMessageBox.confirm(messages[action], titles[action], {
    type: 'warning', confirmButtonText: titles[action], cancelButtonText: '取消'
  }).then(() => true).catch(() => false)
  if (!ok || current !== generation || busy.value) return
  busy.value = true
  pendingText.value = action === 'trial' ? '正在使用固定样例对照试跑…' : '正在保存…'
  try {
    await skillApi[action](item.id, item.revision)
    if (current !== generation) return
    tab.value = action === 'trial' ? 'trial' : action === 'publish' ? 'versions' : 'draft'
    ElMessage.success(titles[action] + '完成')
    await refresh()
  } catch {
    // 对照基准和修订号可能已变化，失败后重读，不自动重试付费调用。
    if (current === generation) await load()
  } finally {
    busy.value = false
    pendingText.value = ''
  }
}
</script>

<style scoped lang="scss">
// 抽屉外层由 Element Plus 渲染，限定选择器，避免影响内部的编辑与审核弹窗。
:global(.el-drawer.skill-detail-drawer) {
  --el-drawer-padding-primary: clamp(16px, 3vw, 24px);
}
:global(.skill-detail-drawer > .el-drawer__header) {
  margin-bottom: 0;
  padding-bottom: 12px;
}
:global(.skill-detail-drawer > .el-drawer__body) { padding-top: 0; }
:global(.skill-detail-drawer > .el-drawer__footer) {
  border-top: 1px solid var(--el-border-color-lighter);
  padding-block: 14px;
}
.skill-heading {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  margin-right: 12px;
  h2 { min-width: 0; font-size: 19px; font-weight: 600; line-height: 1.45; overflow-wrap: anywhere; }
  .skill-icon {
    flex: none;
    width: 36px;
    height: 36px;
    border-radius: 9px;
    font-size: 20px;
    color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
  }
}
.skill-detail {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 200px;
  color: var(--el-text-color-primary);
  line-height: 1.6;
  font-size: 14px;
  overflow-wrap: anywhere;
  .description { margin: 0 0 16px; color: var(--el-text-color-regular); }
  .draft-title { margin: 4px 0 12px; font-size: 15px; }
  .el-alert + .draft-title { margin-top: 18px; }
  .instructions {
    padding: 16px 18px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 8px;
    white-space: pre-wrap;
    font: inherit;
    line-height: 1.85;
  }
  .hint { margin: 12px 0 0; font-size: 13px; color: var(--el-text-color-regular); }
}
.skill-meta {
  display: grid;
  grid-template-columns: 1.5fr 0.8fr 1fr 1.1fr;
  margin: 0 0 14px;
  padding: 14px 0;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  > div { min-width: 0; padding: 0 18px; }
  > div + div { border-left: 1px solid var(--el-border-color); }
  dt { font-size: 12px; color: var(--el-text-color-regular); }
  dd { margin: 4px 0 0; font-weight: 500; font-variant-numeric: tabular-nums; }
  code { font-size: 13px; }
}
.skill-tabs {
  flex: none;
  :deep(.el-tabs__header) { margin-bottom: 16px; }
  :deep(.el-tabs__nav-wrap::after) { height: 1px; }
  &.history-open {
    flex: 1;
    min-height: 310px;
    :deep(.el-tabs__content) { flex: 1; min-height: 0; }
    .history-pane { height: 100%; }
  }
}
.actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  .el-button { margin: 0; }
  .refresh { margin-right: auto; }
}
@media (max-width: 767px) {
  .skill-heading { gap: 8px; }
  .skill-heading h2 { font-size: 17px; }
  .skill-meta {
    grid-template-columns: 1fr 1fr;
    row-gap: 12px;
    > div { padding-inline: 12px; }
    > div:nth-child(odd) { border-left: none; }
  }
  .skill-tabs :deep(.el-tabs__item) { padding-inline: 10px; }
  .actions .el-button { padding-inline: 9px; }
}
@media (max-width: 374px) {
  .skill-tabs :deep(.el-tabs__item) { padding-inline: 6px; font-size: 13px; }
  .actions { gap: 6px; }
  .refresh :deep(span) { display: none; }
}
</style>
