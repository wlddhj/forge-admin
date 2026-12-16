<template>
  <el-dialog v-model="visible" :title="approve ? '审核通过' : '退回修改'" width="500px" class="dialog-form-responsive"
    append-to-body destroy-on-close :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <p>{{ detail.skill.name }} · 修订 {{ detail.skill.revision }} · {{ detail.fingerprint.slice(0, 12) }}</p>
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
      <el-form-item label="审核意见与人工评测结论" prop="comment">
        <el-input v-model.trim="form.comment" type="textarea" :rows="4" maxlength="500" show-word-limit
          placeholder="说明输出质量、证据是否可靠，以及是否建议发布。" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button :type="approve ? 'primary' : 'warning'" :loading="saving" @click="review">提交审核意见</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import type { SkillDetail } from '@/api/ai/skill'
import { useSkillCenter } from '../useSkillCenter'

const { skillApi } = useSkillCenter()

/** 由详情页传入已锁定的待审修订。approve 为假表示退回。 */
const props = defineProps<{ modelValue: boolean; detail: SkillDetail; approve: boolean }>()
/** 操作完成后由详情页重查工作稿和操作记录。 */
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const formRef = ref<FormInstance>()
const saving = ref(false)
const form = reactive({ comment: '' })
const rules: FormRules = { comment: [{ required: true, whitespace: true, message: '请填写审核意见' }] }

watch(() => props.modelValue, async open => {
  if (!open) return
  form.comment = ''
  await nextTick()
  formRef.value?.clearValidate()
})

async function review() {
  if (saving.value || !(await formRef.value?.validate().catch(() => false))) return
  saving.value = true
  try {
    const { skill, fingerprint } = props.detail
    await skillApi.review(skill.id, { revision: skill.revision, fingerprint, approve: props.approve, comment: form.comment })
    ElMessage.success(props.approve ? '已通过审核，等待发布' : '已退回修改')
    visible.value = false
    emit('success')
  } catch {
    // 服务端指纹或审核人校验失败时保留意见。
  } finally {
    saving.value = false
  }
}
</script>
