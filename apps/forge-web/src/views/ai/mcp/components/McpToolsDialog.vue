<template>
  <el-dialog v-model="visible" :title="row.name + ' · 工具授权'" :width="isMobile ? '94%' : '580px'"
    append-to-body :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <p v-if="!row.checkedAt">尚未测试连接。测试成功后才能发现并授权工具。</p>
    <template v-else>
      <p>仅授权可信服务的只读工具。授权后可在服务列表试查，供对话使用还需在「智能体管理 → 白名单」中单独勾选。</p>
      <div v-if="github" class="repository">
        <label for="mcp-repository">授权仓库（必填）</label>
        <el-input id="mcp-repository" v-model.trim="repository" maxlength="140" :disabled="!canManage || saving || !online"
          placeholder="所有者/仓库名，例如 github/github-mcp-server" />
        <span v-if="repository && !validRepository" class="warning">请只填 GitHub 仓库地址中 github.com/ 后的所有者和仓库名。</span>
        <!-- 格式示例本身符合仓库命名规则。提醒核对已有授权和新输入，保留用户选择同名仓库的能力。 -->
        <span v-else-if="repository.toLowerCase() === 'owner/repo'" role="alert" class="warning">
          owner/repo 是格式示例。查询会按原样发往该仓库，请核对实际的所有者和仓库名。
        </span>
        <p v-if="switchingRepo" class="warning">保存后旧仓库的工具绑定将失效，请到「智能体管理 → 白名单」重新勾选新仓库的工具。</p>
        <p v-else>本服务的 GitHub 工具仅能查询这个仓库。换仓库或撤销后重新授权，都要重新勾选 Agent 工具。</p>
      </div>
      <p v-if="!row.tools.length">连接成功，服务没有返回任何工具。</p>
      <el-checkbox-group v-model="checked" :disabled="!canManage || saving" aria-label="工具授权">
        <div v-for="tool in row.tools" :key="tool.name" class="item">
          <el-checkbox :value="tool.name" :disabled="!!tool.reason || (!online && !row.grants.includes(tool.name))">
            {{ tool.title }}
          </el-checkbox>
          <div class="detail">
            <code>{{ tool.name }}</code>
            <span v-if="tool.reason">{{ tool.reason }}</span>
            <span v-else-if="tool.name === 'workflow_callback_receipt'">授权后还要在「流程回调处理回执」中选定此服务。</span>
          </div>
        </div>
      </el-checkbox-group>
    </template>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">{{ canManage ? '取消' : '关闭' }}</el-button>
      <el-button v-if="canManage && row.checkedAt" type="primary" :disabled="!changed" :loading="saving" @click="save">
        {{ checked.length ? '保存授权' : '撤销全部授权' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { mcpApi, type McpService } from '@/api/ai/mcp'
import { useResponsive } from '@/composables/useResponsive'
import { hasPermission } from '@/directives/permission'

/** 提交已查看的服务版本、工具名称和适用的仓库，失效、未适配或疑似写工具始终不可选。 */
const props = defineProps<{ modelValue: boolean; row: McpService; online: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: []; refresh: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const checked = ref([...props.row.grants])
const canManage = computed(() => hasPermission('ai:mcp:manage'))
const saving = ref(false)
const original = props.row.tools.find(tool => tool.form?.repository)?.form?.repository ?? ''
const repository = ref(original)
const github = computed(() => props.row.tools.some(tool => tool.form?.github && checked.value.includes(tool.name)))
const validRepository = computed(() => /^[a-zA-Z0-9][a-zA-Z0-9-]{0,38}\/[a-zA-Z0-9_.-]{1,100}$/.test(repository.value)
  && !/\/\.{1,2}$/.test(repository.value))
// 仓库参与后端工具编码的计算。仅在已有授权换仓时提醒重新绑定，首次授权和撤销不受影响。
const switchingRepo = computed(() => github.value && !!original && validRepository.value && repository.value !== original)
const changed = computed(() => {
  if (github.value && !validRepository.value) return false
  return (github.value && repository.value !== original) || checked.value.length !== props.row.grants.length
    || checked.value.some(name => !props.row.grants.includes(name))
})
let disposed = false

async function save() {
  if (!canManage.value || saving.value || !changed.value) return
  saving.value = true
  try {
    if (github.value) await mcpApi.grant(props.row, checked.value, repository.value)
    else await mcpApi.grant(props.row, checked.value)
    if (disposed) return
    if (switchingRepo.value) ElMessage.success('仓库已更换，请到「智能体管理 → 白名单」重新勾选工具')
    else ElMessage.success(checked.value.length ? '工具授权已更新' : '已撤销全部工具授权')
    visible.value = false
    emit('success')
  } catch {
    if (disposed) return
    visible.value = false
    emit('refresh')
  } finally {
    saving.value = false
  }
}
onBeforeUnmount(() => { disposed = true })
</script>

<style scoped>
p, .detail { font-size: 13px; color: var(--el-text-color-secondary); line-height: 1.6; margin: 0 0 10px; }
.warning { font-size: 13px; color: var(--el-color-danger); }
.repository { display: grid; gap: 6px; }
.item { border-top: 1px solid var(--el-border-color-lighter); padding-top: 6px; }
.detail { margin-left: 23px; display: flex; flex-direction: column; overflow-wrap: anywhere; }
</style>
