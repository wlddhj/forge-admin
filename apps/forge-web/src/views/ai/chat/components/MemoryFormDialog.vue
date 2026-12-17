<template>
  <el-dialog v-model="visible" :title="title" width="min(490px, 94%)" align-center append-to-body destroy-on-close
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <el-alert :type="shared ? 'warning' : 'info'" :closable="false" show-icon
      :title="shared ? '发布后，当前租户中有长期记忆权限的成员都能查看。' : '仅本人在当前租户使用。开启召回后，匹配的内容会发送给对话模型。'" />
    <div v-if="origin" class="origin" role="status">
      <span>{{ origin }}</span>
      <span v-if="state === 'loading'" class="extracting">
        <el-icon class="is-loading"><Loading /></el-icon>
        AI 正在从本轮问答提取偏好和触发词…
      </span>
      <span v-else-if="state === 'suggested'">AI 建议可修改，确认保存后才会写入长期记忆。</span>
      <template v-else-if="state === 'empty' || state === 'failed'">
        <span>{{ state === 'empty' ? '本轮未发现可复用的偏好，可手动填写。' : 'AI 提取失败，可手动填写。' }}</span>
        <el-button link type="primary" size="small" @click="suggest">重新提取</el-button>
      </template>
    </div>
    <el-form label-position="top" :disabled="saving" class="memory-form" @submit.prevent>
      <el-form-item :label="shared ? '事实内容' : '偏好内容'" required>
        <el-input v-model="content" type="textarea" :rows="3" maxlength="200" show-word-limit
          :placeholder="shared ? '例如，项目青松的例会在每周三下午' : '例如，我喜欢先看结论，再看详细步骤'"
          @input="manualInput" @compositionstart="manualInput" />
      </el-form-item>
      <el-form-item :label="shared ? '触发词' : '触发词（选填）'" :required="shared">
        <el-input v-model="keyword" maxlength="40" show-word-limit
          :placeholder="shared ? '例如，青松' : '留空时适用于所有问题'"
          @input="manualInput" @compositionstart="manualInput" />
        <span class="note">填写后，仅当问题前 400 字包含这个词时才匹配。</span>
      </el-form-item>
      <el-form-item label="有效天数" required>
        <el-input-number v-model="days" :min="1" :max="365" :precision="0" controls-position="right" />
        <span class="note duration">从本次确认起算，最长 365 天</span>
      </el-form-item>
      <el-checkbox v-model="confirmed" :disabled="state === 'loading'" class="consent">
        {{ shared ? '我已核对内容，确认可向当前租户共享' : '我已核对内容，确认保存为个人偏好' }}
      </el-checkbox>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :disabled="!ready" :loading="saving" @click="save">
        {{ shared ? '确认发布' : '确认保存' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Loading } from '@element-plus/icons-vue'
import { memoryApi, type MemoryEntry, type MemoryId, type MemoryScope } from '@/api/ai/memory'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'
import { canSuggestMemory, memorySourceLabel } from './memorySource'

// 新建个人偏好可传入一个来源编号，手动录入不传。纠错时固定原范围和来源，保存后通知父页面刷新。
const props = defineProps<{
  scope: MemoryScope
  entry?: MemoryEntry
  sourceRunId?: MemoryId
  sourceReplyId?: MemoryId
}>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const store = useUserStore()
const shared = computed(() => props.scope === 'TENANT')
const title = computed(() => (props.entry ? '修正' : shared.value ? '发布' : '添加') + (shared.value ? '租户事实' : '个人偏好'))
const origin = computed(() => shared.value ? '' : memorySourceLabel(props.entry ?? props))
const content = ref('')
const keyword = ref('')
const days = ref<number | undefined>(30)
const confirmed = ref(false)
const saving = ref(false)
const state = ref<'idle' | 'loading' | 'suggested' | 'empty' | 'failed'>('idle')
const fromAnswer = computed(() => !shared.value && !props.entry
  && (props.sourceRunId != null || props.sourceReplyId != null))
const canSave = computed(() => hasPermission('ai:memory:use') && (!shared.value || hasPermission('ai:memory:publish'))
  && (!fromAnswer.value || canSuggestMemory(props)))
const ready = computed(() => canSave.value && state.value !== 'loading' && confirmed.value && !!content.value.trim()
  && (!shared.value || !!keyword.value.trim()) && !!days.value && days.value >= 1 && days.value <= 365)
let sequence = 0

watch([visible, () => props.entry, () => props.scope, () => props.sourceRunId, () => props.sourceReplyId], () => {
  sequence++
  state.value = 'idle'
  content.value = props.entry?.content || ''
  keyword.value = props.entry?.keyword || ''
  days.value = 30
  confirmed.value = false
  // 管理页手动新增、修正已有条目（含带来源的条目）和发布租户事实都不调用模型。
  if (visible.value && fromAnswer.value) void suggest()
}, { immediate: true })
// 任何内容变化都要重新确认，不能沿用上一个版本的授权。
watch([content, keyword, days], () => { confirmed.value = false }, { flush: 'sync' })
watch([() => store.tenantId, () => store.userInfo?.userId, canSave], () => {
  sequence++
  visible.value = false
  content.value = keyword.value = ''
})
onBeforeUnmount(() => { sequence++ })

// 用户可直接开始输入，中文输入法组词期间也不能让迟到的建议覆盖手动内容。
function manualInput() {
  if (state.value === 'loading') sequence++
  if (state.value !== 'suggested') state.value = 'idle'
}

// 只接受仍属于当前弹窗和来源的建议。重试、关闭、切换身份或手动输入都会使旧请求失效。
async function suggest() {
  if (!visible.value || !canSave.value || !fromAnswer.value || state.value === 'loading') return
  const token = ++sequence
  state.value = 'loading'
  confirmed.value = false
  try {
    const draft = props.sourceReplyId != null
      ? await memoryApi.suggestReply(props.sourceReplyId)
      : await memoryApi.suggest(props.sourceRunId!)
    if (token !== sequence) return
    content.value = draft.content
    keyword.value = draft.keyword
    state.value = draft.content ? 'suggested' : 'empty'
  } catch {
    if (token === sequence) state.value = 'failed'
  }
}

// 始终以用户最后一次核对的表单为准，生成建议本身不触发保存。
async function save() {
  if (!visible.value || !ready.value || !days.value || saving.value) return
  const token = sequence
  saving.value = true
  try {
    await memoryApi.save(props.scope, {
      content: content.value.trim(), keyword: keyword.value.trim(), validDays: days.value,
      revision: props.entry?.revision ?? 0, confirmed: confirmed.value,
      sourceRunId: fromAnswer.value ? props.sourceRunId ?? null : null,
      sourceReplyId: fromAnswer.value ? props.sourceReplyId ?? null : null
    }, props.entry?.id)
    if (token !== sequence) return
    ElMessage.success(shared.value ? '租户事实已发布' : '个人偏好已保存，可在长期记忆中管理')
    visible.value = false
    emit('success')
  } catch {
    // 请求层提示失败原因，保留输入供用户核对。
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.memory-form { margin-top: 18px; }
.note, .origin { font-size: 13px; line-height: 1.5; margin: 6px 0 0; color: var(--el-text-color-secondary); }
.origin { display: flex; flex-wrap: wrap; align-items: center; gap: 4px 8px; margin-top: 12px; overflow-wrap: anywhere; }
.extracting { display: inline-flex; align-items: center; gap: 4px; color: var(--el-color-primary); }
.duration { margin: 4px 0 4px 10px; }
.consent { height: auto; white-space: normal; }
.consent :deep(.el-checkbox__label) { line-height: 1.6; }
</style>
