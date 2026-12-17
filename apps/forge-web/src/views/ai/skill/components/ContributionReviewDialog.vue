<template>
  <el-dialog v-model="visible" :title="copy ? '审阅平台经验' : '授权贡献给平台'" width="min(620px, 94%)"
    align-center append-to-body :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <div class="review">
      <strong>{{ method.title }}</strong>
      <p>{{ method.description }}</p>
      <div class="steps">{{ method.instructions }}</div>
      <template v-if="copy">
        <p>匿名对照共 {{ copy.samples }} 个样本，基准通过 {{ copy.basePass }} 个，候选通过 {{ copy.candidatePass }} 个。</p>
        <template v-if="canEdit && !rejecting">
          <label>平台技能编码</label>
          <el-input v-model="code" :disabled="saving" maxlength="48" aria-label="平台技能编码" />
          <p v-if="!validCode" class="error">以小写字母开头，允许小写字母、数字和连字符，共 2 至 48 位。</p>
          <p>仅创建工作稿。试跑、独立审核和发布后，按租户分发，由租户自行绑定。</p>
          <el-checkbox v-model="checked" :disabled="saving">我已核对方法的通用性、敏感信息和评测结果</el-checkbox>
        </template>
        <p v-else-if="!canEdit">转工作稿需要平台技能编辑权限。</p>
      </template>
      <template v-else-if="sharing?.candidate.id && !rejecting">
        <p>需使用有效的采纳原稿版本完成技能对照评测。授权后仅发送上方通用方法、样本数和两组通过数。平台可审核、发布并分发给其他租户。</p>
        <ExperienceTracePanel :id="sharing.candidate.id" v-model:batch="batch" authorize />
        <el-checkbox v-model="checked" :disabled="saving || !batch">我已核对脱敏内容，授权向平台贡献</el-checkbox>
      </template>
      <el-alert v-if="rejecting" type="warning" :closable="false"
        :title="copy ? '驳回后该副本无法再转工作稿。' : '拒绝后不生成平台副本，此候选不能再次申请。'" />
    </div>
    <template #footer>
      <div class="actions">
        <el-button :disabled="saving" @click="back">{{ rejecting ? '返回' : '取消' }}</el-button>
        <el-button v-if="rejecting" type="danger" :loading="saving" @click="submit(false)">确认{{ copy ? '驳回' : '拒绝' }}</el-button>
        <template v-else>
          <el-button type="danger" plain :disabled="saving" @click="rejecting = true">{{ copy ? '驳回' : '拒绝授权' }}</el-button>
          <el-button v-if="!copy || canEdit" type="primary" :disabled="!ready" :loading="saving" @click="submit(true)">
            {{ copy ? '转平台工作稿' : '确认授权' }}
          </el-button>
        </template>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { contributionApi, type ExperienceCopy, type Sharing } from '@/api/ai/experiencePlus'
import type { ExperienceId } from '@/api/ai/experience'
import type { SkillId } from '@/api/ai/skill'
import { hasPermission } from '@/directives/permission'
import ExperienceTracePanel from './ExperienceTracePanel.vue'

const props = defineProps<{ record: ExperienceCopy | Sharing }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [id?: SkillId] }>()
const copy = computed(() => 'candidate' in props.record ? undefined : props.record)
const sharing = computed(() => 'candidate' in props.record ? props.record : undefined)
const method = computed(() => 'candidate' in props.record ? props.record.candidate : props.record)
const canEdit = computed(() => hasPermission('ai:skill:edit'))
const saving = ref(false)
const rejecting = ref(false)
const checked = ref(false)
const batch = ref<ExperienceId>()
const code = ref('shared-' + method.value.id)
const validCode = computed(() => /^[a-z][a-z0-9-]{1,47}$/.test(code.value))
const ready = computed(() => checked.value && (copy.value ? canEdit.value && validCode.value : !!batch.value))
let active = true

function back() {
  if (rejecting.value) {
    checked.value = false
    rejecting.value = false
  } else visible.value = false
}

// 两端各自校验独立审阅资格，租户批准需要选中的报告，平台采纳需要核对与编辑权。
async function submit(approve: boolean) {
  if (!visible.value || saving.value || approve === rejecting.value || (approve && !ready.value)) return
  saving.value = true
  try {
    let id: SkillId | undefined
    if (copy.value) {
      if (!copy.value.reviewable) return
      if (approve) id = await contributionApi.adopt(copy.value.id, copy.value.fingerprint, code.value)
      else await contributionApi.reject(copy.value.id, copy.value.fingerprint)
    } else {
      const request = sharing.value
      if (!request?.requestId || request.candidate.mine || request.state !== 'REQUESTED') return
      await contributionApi.decide(request.requestId, request.candidate.fingerprint, approve, approve ? batch.value : undefined)
    }
    if (!active) return
    ElMessage.success(approve ? (id ? '已创建平台工作稿' : '已授权，等待平台独立审阅') : '已拒绝本次贡献')
    visible.value = false
    emit('success', id)
  } catch {
    // 状态冲突时由请求层提示，保留原预览供核对。
  } finally {
    saving.value = false
  }
}

onBeforeUnmount(() => { active = false })
</script>

<style scoped>
.review { max-height: calc(100dvh - 152px); overflow-y: auto; }
p, .steps { line-height: 1.7; margin: 8px 0; overflow-wrap: anywhere; }
.steps { white-space: pre-wrap; background: var(--el-fill-color-light); border-radius: 8px; padding: 12px; }
.actions { display: flex; justify-content: end; flex-wrap: wrap; gap: 8px; }
.actions :deep(.el-button) { margin-left: 0; }
.el-checkbox { white-space: normal; height: auto; margin-top: 8px; line-height: 1.5; }
.error { color: var(--el-color-danger); }
</style>
