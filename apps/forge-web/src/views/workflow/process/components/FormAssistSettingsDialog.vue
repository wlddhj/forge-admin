<template>
  <el-dialog v-model="visible" title="AI 填表设置" width="520px" class="dialog-form-responsive" :close-on-click-modal="false">
    <section v-loading="loading" class="settings">
      <strong>{{ row.name }}</strong>
      <p>勾选后，申请人可在发起时提取这些字段。模型会收到申请说明、字段名称和可用选项，请排除敏感信息。</p>
      <template v-if="settings">
        <el-alert v-if="settings.stale" title="表单已变更，原授权已失效，请重新选择。" type="warning" :closable="false" />
        <div class="selection">
          <strong>允许提取的字段</strong>
          <span>已选 {{ selected.length }} / 20</span>
          <el-button type="primary" link :disabled="!selected.length" @click="selected = []">清空</el-button>
        </div>
        <el-checkbox-group v-model="selected" class="fields" :max="20" aria-label="允许提取的字段">
          <el-checkbox
            v-for="field in settings.schema.fields" :key="field.key" :value="field.key"
            :title="field.key"
          >
            {{ field.label }}<small v-if="field.required">必填</small>
          </el-checkbox>
        </el-checkbox-group>
        <el-empty v-if="!settings.schema.fields.length" :image-size="60" description="没有可提取的静态字段" />
        <p v-if="settings.schema.skipped.length">不支持的字段包括 {{ settings.schema.skipped.join('、') }}，仍按原规则填写。</p>
        <p>清空后保存即可关闭。流程重新部署或表单变更后需重新授权。</p>
      </template>
    </section>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :disabled="!changed" :loading="saving" @click="save">保存设置</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { formAssistApi, type AssistSettings } from '@/api/workflow/form-assist'
import type { ProcessDefinition } from '@/types/workflow'

// 仅接受当前部署的行，关闭即由父组件卸载。保存成功后刷新流程列表。
const props = defineProps<{ modelValue: boolean; row: ProcessDefinition }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const loading = ref(false)
const saving = ref(false)
const settings = ref<AssistSettings>()
const selected = ref<string[]>([])
const changed = computed(() => {
  const current = settings.value
  return current && (current.stale || selected.value.length !== current.selected.length ||
    selected.value.some(key => !current.selected.includes(key)))
})

watch(visible, async (open, _, onCleanup) => {
  if (!open) return
  let active = true
  onCleanup(() => { active = false })
  loading.value = true
  try {
    const data = await formAssistApi.settings(props.row.id)
    if (!active) return
    settings.value = data
    selected.value = [...data.selected]
  } catch {
    if (active) visible.value = false
  } finally {
    loading.value = false
  }
}, { immediate: true })

async function save() {
  if (!settings.value || !changed.value || saving.value) return
  saving.value = true
  try {
    await formAssistApi.configure(props.row.id, settings.value.version, selected.value)
    ElMessage.success(selected.value.length ? '已更新填表范围' : '已关闭 AI 填表')
    visible.value = false
    emit('success')
  } catch {
    // 统一请求层提示版本冲突，保留选择便于核对。
  } finally {
    saving.value = false
  }
}
</script>

<style scoped lang="scss">
.settings {
  min-height: 120px;
  overflow-wrap: anywhere;

  p, small { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
  small { margin-left: 6px; font-size: 12px; }
}
.selection {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 0 6px;

  span { flex: 1; color: var(--el-text-color-secondary); font-size: 13px; }
}
.fields {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(100%, 186px), 1fr));
  max-height: 34vh;
  overflow: auto;
  border-block: 1px solid var(--el-border-color-lighter);

  :deep(.el-checkbox__label) { white-space: normal; }
  .el-checkbox { min-height: 36px; height: auto; margin-right: 8px; }
}
</style>
