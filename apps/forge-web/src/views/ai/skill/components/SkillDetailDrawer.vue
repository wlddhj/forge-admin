<template>
  <el-drawer v-model="visible" :title="detail?.skill.name || '技能详情'" :size="isMobile ? '100%' : 'min(820px, 100vw)'"
    :close-on-click-modal="false" :show-close="!busy" :close-on-press-escape="!busy" destroy-on-close>
    <section v-loading="loading || busy" class="skill-detail" :element-loading-text="pendingText">
      <el-button v-if="failed" @click="load">加载失败，点击重试</el-button>
      <template v-if="detail">
        <div class="meta">
          <dict-value :dict-type="DICT_TYPE.AI_SKILL_STATE" :value="detail.skill.state" />
          <code>{{ detail.skill.code }}</code>
          <span>修订 {{ detail.skill.revision }}</span>
          <span>作者 #{{ detail.authorId }}</span>
          <span :title="detail.fingerprint">内容指纹 {{ detail.fingerprint.slice(0, 12) }}</span>
        </div>
        <p>{{ detail.skill.description }}</p>
        <el-tabs v-model="tab">
          <el-tab-pane label="工作稿" name="draft">
            <el-alert v-if="detail.skill.state === 'REVIEW' && !detail.canReview" title="本稿须由作者和送审人以外的审核员审核。"
              type="info" :closable="false" />
            <el-alert v-if="detail.skill.state === 'RETURNED' && lastReview" type="warning" :title="lastReview" :closable="false" />
            <el-alert v-if="detail.skill.state === 'APPROVED' && lastReview" type="success" :title="lastReview" :closable="false" />
            <h3>方法说明</h3>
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
          <el-tab-pane label="操作记录" name="history">
            <el-timeline class="audit">
              <el-timeline-item v-for="(event, index) in detail.history" :key="index" :timestamp="formatDateTime(event.createTime)">
                <div class="meta">
                  <dict-value :dict-type="DICT_TYPE.AI_SKILL_ACTION" :value="event.action" />
                  <span>修订 {{ event.revision }}</span>
                  <span v-if="event.ref">{{ event.ref }}</span>
                  <span>操作人 #{{ event.operatorId }}</span>
                  <code :title="event.fingerprint">{{ event.fingerprint.slice(0, 12) }}</code>
                </div>
                <p v-if="event.comment">{{ event.comment }}</p>
              </el-timeline-item>
            </el-timeline>
            <small>展示最近 100 条操作记录。</small>
          </el-tab-pane>
        </el-tabs>
        <SkillFormDialog v-model="editing" :detail="detail" :source="source" @success="afterEdit" />
        <SkillReviewDialog v-model="reviewing" :detail="detail" :approve="approve" @success="refresh" />
      </template>
    </section>
    <template #footer>
      <div v-if="detail" class="actions">
        <el-button :disabled="busy || loading" @click="load">刷新</el-button>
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
import { ElMessage, ElMessageBox } from 'element-plus'
import type { SkillId, SkillDetail, SkillVersion } from '@/api/ai/skill'
import { DICT_TYPE } from '@/constants/dict'
import { useResponsive } from '@/composables/useResponsive'
import { formatDateTime } from '@/utils/dateFormat'
import SkillFormDialog from './SkillFormDialog.vue'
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
.skill-detail {
  min-height: 200px;
  color: var(--el-text-color-primary);
  line-height: 1.6;
  font-size: 14px;
  overflow-wrap: anywhere;
  p, .hint { color: var(--el-text-color-regular); }
  .instructions { padding: 18px; border-radius: 6px; background: var(--el-fill-color-light); white-space: pre-wrap; font: inherit; }
  .audit { margin-top: 8px; padding-left: 6px; }
}
.meta, .actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; }
.meta { font-size: 13px; color: var(--el-text-color-regular); }
.actions { justify-content: flex-end; gap: 8px; }
.actions .el-button { margin: 0; }
@media (max-width: 767px) {
  .actions .el-button { flex: 1 1 auto; padding-inline: 8px; }
}
</style>
