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
          <p>根据本次执行步骤和回答结构在本地整理。提交后，本租户的审阅人可见以上方法和运行编号。原对话、个人记忆和工具内容不会随候选分享。</p>
          <el-checkbox v-model="accepted" :disabled="saving" class="consent">
            我已验收本次回答，确认以上方法可在当前租户复用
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
            <label>新技能编码</label>
            <el-input v-model="code" aria-label="新技能编码" :maxlength="48" :disabled="saving" />
            <p :class="{ error: !validCode }">以小写字母开头，允许小写字母、数字和连字符，共 2 至 48 位。保存后不可更改。</p>
            <p>只创建租户私有草稿。后续须对照试跑、送审、发布并手动绑定。</p>
          </div>
          <p v-else>请核实方法是否通用、依据是否充分，以及是否已有同类技能。{{ canEdit ? '采纳只会创建草稿。' : '采纳需要私有技能编辑权限。' }}</p>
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
        <template v-else-if="entry && !finished">
          <el-button v-if="!entry.id" type="primary" :disabled="!accepted || !canSubmit" :loading="saving"
            @click="save('submit')">
            验收并提交
          </el-button>
          <el-button v-else-if="decision" :type="decision === 'adopt' ? 'primary' : 'danger'" :loading="saving"
            :disabled="decision === 'adopt' ? !validCode : decision === 'reject' && !reason" @click="save(decision)">
            {{ decision === 'adopt' ? '确认创建草稿' : decision === 'reject' ? '确认驳回' : '确认撤回' }}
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
const entry = ref<Experience>()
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
  entry.value = decision.value = undefined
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

// 只有明确确认后才写入。并发冲突由请求层提示，保留已填写的技能编码供修正。
async function save(action: Decision | 'submit') {
  const row = entry.value
  if (!row || saving.value || !visible.value || finished.value) return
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
      skillId = await experienceApi.adopt(row.id, row.fingerprint, code.value)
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
watch([() => store.tenantId, () => store.userInfo?.userId, canSubmit, canReview, canEdit], () => {
  clear()
  visible.value = false
})
onBeforeUnmount(clear)
</script>

<style scoped>
.method { min-height: 100px; line-height: 1.65; color: var(--el-text-color-regular); overflow-wrap: anywhere; }
.line, .buttons { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; }
.line { justify-content: space-between; }
.line, .meta { color: var(--el-text-color-secondary); font-size: 13px; }
h3 { color: var(--el-text-color-primary); font-size: 17px; margin: 14px 0 0; }
p { margin: 6px 0 12px; }
.steps { padding: 12px 16px; border-radius: 8px; background: var(--el-fill-color-light); white-space: pre-wrap; line-height: 1.9; }
label { display: block; font-weight: 600; margin: 12px 0 6px; }
.error { color: var(--el-color-danger); }
.consent { white-space: normal; height: auto; }
.consent :deep(.el-checkbox__label) { line-height: 1.6; }
.buttons { justify-content: end; }
.buttons :deep(.el-button) { margin-left: 0; }
</style>
