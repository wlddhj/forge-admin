<template>
  <el-dialog v-model="visible" :title="rollback ? '回退试点' : '确认租户试点'" width="500px" :fullscreen="isMobile"
    append-to-body :close-on-click-modal="false">
    <el-alert type="warning" :closable="false"
      :title="rollback ? '恢复原配置，保留本次试点记录' : '当前租户的新请求将使用候选配置'"
      description="只影响所选 Agent 的新请求，已启动的运行沿用原快照。" />
    <el-form label-position="top" @submit.prevent="submit">
      <el-form-item label="试点租户" required>
        <el-select v-model="tenant" placeholder="请选择当前租户">
          <el-option :value="current" :label="current" />
        </el-select>
      </el-form-item>
      <el-form-item label="评测目标" required>
        <el-select v-model="agent" placeholder="请选择评测通过的 Agent">
          <el-option :value="report.batch.agentId" :label="report.plan.agentName + ' #' + report.batch.agentId" />
        </el-select>
      </el-form-item>
      <el-form-item :label="rollback ? '回退原因' : '试点依据'" required>
        <el-input v-model="note" type="textarea" :rows="3" show-word-limit maxlength="300" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!agent || tenant !== current || !note.trim()" @click="submit">
        {{ rollback ? '确认回退' : '确认试点' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useResponsive } from '@/composables/useResponsive'
import { useUserStore } from '@/stores/user'
import { evaluationApi, type Report } from '@/api/ai/evaluation'

defineOptions({ name: 'PilotDialog' })
const props = defineProps<{ report: Report; rollback: boolean }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const { isMobile } = useResponsive()
const user = useUserStore()
const current = computed(() => user.tenantId ? '当前租户 #' + user.tenantId : '当前单租户')
const agent = ref('')
const tenant = ref('')
const note = ref('')
const saving = ref(false)

/** 租户仅供二次核对，服务端从登录上下文读取，禁止通过表单指定其他租户。 */
async function submit() {
  if (saving.value || tenant.value !== current.value || !agent.value || !note.value.trim()) return
  saving.value = true
  try {
    await evaluationApi.pilot(props.report.batch.id, props.rollback, agent.value, props.report.plan.fingerprint, note.value.trim())
    ElMessage.success(props.rollback ? '已回退试点' : '试点已生效')
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.el-form { margin-top: 16px; }
</style>
