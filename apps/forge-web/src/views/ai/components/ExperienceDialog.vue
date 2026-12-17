<template>
  <el-dialog v-model="visible" :title="candidate ? '审阅经验' : '提炼经验'" width="min(560px, 94%)"
    align-center append-to-body destroy-on-close :close-on-click-modal="false" :show-close="!saving"
    :close-on-press-escape="!saving">
    <div v-loading="loading" class="method">
      <el-alert v-if="failed" title="无法读取经验，请核对权限和运行状态后重试。" :closable="false" type="warning" />
      <template v-else-if="entry">
        <div class="line">
          <span>来源运行 #{{ entry.runId }}<template v-if="entry.id"> · 候选 #{{ entry.id }}</template></span>
          <dict-value v-if="entry.state" :dict-type="DICT_TYPE.AI_EXPERIENCE_STATE" :value="entry.state" />
          <span v-else>仅本人预览</span>
        </div>
        <h3>{{ entry.title }}</h3>
        <p>{{ entry.description }}</p>
        <div class="steps">{{ entry.instructions }}</div>
        <p class="meta" :title="entry.fingerprint">
          方法指纹 {{ entry.fingerprint.slice(0, 12) }}
          <span v-if="entry.createTime"> · {{ formatDateTime(entry.createTime, true) }} 提交</span>
        </p>
        <template v-if="!entry.id">
          <div v-if="canAssist" class="ai">
            <span v-if="original">已根据脱敏摘要补充复核步骤，请核对。</span>
            <span v-else>只发送上方脱敏摘要，由 AI 选择复核步骤。调用一次模型会产生用量。</span>
            <el-button link type="primary" :disabled="saving" :loading="assisting" @click="assist">
              {{ original ? '恢复本地提炼' : 'AI 辅助提炼' }}
            </el-button>
          </div>
          <p>个人方法仅本人可见，可在对话页「我的方法」中选用。提交给租户后，审阅人可见以上方法和运行编号，原对话和工具内容不会随候选分享。</p>
          <el-checkbox v-model="accepted" :disabled="saving" class="consent">
            我已验收回答，同意将以上方法提交给当前租户审阅
          </el-checkbox>
        </template>
        <template v-else-if="entry.state === 'PENDING'">
          <el-alert v-if="decision === 'withdraw'" type="warning" :closable="false"
            title="撤回后将保留处理记录，这次运行不能再次提交。确认撤回？" />
          <p v-else-if="entry.mine">已提交，等待其他成员审阅。采纳后只会生成租户技能草稿。</p>
          <div v-else-if="decision === 'reject'">
            <label>驳回原因</label>
            <el-select v-model="reason" placeholder="请选择原因" aria-label="驳回原因" :disabled="saving">
              <el-option v-for="item in reasons" :key="item.dictValue" :value="item.dictValue" :label="item.dictLabel" />
            </el-select>
            <p>驳回后，这次运行不能再次提交。</p>
          </div>
          <div v-else-if="decision === 'adopt'">
            <div v-if="matches.length" class="merge">
              <label>发现 {{ matches.length }} 条相似候选</label>
              <el-select v-model="peerId" clearable placeholder="单独采纳，或选择一条合并" aria-label="合并候选" :disabled="saving">
                <el-option v-for="other in matches" :key="String(other.id)" :value="String(other.id)"
                  :label="'合并候选 #' + other.id + ' · ' + other.title" />
              </el-select>
              <template v-if="peer">
                <p>将同时采纳两条候选，去重后保留完整步骤，共用一份工作稿。</p>
                <div class="steps">{{ peer.instructions.length > entry.instructions.length ? peer.instructions : entry.instructions }}</div>
              </template>
            </div>
            <label>新技能编码</label>
            <el-input v-model="code" aria-label="新技能编码" :maxlength="48" :disabled="saving" />
            <p :class="{ error: !validCode }">以小写字母开头，允许小写字母、数字和连字符，共 2 至 48 位。保存后不可更改。</p>
            <p>只创建租户私有草稿。后续须对照试跑、送审、发布并手动绑定。</p>
          </div>
          <p v-else><strong v-if="matches.length">可合并 {{ matches.length }} 条相似候选中的一条。</strong>请核实方法是否通用、依据是否充分，以及是否已有同类技能。{{ canEdit ? '采纳只会创建草稿。' : '采纳需要私有技能编辑权限。' }}</p>
        </template>
        <p v-if="entry.reason">驳回原因 <dict-value :dict-type="DICT_TYPE.AI_EXPERIENCE_REASON" :value="entry.reason" /></p>
        <p v-if="entry.skillCode">已转为租户技能 {{ entry.skillCode }} · 初始草稿 {{ entry.draftHash?.slice(0, 12) }}</p>
        <p v-if="finished && entry.updateTime" class="meta">{{ formatDateTime(entry.updateTime, true) }} 处理</p>
      </template>
    </div>
    <template #footer>
      <div class="buttons">
        <el-button v-if="decision" :disabled="saving" @click="decision = undefined">返回</el-button>
        <el-button v-else :disabled="saving" @click="visible = false">关闭</el-button>
        <el-button v-if="failed" type="primary" @click="load">重试</el-button>
        <el-button v-if="entry && !candidate && canSubmit && !decision" type="primary" plain
          :disabled="saved || saving || assisting" :loading="saving && !decision && storing" @click="savePersonal">
          {{ saved ? '已存到我的方法' : '存到我的方法' }}
        </el-button>
        <template v-if="entry && !finished">
          <el-button v-if="!entry.id" type="primary" :disabled="!accepted || !canSubmit || assisting || saving" :loading="saving && !storing"
            @click="save('submit')">
            验收并提交
          </el-button>
          <el-button v-else-if="decision" :type="decision === 'adopt' ? 'primary' : 'danger'" :loading="saving"
            :disabled="decision === 'adopt' ? !validCode : decision === 'reject' && !reason" @click="save(decision)">
            {{ decision === 'adopt' ? (peer ? '确认合并采纳' : '确认创建草稿') : decision === 'reject' ? '确认驳回' : '确认撤回' }}
          </el-button>
          <el-button v-else-if="entry.mine && canSubmit" type="danger" plain @click="decision = 'withdraw'">撤回提交</el-button>
          <template v-else-if="!entry.mine && canReview">
            <el-button type="danger" plain @click="decision = 'reject'">驳回</el-button>
            <el-button v-if="canEdit" type="primary" @click="decision = 'adopt'">采纳为草稿</el-button>
          </template>
        </template>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { experienceApi, type Experience, type ExperienceId } from '@/api/ai/experience'
import { methodApi } from '@/api/ai/experiencePlus'
import type { SkillId } from '@/api/ai/skill'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'
import DictValue from '@/components/DictValue.vue'
import { formatDateTime } from '@/utils/dateFormat'

// 来源页仅传本人运行编号。审阅页直接使用队列里的冻结方法，不能代审阅人调用原运行接口。
const props = defineProps<{ runId: ExperienceId; candidate?: Experience }>()
const visible = defineModel<boolean>({ required: true })
// 仅采纳返回新技能编号，其他操作只刷新队列。
const emit = defineEmits<{ success: [skillId?: SkillId] }>()
const store = useUserStore()
const { dictData: reasons } = useDict(DICT_TYPE.AI_EXPERIENCE_REASON)
const canSubmit = computed(() => hasPermission('ai:experience:submit') && hasPermission('ai:agent:query'))
const canReview = computed(() => hasPermission('ai:experience:review') && hasPermission('ai:tenant-skill:query'))
const canEdit = computed(() => canReview.value && hasPermission('ai:tenant-skill:edit'))
const canAssist = computed(() => canSubmit.value && hasPermission('ai:experience:assist') && hasPermission('ai:agent:run'))
const entry = ref<Experience>()
const original = ref<Experience>()
const assisting = ref(false)
const saved = ref(false)
const storing = ref(false)
const matches = ref<Experience[]>([])
const peerId = ref('')
const peer = computed(() => matches.value.find(item => String(item.id) === peerId.value))
const finished = computed(() => !!entry.value?.state && entry.value.state !== 'PENDING')
const accepted = ref(false)
const loading = ref(false)
const failed = ref(false)
const saving = ref(false)
type Decision = 'adopt' | 'reject' | 'withdraw'
const decision = ref<Decision>()
const code = ref('')
const reason = ref('')
const validCode = computed(() => /^[a-z][a-z0-9-]{1,47}$/.test(code.value))
let request = 0

function clear() {
  request++
  entry.value = decision.value = original.value = undefined
  matches.value = []
  peerId.value = ''
  assisting.value = saved.value = storing.value = false
  accepted.value = failed.value = loading.value = saving.value = false
  code.value = reason.value = ''
}

async function load() {
  clear()
  if (!visible.value) return
  if (props.candidate) {
    if (!canReview.value) return
    entry.value = props.candidate
    code.value = 'practice-' + entry.value.id
    if (canEdit.value && !entry.value.mine && entry.value.id && entry.value.state === 'PENDING') {
      const token = request
      try {
        const list = await methodApi.similar(entry.value.id)
        if (token === request) matches.value = list
      } catch {
        // 查重不可用时仍允许单独审阅。
      }
    }
    return
  }
  if (!canSubmit.value) return
  const token = request
  loading.value = true
  try {
    const preview = await experienceApi.preview(props.runId)
    if (token === request) entry.value = preview
  } catch {
    if (token === request) failed.value = true
  } finally {
    if (token === request) loading.value = false
  }
}

// 替换预览时必须重新确认分享。模型失败时保留本地预览。
async function assist() {
  if (!canAssist.value || assisting.value || saving.value || !entry.value || entry.value.id) return
  const token = request
  assisting.value = true
  try {
    const preview = original.value ?? await methodApi.assist(props.runId)
    if (token !== request) return
    original.value = original.value ? undefined : entry.value
    entry.value = preview
    accepted.value = saved.value = false
  } catch {
    // 请求层提示失败，保留原步骤。
  } finally {
    if (token === request) assisting.value = false
  }
}

// 与验收提交分开，保存不创建候选。
async function savePersonal() {
  const row = entry.value
  if (!row || props.candidate || !canSubmit.value || saving.value || assisting.value || saved.value) return
  const token = request
  saving.value = storing.value = true
  try {
    await methodApi.save(row.runId, row.fingerprint)
    if (token !== request) return
    saved.value = true
    ElMessage.success('已保存，可在对话页「我的方法」中选用')
  } catch {
    // 失败时允许重新保存。
  } finally {
    if (token === request) saving.value = storing.value = false
  }
}

// 只有明确确认后才写入。并发冲突由请求层提示，保留已填写的技能编码供修正。
async function save(action: Decision | 'submit') {
  const row = entry.value
  if (!row || saving.value || assisting.value || !visible.value || finished.value) return
  const token = request
  saving.value = true
  try {
    let skillId: SkillId | undefined
    if (action === 'submit') {
      if (!accepted.value || row.id || !canSubmit.value) return
      const result = await experienceApi.submit(row.runId, row.fingerprint)
      if (token !== request) return
      entry.value = result
      ElMessage.success(result.state === 'PENDING' ? '已提交经验，等待审阅' : '本次运行已有处理结果')
      return
    }
    if (!row.id || action !== decision.value) return
    if (action === 'withdraw') {
      if (!row.mine || !canSubmit.value) return
      await experienceApi.withdraw(row.id)
    } else if (action === 'reject') {
      if (row.mine || !canReview.value || !reason.value) return
      await experienceApi.reject(row.id, row.fingerprint, reason.value)
    } else {
      if (row.mine || !canEdit.value || !validCode.value) return
      skillId = peer.value
        ? await methodApi.merge(row.id, row.fingerprint, peer.value, code.value)
        : await experienceApi.adopt(row.id, row.fingerprint, code.value)
    }
    if (token !== request) return
    ElMessage.success(action === 'withdraw' ? '已撤回经验' : action === 'reject' ? '已驳回经验' : '已创建租户技能草稿')
    visible.value = false
    emit('success', skillId)
  } catch {
    // 请求层显示服务端原因，失败时不切换到成功状态。
  } finally {
    if (token === request) saving.value = false
  }
}

watch([visible, () => props.runId, () => props.candidate], load, { immediate: true })
watch([() => store.tenantId, () => store.userInfo?.userId, canSubmit, canReview, canEdit, canAssist], () => {
  clear()
  visible.value = false
})
onBeforeUnmount(clear)
</script>

<style scoped>
.method { min-height: 100px; max-height: calc(100dvh - 152px); overflow-y: auto; line-height: 1.65; color: var(--el-text-color-regular); overflow-wrap: anywhere; }
.line, .buttons { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.ai { color: var(--el-text-color-secondary); font-size: 13px; }
.ai :deep(.el-button) { margin-inline-start: 4px; }
.merge { margin-bottom: 16px; }
.line { justify-content: space-between; }
.line, .meta { color: var(--el-text-color-secondary); font-size: 13px; }
h3 { color: var(--el-text-color-primary); font-size: 17px; margin: 14px 0 0; }
p { margin: 6px 0 12px; }
.steps { padding: 12px 16px; border-radius: 8px; background: var(--el-fill-color-light); white-space: pre-wrap; line-height: 1.9; }
label:not(.consent) { display: block; font-weight: 600; margin: 12px 0 6px; }
.error { color: var(--el-color-danger); }
.consent { display: flex; align-items: flex-start; white-space: normal; height: auto; }
.consent :deep(.el-checkbox__input) { margin-top: 4px; }
.consent :deep(.el-checkbox__label) { line-height: 1.6; }
.buttons { justify-content: end; }
.buttons :deep(.el-button) { margin-left: 0; }
</style>
