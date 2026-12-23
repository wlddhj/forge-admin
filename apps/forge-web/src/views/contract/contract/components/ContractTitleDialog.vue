<template>
  <el-dialog v-model="visible" title="AI 标题建议" width="min(440px, 94vw)" :close-on-click-modal="false"
    :show-close="!busy" :close-on-press-escape="!busy">
    <p>可补充项目、采购标的或服务名称。留空时使用草稿中的信息。</p>
    <el-input v-model="topic" maxlength="60" show-word-limit :disabled="busy"
      placeholder="例如，三楼会议室桌椅采购" @keyup.enter="generate" />
    <template #footer>
      <el-button :disabled="busy" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="busy" @click="generate">生成建议</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { contractApi } from '@/api/contract/contract'
import { useBusinessAiStore } from '@/stores/businessAi'

// 每次打开为一份已保存的草稿创建独立会话，入口撤下时不关闭其他业务确认框。
const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ contractId: string }>()
const entry = useBusinessAiStore()
const topic = ref('')
const busy = ref(false)
let disposed = false
onBeforeUnmount(() => { disposed = true })

async function generate() {
  if (disposed || busy.value || !entry.enabled) return
  busy.value = true
  try {
    const run = await contractApi.proposeTitle(props.contractId, topic.value.trim())
    if (disposed || !entry.enabled) return
    visible.value = false
    if (run.status === 'WAITING_APPROVAL') {
      ElMessage.success(`建议已提交，合同创建人可在「我的 Agent 待办」确认。运行 #${run.runId}`)
    } else if (run.status === 'SUCCEEDED') {
      ElMessage.info('没有需要提交的标题变更')
    } else if (run.status === 'INVALID_OUTPUT') {
      ElMessage.warning(`模型返回的标题未通过校验，本次未生成审批待办。运行 #${run.runId}`)
    } else {
      ElMessage.warning(`生成建议失败，请查看运行 #${run.runId}`)
    }
  } catch {
    // 请求层提示失败，保留本轮补充的主题供修正。
  } finally {
    busy.value = false
  }
}
</script>
