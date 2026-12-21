<template>
  <el-dialog v-model="visible" :title="row ? '编辑服务身份' : '新建服务身份'" width="min(580px, 94vw)"
    append-to-body align-center destroy-on-close :close-on-click-modal="false" :show-close="!saving" :close-on-press-escape="!saving">
    <el-form class="identity-form" label-position="top" :disabled="saving" @submit.prevent="save">
      <div class="fields">
        <el-form-item label="身份名称" required>
          <el-input v-model="name" placeholder="例如研发项目日报" maxlength="80" />
        </el-form-item>
        <el-form-item label="每日调用上限" required>
          <el-input-number v-model="limit" :min="1" :max="100" :precision="0" controls-position="right" aria-label="每日调用上限" />
        </el-form-item>
      </div>
      <p class="note">按上海时间 0 点重置，每个身份每天 1 至 100 次。修改额度或重新启用不会清零。</p>
      <div class="section">
        <strong>GitHub 只读工具</strong>
        <span>已选 {{ selected.length }} / 3</span>
      </div>
      <p class="note">仅可选择同一公开仓库的列表查询，每种工具限一个服务。服务修改或重新授权后须重新勾选。</p>
      <el-alert v-if="row?.invalidCount" :closable="false" type="warning"
        :title="row.invalidCount + ' 项原授权已失效，保存时将移除。请重新核对所选工具。'" />
      <div v-if="options.length" class="catalog">
        <div v-for="option in options" :key="option.binding.code" class="option"
          :class="{ unavailable: blocked(option), checked: selected.includes(option.binding.code) }"
          @click="!saving && !blocked(option) && toggle(option.binding.code)">
          <el-checkbox :model-value="selected.includes(option.binding.code)" :disabled="blocked(option)" :aria-label="option.title"
            @click.stop @change="toggle(option.binding.code)">
            <span class="option-title">{{ option.title }}</span>
          </el-checkbox>
          <span class="source">{{ option.repository }} · {{ option.serviceName }}</span>
          <span v-if="option.authenticatedVerification" class="token">使用服务令牌核验</span>
        </div>
      </div>
      <el-alert v-else type="info" :closable="false"
        :title="online ? '请先在 MCP 工具中授权 GitHub 列表查询，并开启公开仓库免审批。' : '部署环境已关闭 MCP，当前只能保存停用的身份。'" />
      <div class="enable">
        <div>
          <strong>启用服务身份</strong>
          <p class="note">允许在授权范围内免审批查询。保存不会发起查询或启动定时任务。</p>
          <p v-if="row" class="note">保存后版本会更新。已绑定的岗位需重新选择身份，旧版本的结果将不可读。</p>
        </div>
        <el-switch v-model="enabled" aria-label="启用服务身份" :disabled="!enabled && !selected.length" />
      </div>
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!valid" @click="save">保存身份</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { botIdentityApi, type BotIdentity, type BotToolOption } from '@/api/ai/botIdentity'

/** 每次打开创建一份独立草稿。仅按工具编码和服务版本同时匹配的快照回填，不按同名工具猜测授权。 */
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row?: BotIdentity; options: BotToolOption[]; online: boolean }>()
const emit = defineEmits<{ success: [] }>()
const name = ref(props.row?.name ?? '')
const limit = ref<number | undefined>(props.row?.dailyLimit ?? 10)
const enabled = ref(props.row?.enabled ?? false)
const selected = ref(props.options.filter(o => props.row?.bindings.some(b =>
  b.code === o.binding.code && b.serviceRevision === o.binding.serviceRevision)).map(o => o.binding.code))
const choices = computed(() => props.options.filter(o => selected.value.includes(o.binding.code)))
const saving = ref(false)
let active = true
onBeforeUnmount(() => { active = false })

// 取消最后一项时同步关闭，不允许空授权启用。重新勾选时仍需显式打开开关。
watch(selected, codes => { if (!codes.length) enabled.value = false }, { immediate: true })
const valid = computed(() => !!name.value.trim() && limit.value != null && limit.value >= 1 && limit.value <= 100
  && (!enabled.value || choices.value.length > 0) && choices.value.length <= 3)

function toggle(code: string) {
  selected.value = selected.value.includes(code) ? selected.value.filter(item => item !== code) : [...selected.value, code]
}

function blocked(option: BotToolOption) {
  return !selected.value.includes(option.binding.code)
    && choices.value.some(o => o.repository !== option.repository || o.toolName === option.toolName)
}

async function save() {
  if (!active || !visible.value || !valid.value || saving.value || limit.value == null) return
  saving.value = true
  try {
    await botIdentityApi.save(props.row?.id, {
      name: name.value.trim(), dailyLimit: limit.value, enabled: enabled.value, revision: props.row?.revision ?? 0,
      bindings: choices.value.map(option => option.binding)
    })
    if (!active) return
    ElMessage.success('已保存服务身份')
    visible.value = false
    emit('success')
  } catch {
    // 请求层已提示错误，保留草稿供管理员核对。
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
/* 保留标题和操作区。小屏只滚动表单，避免目录和表单两层滚动。 */
.identity-form { max-height: calc(100dvh - 152px); overflow-y: auto; }
.fields { display: grid; grid-template-columns: minmax(0, 1fr) 145px; gap: 16px; }
.fields :deep(.el-form-item) { margin-bottom: 6px; }
.fields :deep(.el-input-number) { width: 100%; }
.note, .source, .token { color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.6; margin: 3px 0; }
.section, .enable { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-top: 18px; }
.section span { color: var(--el-text-color-secondary); font-size: 13px; }
.catalog { max-height: min(32vh, 300px); overflow-y: auto; margin-top: 10px; display: grid; gap: 6px; }
.option { display: grid; grid-template-columns: 1fr auto; align-items: center; padding: 7px 12px; cursor: pointer;
  border: 1px solid var(--el-border-color-lighter); border-radius: 6px; }
.option .el-checkbox { height: 24px; grid-column: 1 / -1; }
.option-title { font-weight: 600; }
.source { padding-left: 22px; overflow-wrap: anywhere; }
.token { margin-left: 8px; }
.checked { border-color: var(--el-color-primary-light-5); background: var(--el-color-primary-light-9); }
.unavailable { opacity: .65; cursor: not-allowed; }
.enable { border-top: 1px solid var(--el-border-color-lighter); padding-top: 12px; }
.el-alert { margin-top: 10px; }
@media (max-width: 480px) {
  .catalog { max-height: none; }
  .fields { grid-template-columns: 1fr; gap: 4px; }
  .option { grid-template-columns: 1fr; }
  .token { padding-left: 22px; margin: 0; }
}
</style>
