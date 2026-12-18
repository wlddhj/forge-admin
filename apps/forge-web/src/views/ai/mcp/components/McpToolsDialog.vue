<template>
  <el-dialog v-model="visible" :title="row.name + ' · 工具授权'" :width="isMobile ? '94%' : '550px'"
    append-to-body :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <p v-if="!row.checkedAt">尚未测试连接。测试成功后才能发现并授权工具。</p>
    <template v-else>
      <p>只允许使用已适配的只读工具。勾选汇总工具后，有查询权限的用户可以手动查询本租户数据。</p>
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

/** 仅提交已查看的服务版本和工具名称，失效、未适配或疑似写工具始终不可选。 */
const props = defineProps<{ modelValue: boolean; row: McpService; online: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: []; refresh: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const checked = ref([...props.row.grants])
const canManage = computed(() => hasPermission('ai:mcp:manage'))
const saving = ref(false)
const changed = computed(() => checked.value.length !== props.row.grants.length
  || checked.value.some(name => !props.row.grants.includes(name)))
let disposed = false

async function save() {
  if (!canManage.value || saving.value || !changed.value) return
  saving.value = true
  try {
    await mcpApi.grant(props.row, checked.value)
    if (disposed) return
    ElMessage.success(checked.value.length ? '工具授权已更新' : '已撤销全部工具授权')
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
.item { border-top: 1px solid var(--el-border-color-lighter); padding-top: 6px; }
.detail { margin-left: 23px; display: flex; flex-direction: column; overflow-wrap: anywhere; }
</style>
