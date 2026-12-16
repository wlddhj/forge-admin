<template>
  <el-dialog v-model="visible" :title="detail ? '编辑工作稿' : tenant ? '新建私有技能' : '新建平台技能'" width="640px" class="dialog-form-responsive"
    append-to-body destroy-on-close :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <el-alert :title="tenant ? '该技能只供当前租户使用。试跑前请确认内容已脱敏。' : '平台技能由所有租户共用，请勿填写个人信息、业务原文或凭据。'" type="warning" show-icon :closable="false" />
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top" class="draft" @submit.prevent>
      <el-form-item label="技能编码" prop="code">
        <el-input v-model.trim="form.code" :disabled="!!detail" maxlength="48" placeholder="例如 process-check，创建后不可修改" />
      </el-form-item>
      <el-form-item label="技能名称" prop="name">
        <el-input v-model.trim="form.name" maxlength="80" show-word-limit placeholder="例如 流程积压巡检" />
      </el-form-item>
      <el-form-item label="适用场景" prop="description">
        <el-input v-model.trim="form.description" type="textarea" :rows="2" maxlength="240" show-word-limit />
      </el-form-item>
      <el-form-item label="方法说明" prop="instructions">
        <el-input v-model="form.instructions" type="textarea" :rows="9" maxlength="800" show-word-limit
          placeholder="按步骤说明如何处理材料、核对结果和表达结论。仅支持文本和列表，禁止模板、链接和外部资源。" />
      </el-form-item>
    </el-form>
    <small v-if="detail">保存后需要重新试跑和审核，已发布版本不受影响。</small>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="save">保存草稿</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import type { SkillId, SkillDetail, SkillDraft, SkillVersion } from '@/api/ai/skill'
import { useSkillCenter } from '../useSkillCenter'

const { tenant, skillApi } = useSkillCenter()

/** 未传 detail 时新建。source 用于复制历史版本，仍以当前工作稿的修订号保存。 */
const props = defineProps<{ modelValue: boolean; detail?: SkillDetail; source?: SkillVersion }>()
/** 仅保存成功后回传技能编号，父页面据此打开或刷新详情。 */
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [id: SkillId] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const formRef = ref<FormInstance>()
const saving = ref(false)
const form = reactive<SkillDraft>({ code: '', name: '', description: '', instructions: '', revision: 0 })
const rules: FormRules<SkillDraft> = {
  code: [{ required: true, pattern: /^[a-z][a-z0-9-]{1,47}$/, message: '请输入 2 至 48 位小写字母、数字或连字符，首位为字母' }],
  name: [{ required: true, whitespace: true, message: '请填写技能名称' }],
  description: [{ required: true, whitespace: true, message: '请说明适用场景' }],
  instructions: [{ required: true, whitespace: true, message: '请填写方法说明' }]
}

watch(() => props.modelValue, async open => {
  if (!open) return
  const row = props.detail?.skill
  form.code = row?.code ?? ''
  form.revision = row?.revision ?? 0
  form.name = props.source?.name ?? row?.name ?? ''
  form.description = props.source?.description ?? row?.description ?? ''
  form.instructions = props.source?.instructions ?? props.detail?.instructions ?? ''
  await nextTick()
  formRef.value?.clearValidate()
}, { immediate: true })

async function save() {
  if (saving.value || !(await formRef.value?.validate().catch(() => false))) return
  saving.value = true
  try {
    let id = props.detail?.skill.id
    if (id) await skillApi.edit(id, { ...form })
    else id = await skillApi.create({ ...form })
    ElMessage.success('草稿已保存')
    visible.value = false
    emit('success', id)
  } catch {
    // 并发冲突时保留编辑内容，拦截器展示错误。
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.draft { margin-top: 16px; }
</style>
