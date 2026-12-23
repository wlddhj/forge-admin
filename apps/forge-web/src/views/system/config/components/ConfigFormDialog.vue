<template>
  <el-dialog v-model="visible" :title="row ? '编辑配置' : '新增配置'" width="500px" class="dialog-form-responsive">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="100px">
      <el-form-item label="配置名称" prop="configName">
        <el-input v-model="formData.configName" placeholder="请输入配置名称" />
      </el-form-item>
      <el-form-item label="配置键" prop="configKey">
        <el-input v-model="formData.configKey" placeholder="请输入配置键" />
      </el-form-item>
      <el-form-item label="配置类型">
        <el-select v-model="formData.configType" style="width: 100%" @change="adaptConfigValue">
          <el-option
            v-for="item in configTypeOptions"
            :key="item.dictValue"
            :label="item.dictLabel"
            :value="item.dictValue"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="配置值">
        <el-switch
          v-if="formData.configType === 'boolean'"
          v-model="formData.configValue"
          active-value="true"
          inactive-value="false"
          inline-prompt active-text="开" inactive-text="关"
        />
        <el-input-number
          v-else-if="formData.configType === 'number'"
          v-model="numberValue"
          controls-position="right"
          align="left"
          placeholder="请输入配置值"
          style="width: 100%"
        />
        <!-- 文本和 JSON 均保留原文，包括换行和缩进。 -->
        <el-input v-else v-model="formData.configValue" type="textarea" :rows="2" placeholder="请输入配置值" />
      </el-form-item>
      <el-form-item label="配置分组">
        <el-input v-model="formData.configGroup" placeholder="请输入配置分组" />
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="formData.remark" type="textarea" :rows="2" placeholder="请输入备注" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { addConfig, updateConfig } from '@/api/system'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import type { Config } from '@/types/system'

const props = defineProps<{
  modelValue: boolean
  /** 编辑时传列表行，新增时传 null。 */
  row: Config | null
}>()
const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  /** 保存成功后通知父页刷新配置和分组。 */
  (e: 'success'): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (value) => emit('update:modelValue', value)
})
const { dictData: configTypeOptions } = useDict(DICT_TYPE.SYS_CONFIG_TYPE)
const formRef = ref<FormInstance>()
const submitting = ref(false)
const formRules: FormRules = {
  configName: [{ required: true, message: '请输入配置名称', trigger: 'blur' }],
  configKey: [{ required: true, message: '请输入配置键', trigger: 'blur' }]
}

// 只复制可编辑字段，取消时不影响列表，提交时也不携带内置标记和创建时间。
function createForm(row: Config | null) {
  return {
    configName: row?.configName ?? '',
    configKey: row?.configKey ?? '',
    configType: row?.configType ?? 'text',
    configValue: row?.configValue ?? '',
    configGroup: row?.configGroup ?? 'system',
    remark: row?.remark ?? ''
  }
}

const formData = ref(createForm(null))

// 接口始终收发字符串。数字框清空时保留空值，避免 Number('') 将其改为 0。
const numberValue = computed<number | null>({
  get() {
    const value = formData.value.configValue.trim()
    return value && Number.isFinite(Number(value)) ? Number(value) : null
  },
  set(value) {
    formData.value.configValue = value == null ? '' : String(value)
  }
})

// 回显和切换类型时保留兼容值，避免提交控件中看不见的旧文本。
function adaptConfigValue() {
  const form = formData.value
  if (form.configType === 'boolean') {
    // 从数字切换到布尔时，1 表示开启。开关和提交值统一使用小写字符串。
    const value = form.configValue.trim().toLowerCase()
    form.configValue = value === 'true' || value === '1' ? 'true' : 'false'
  } else if (form.configType === 'number' && numberValue.value === null) {
    form.configValue = ''
  }
}

watch([() => props.modelValue, () => props.row], ([open, row]) => {
  if (!open) return
  formData.value = createForm(row)
  adaptConfigValue()
  nextTick(() => formRef.value?.clearValidate())
}, { immediate: true })

async function handleSubmit() {
  if (!formRef.value || submitting.value) return
  if (!await formRef.value.validate().catch(() => false)) return
  submitting.value = true
  try {
    if (props.row) {
      await updateConfig({ id: props.row.id, ...formData.value })
      ElMessage.success('更新成功')
    } else {
      await addConfig({ ...formData.value })
      ElMessage.success('新增成功')
    }
    visible.value = false
    emit('success')
  } finally {
    submitting.value = false
  }
}
</script>
