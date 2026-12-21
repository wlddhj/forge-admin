<template>
  <el-dialog v-model="visible" :title="row ? '编辑巡检岗位' : '新建巡检岗位'" width="min(560px, 95%)" align-center
    :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving" destroy-on-close>
    <el-form ref="formRef" v-loading="loading" class="bot-settings" :model="form" label-position="top" :disabled="saving">
      <el-form-item label="岗位模板" prop="templateCode" :rules="[{ required: true, message: '请选择岗位模板' }]">
        <el-select v-model="form.templateCode" :disabled="!!row" placeholder="请选择已部署的模板" @change="templateChanged">
          <el-option v-for="item in templates" :key="item.code" :label="item.name" :value="item.code" />
        </el-select>
      </el-form-item>
      <template v-if="chosen && serviceIdentity">
        <BotIdentityBinding v-if="visible" :key="chosen.code" v-model="assignment" :row="row" :supported-tools="chosen.supportedTools" />
        <p class="help identity-note">{{ chosen.description }} 每项仅查当前首条。结果仅 {{ owner }} 可查看。更换绑定后旧结果不可读。</p>
      </template>
      <section v-else-if="chosen" class="scope">
        <strong>{{ chosen.toolName }} · 只读</strong>
        <p>{{ chosen.description }} 单次最长 {{ chosen.timeoutSeconds }} 秒。{{ chosen.capabilities.reportable ? '默认只保存草稿，汇报投递前须审批。' : '结果仅本人可见。' }}</p>
        <p>负责人及执行账号为 {{ owner }}，仅本人可查看和维护。</p>
      </section>
      <el-form-item label="岗位名称" prop="botName" :rules="[{ required: true, whitespace: true, message: '请输入岗位名称' }]">
        <el-input v-model.trim="form.botName" maxlength="80" show-word-limit :placeholder="chosen ? '例如，每日' + chosen.name : '请输入岗位名称'" />
      </el-form-item>
      <div class="pair">
        <el-form-item label="首次执行（上海时间）" required>
          <el-time-picker v-model="form.firstTime" value-format="HH:mm" format="HH:mm" :clearable="false" />
        </el-form-item>
        <el-form-item label="此后每隔（小时）" required>
          <el-input-number v-model="form.intervalHours" :min="1" :max="24" :precision="0" controls-position="right" />
        </el-form-item>
      </div>
      <el-form-item label="每日运行额度（次）" required>
        <el-input-number v-model="form.dailyLimit" :min="1" :max="100" :precision="0" controls-position="right" />
        <p class="help">手动、周期和重试共用。按 Agent 启动次数计，上海时间零点重置。</p>
      </el-form-item>
      <el-checkbox v-model="quiet">设置静默时段</el-checkbox>
      <div v-if="quiet" class="pair">
        <el-form-item label="静默开始" required>
          <el-time-picker v-model="form.quietStart" value-format="HH:mm" format="HH:mm" :clearable="false" />
        </el-form-item>
        <el-form-item label="静默结束" required>
          <el-time-picker v-model="form.quietEnd" value-format="HH:mm" format="HH:mm" :clearable="false" />
        </el-form-item>
      </div>
      <p class="help">{{ quiet ? '可跨午夜，静默时段内跳过周期巡检，手动试跑不受影响。' : '保存后保持暂停，可先试跑再启用。' }}</p>
      <p v-if="error" role="alert" class="error">{{ error }}</p>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="loading || !chosen || (serviceIdentity && !assignment)" @click="save">保存岗位</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, type FormInstance } from 'element-plus'
import { botApi, type BotAssignment, type BotJob, type BotSettings, type BotTemplate } from '@/api/ai/bot'
import { useUserStore } from '@/stores/user'
import BotIdentityBinding from './BotIdentityBinding.vue'

/** 应用中心或自动化中心本次打开时，岗位接口返回的完整可选列表和卡片对应的预选编码。 */
export interface BotTemplatePreset {
  code: string
  templates: BotTemplate[]
}

// row 为空时新建，preset 只预选当前有权使用的模板。编辑保持原模板，保存成功后通知列表刷新。
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row?: BotJob; preset?: BotTemplatePreset }>()
const emit = defineEmits<{ success: [] }>()
const user = useUserStore()
const owner = computed(() => props.row?.ownerName || user.userInfo?.nickname || user.userInfo?.username || '当前用户')
const initial = (): BotSettings => ({
  botName: '', templateCode: '', revision: 0, firstTime: '09:00', intervalHours: 24,
  dailyLimit: 3, quietStart: '22:00', quietEnd: '08:00'
})
const form = reactive(initial())
const assignment = ref<BotAssignment>()
const serviceIdentity = computed(() => chosen.value?.capabilities.serviceIdentity)
let defaultName = ''
// 只更新未被用户修改的默认名称。切换回业务模板时必须丢弃未保存的授权。
function templateChanged() {
  assignment.value = undefined
  if (chosen.value && (!form.botName || form.botName === defaultName)) {
    defaultName = form.botName = chosen.value.name
  }
}
const formRef = ref<FormInstance>()
const quiet = ref(false)
const templates = ref<BotTemplate[]>([])
const chosen = computed(() => templates.value.find(item => item.code === form.templateCode))
const loading = ref(false)
const saving = ref(false)
const error = ref('')
let generation = 0

watch([visible, () => props.row], async ([open, row]) => {
  const current = ++generation
  if (!open) return
  loading.value = true
  error.value = ''
  templates.value = []
  quiet.value = !!row?.quietStart
  assignment.value = undefined
  Object.assign(form, initial())
  if (row) {
    const { botName, templateCode, firstTime, intervalHours, dailyLimit, revision } = row
    Object.assign(form, { botName, templateCode, firstTime, intervalHours, dailyLimit, revision,
      quietStart: row.quietStart || '22:00', quietEnd: row.quietEnd || '08:00' })
  }
  formRef.value?.clearValidate()
  try {
    // 卡片只决定预选项。保留同一次授权查询返回的其他模板，目标失效时不能自动切到首项。
    const preset = row ? undefined : props.preset
    const data = preset?.templates ?? await botApi.templates()
    if (current !== generation) return
    templates.value = data.filter(item => item.capabilities)
    if (!row) {
      form.templateCode = preset?.code ?? templates.value[0]?.code ?? ''
      defaultName = form.botName = chosen.value?.name ?? ''
    }
    if (!chosen.value) error.value = '没有可用的岗位模板，请检查模板部署及当前权限。'
  } catch {
    if (current === generation) error.value = '模板加载失败，请关闭后重新打开。'
  } finally {
    if (current === generation) loading.value = false
  }
}, { immediate: true })

async function save() {
  const current = generation
  if (saving.value || !chosen.value || !await formRef.value?.validate().catch(() => false)) return
  if (current !== generation || !visible.value || saving.value || (serviceIdentity.value && !assignment.value)) return
  if (!form.intervalHours || !form.dailyLimit || !form.firstTime) {
    error.value = '请填写首次执行时间、间隔和每日额度'
    return
  }
  if (quiet.value && (!form.quietStart || !form.quietEnd || form.quietStart === form.quietEnd)) {
    error.value = '请选择两个不同的静默时间'
    return
  }
  saving.value = true
  error.value = ''
  try {
    await botApi.save(props.row?.id, { ...form, ...(serviceIdentity.value ? assignment.value : {}),
      quietStart: quiet.value ? form.quietStart : null, quietEnd: quiet.value ? form.quietEnd : null })
    if (current !== generation) return
    ElMessage.success('岗位已保存，当前为暂停状态')
    visible.value = false
    emit('success')
  } catch {
    error.value = '保存失败，请检查输入。配置发生变化时请刷新后重新编辑。'
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.bot-settings { max-height: calc(100dvh - 145px); overflow-y: auto; padding: 1px 4px; }
.scope { margin: 0 0 16px; padding: 12px 14px; border-radius: 6px; background: var(--el-fill-color-light); font-size: 14px; }
.scope p, .help { width: 100%; margin: 5px 0 0; font-size: 13px; line-height: 1.6; color: var(--el-text-color-secondary); }
.pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); align-items: end; gap: 12px; }
.pair :deep(.el-date-editor), .pair :deep(.el-input-number) { width: 100%; }
.identity-note { margin: -8px 0 14px; }
.error { color: var(--el-color-danger); }
@media (max-width: 350px) {
  .pair :deep(.el-form-item__label) { font-size: 12px; }
}
</style>
