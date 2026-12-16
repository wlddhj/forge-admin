<template>
  <el-dialog v-model="visible" :title="title" width="640px" class="dialog-form-responsive"
    append-to-body destroy-on-close :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <template v-if="asking">
      <el-alert title="需求将发送给模型，请勿填写个人信息、业务原文或凭据。" type="warning" show-icon :closable="false" />
      <el-form label-position="top" class="draft" @submit.prevent>
        <el-form-item label="希望这个技能帮你做什么？" required>
          <el-input v-model="goal" type="textarea" :rows="6" maxlength="1000" show-word-limit :disabled="generating"
            placeholder="例如，每周汇总流程积压情况。对比本周与上周的待办量，列出异常和下一步建议，缺少数据时标明待核实事项。" />
        </el-form-item>
      </el-form>
      <p class="note">
        {{ previewId
          ? '重新生成成功后会替换当前草稿，包括已手动修改的内容。'
          : '描述使用场景、处理步骤和预期结果。生成后可以编辑，确认保存才会创建技能。' }}
      </p>
      <el-alert v-if="error" type="error" :title="error" show-icon :closable="false" />
    </template>
    <template v-else>
      <el-alert :title="tenant ? '该技能只供当前租户使用。试跑前请确认内容已脱敏。' : '平台技能由所有租户共用，请勿填写个人信息、业务原文或凭据。'" type="warning" show-icon :closable="false" />
      <p v-if="previewId" class="note">由技能创建助手生成（运行 #{{ previewId }}）。请核对内容，编码在保存后不可修改。</p>
    </template>
    <el-form v-if="!asking" ref="formRef" :model="form" :rules="rules" label-position="top" class="draft" @submit.prevent>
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
      <template v-if="asking">
        <el-button v-if="previewId" :disabled="generating" @click="asking = false">返回草稿</el-button>
        <el-button type="primary" :disabled="!goal.trim()" :loading="generating" @click="generate">
          {{ generating ? '正在生成' : previewId ? '重新生成' : '生成草稿' }}
        </el-button>
      </template>
      <template v-else>
        <el-button v-if="previewId" :disabled="saving" @click="adjustGoal">调整需求</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存草稿</el-button>
      </template>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import type { SkillId, SkillDetail, SkillDraft, SkillVersion } from '@/api/ai/skill'
import { useSkillCenter } from '../useSkillCenter'

const { tenant, skillApi } = useSkillCenter()

/** 未传 detail 时新建，ai 仅用于新建前起草。source 用于复制历史版本，仍以当前工作稿的修订号保存。 */
const props = defineProps<{ modelValue: boolean; detail?: SkillDetail; source?: SkillVersion; ai?: boolean }>()
/** 仅保存成功后回传技能编号，父页面据此打开或刷新详情。 */
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [id: SkillId] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const formRef = ref<FormInstance>()
const saving = ref(false)
const asking = ref(false)
const generating = ref(false)
const goal = ref('')
const error = ref('')
const previewId = ref<SkillId>()
const title = computed(() => {
  if (props.detail) return '编辑工作稿'
  if (asking.value) return tenant ? 'AI 创建私有技能' : 'AI 创建平台技能'
  return tenant ? '新建私有技能' : '新建平台技能'
})
let session = 0
const form = reactive<SkillDraft>({ code: '', name: '', description: '', instructions: '', revision: 0 })
const rules: FormRules<SkillDraft> = {
  code: [{ required: true, pattern: /^[a-z][a-z0-9-]{1,47}$/, message: '请输入 2 至 48 位小写字母、数字或连字符，首位为字母' }],
  name: [{ required: true, whitespace: true, message: '请填写技能名称' }],
  description: [{ required: true, whitespace: true, message: '请说明适用场景' }],
  instructions: [{ required: true, whitespace: true, message: '请填写方法说明' }]
}

watch(() => props.modelValue, async open => {
  // 允许在模型运行中关闭，迟到的结果不能写入下一次打开的表单。
  session++
  generating.value = false
  previewId.value = undefined
  error.value = ''
  goal.value = ''
  if (!open) return
  asking.value = !!props.ai && !props.detail
  const row = props.detail?.skill
  form.code = row?.code ?? ''
  form.revision = row?.revision ?? 0
  form.name = props.source?.name ?? row?.name ?? ''
  form.description = props.source?.description ?? row?.description ?? ''
  form.instructions = props.source?.instructions ?? props.detail?.instructions ?? ''
  await nextTick()
  formRef.value?.clearValidate()
}, { immediate: true })

function adjustGoal() {
  error.value = ''
  asking.value = true
}

async function generate() {
  const input = goal.value.trim()
  if (!asking.value || generating.value || !input || input.length > 1000) return
  const current = session
  generating.value = true
  error.value = ''
  try {
    const result = await skillApi.generate(input)
    if (current !== session) return
    if (result.status !== 'SUCCEEDED' || !result.value) {
      error.value = (result.failureReason || '未能生成有效的技能草稿，请调整需求后重试') + '（运行 #' + result.runId + '）'
      return
    }
    // 只在通过验收时替换四个可编辑字段，修订号固定为新建值。失败时保留上一份草稿和人工修改。
    const { code, name, description, instructions } = result.value
    Object.assign(form, { code, name, description, instructions, revision: 0 })
    previewId.value = result.runId
    asking.value = false
  } catch {
    // 请求错误由拦截器提示，保留当前需求以便重试。
  } finally {
    if (current === session) generating.value = false
  }
}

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
.note { font-size: 13px; line-height: 1.6; color: var(--el-text-color-secondary); }
</style>
