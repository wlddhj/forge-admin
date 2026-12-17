<template>
  <el-dialog v-model="visible" :title="title" width="min(530px, 94%)" append-to-body align-center
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <strong>{{ method.title }}</strong>
    <p>{{ method.description }}</p>
    <div class="steps">{{ method.instructions }}</div>
    <p v-if="action === 'share'">
      来源运行 #{{ method.runId }}。当前租户的审阅人会看到运行编号和以上方法，原对话、个人偏好和工具参数不会随候选分享。
    </p>
    <p v-else-if="action === 'apply'">
      租户需先发布原稿并完成版本评测。授权后，平台将收到以上通用方法及配对评测的样本数、两组通过数。平台可独立审核、发布并分发给其他租户。授权前可撤回，授权后无法收回已生成的副本。
    </p>
    <p v-else-if="action === 'remove'">仅从个人列表删除，已确认分享的租户候选和贡献记录仍保留。</p>
    <p v-else>撤回后保留处理记录，{{ action === 'cancel' ? '不会生成平台副本，' : '' }}不能重复提交。</p>
    <el-checkbox v-if="needsConsent" v-model="agreed" :disabled="saving">
      {{ action === 'apply' ? '我已核对以上内容，另行同意将通用方法贡献给平台' : '我已验收原回答，并同意分享给当前租户' }}
    </el-checkbox>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button :type="needsConsent ? 'primary' : 'danger'" :loading="saving"
        :disabled="needsConsent && !agreed" @click="confirm">
        确认{{ title }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { experienceApi, type Experience } from '@/api/ai/experience'
import { contributionApi, methodApi, type PersonalMethod } from '@/api/ai/experiencePlus'

const titles = {
  share: '提交租户候选', apply: '申请贡献给平台', remove: '删除个人方法', withdraw: '撤回候选', cancel: '撤回贡献'
}
const props = defineProps<{
  action: keyof typeof titles
  method: PersonalMethod | Experience
  requestId?: string | number | null
}>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [showShares: boolean] }>()
const title = computed(() => titles[props.action])
const needsConsent = computed(() => props.action === 'share' || props.action === 'apply')
const saving = ref(false)
const agreed = ref(false)
let active = true

// 每次确认仅执行一种操作，改变受众时单独确认，不能继承上一次勾选。
async function confirm() {
  const { action, method, requestId } = props
  if (!method.id || saving.value || !visible.value || (needsConsent.value && !agreed.value)) return
  saving.value = true
  try {
    if (action === 'share') await experienceApi.submit(method.runId, method.fingerprint)
    else if (action === 'remove') await methodApi.remove(method.id)
    else if (action === 'apply') await contributionApi.apply(method.id, method.fingerprint)
    else if (action === 'withdraw') await experienceApi.withdraw(method.id)
    else if (requestId) await contributionApi.withdraw(requestId)
    else return
    if (!active) return
    ElMessage.success(action === 'share' ? '请在「我的分享」查看候选状态' : title.value + '成功')
    visible.value = false
    emit('success', action !== 'remove')
  } catch {
    // 请求层展示具体原因，保留待确认内容。
  } finally {
    saving.value = false
  }
}

onBeforeUnmount(() => { active = false })
</script>

<style scoped>
.steps { background: var(--el-fill-color-light); border-radius: 6px; padding: 12px; white-space: pre-wrap; }
p, .steps { line-height: 1.75; overflow-wrap: anywhere; }
.el-checkbox { white-space: normal; height: auto; line-height: 1.6; }
</style>
