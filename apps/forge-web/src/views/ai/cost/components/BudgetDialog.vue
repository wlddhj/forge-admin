<template>
  <el-dialog v-model="visible" title="设置月预算" width="510px" append-to-body :fullscreen="isMobile" :close-on-click-modal="false">
    <strong>{{ row.modelName }}</strong>
    <p>本月已结算 {{ money(row.spent) }}，预留 {{ money(row.reserved) }}。按上海时间每月 1 日开始新账期，设置将自动沿用。</p>
    <el-form label-position="top" :disabled="saving" @submit.prevent="save">
      <el-form-item label="每月预算（元）">
        <el-input-number v-model="amount" :controls="false" :min="0.01" :precision="2" :max="99999999999.99" placeholder="留空仅计量" />
        <el-button link type="primary" @click="amount = undefined">清除限制</el-button>
      </el-form-item>
      <el-form-item label="提醒阈值" required>
        <el-input-number v-model="warning" :min="1" :max="100" :precision="0" :disabled="!amount" /> %
        <div class="tip">已结算与预留之和达到此比例时，在预算看板提醒。</div>
      </el-form-item>
      <el-form-item label="启用硬限额">
        <el-switch v-model="hard" :disabled="!amount" />
        <span class="tip">关闭时仅提醒，允许继续调用。</span>
      </el-form-item>
      <el-alert v-if="hard" type="warning" :closable="false" show-icon
        title="保存后立即生效。余额不足、缺少单价或存在未覆盖费用时，将暂停范围内的新调用。"
        description="预留按模型完整输入窗口和本次最大输出计算。已有预留和已结算费用不受影响。" />
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!!amount && !warning" @click="save">保存预算</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { costApi, type BudgetRow } from '@/api/ai/cost'
import { useResponsive } from '@/composables/useResponsive'
import { money } from '../cost'

defineOptions({ name: 'BudgetDialog' })
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ row: BudgetRow }>()
const emit = defineEmits<{ success: [] }>()
const { isMobile } = useResponsive()
const amount = ref(props.row.amount ?? undefined)
const warning = ref(props.row.warningPercent)
const hard = ref(props.row.hard)
const saving = ref(false)
watch(amount, value => { if (!value) hard.value = false })

/** 提交打开弹窗时的修订号，避免覆盖其他管理员刚保存的预算。 */
async function save() {
  if (saving.value || (amount.value && !warning.value)) return
  saving.value = true
  try {
    await costApi.budget({
      modelId: props.row.modelId, amount: amount.value ?? null,
      warningPercent: warning.value || 80, hard: !!amount.value && hard.value, revision: props.row.revision
    })
    ElMessage.success('月预算已更新')
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
p { margin: 6px 0 16px; }
p, .tip { color: var(--el-text-color-secondary); line-height: 1.6; }
.tip { font-size: 13px; }
.el-input-number ~ .tip { width: 100%; margin-top: 5px; }
.el-input-number, .el-switch { margin-right: 10px; }
</style>
