<template>
  <el-dialog v-model="visible" class="mcp-grant-dialog" :width="isMobile ? '94%' : '580px'" align-center append-to-body
    :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <template #header="{ titleId, titleClass }">
      <div :id="titleId" :class="[titleClass, 'dialog-title']">
        <span :title="row.name">{{ row.name }}</span> · {{ canManage ? '工具授权' : '查看工具' }}
      </div>
    </template>
    <p v-if="!row.checkedAt">尚未测试连接。测试成功后才能发现并授权工具。</p>
    <p v-else-if="!row.tools.length">连接成功，服务没有返回任何工具。</p>
    <div v-else class="content">
      <section v-if="available.length" class="section">
        <div class="heading">
          <strong>只读工具</strong>
          <span class="count" aria-live="polite">{{ canManage ? '已选' : '已授权' }} {{ checked.length }} / {{ available.length }}</span>
        </div>
        <p v-if="!online && canManage" class="hint">外部调用已停用，仅可撤销已有授权。</p>
        <el-input v-if="available.length > 6" v-model="keyword" clearable :prefix-icon="Search"
          placeholder="搜索只读工具名称或标识" aria-label="搜索只读工具" />
        <el-checkbox-group v-model="checked" class="tools" aria-label="工具授权">
          <!-- 子项的 disabled=false 会覆盖组级禁用，需在每一项同时判断权限、提交状态和停用范围。 -->
          <el-checkbox v-for="tool in visibleTools" :key="tool.name" class="tool" :value="tool.name"
            :disabled="!editable || saving || (!online && !row.grants.includes(tool.name))">
            <span class="tool-line">
              <span v-if="tool.title !== tool.name">{{ tool.title }}</span>
              <code>{{ tool.name }}</code>
            </span>
            <span v-if="tool.name === 'workflow_callback_receipt'" class="hint">授权后还要在「流程回调处理回执」中选定此服务。</span>
          </el-checkbox>
        </el-checkbox-group>
        <p v-if="!visibleTools.length" class="hint">没有匹配的只读工具，已选项保持不变。</p>
      </section>
      <p v-else>本次发现的工具均不可授权，请查看下方原因。</p>
      <div v-if="scoped && scope" class="repository">
        <label for="mcp-repository">授权仓库<span class="required" aria-hidden="true">*</span></label>
        <el-input id="mcp-repository" v-model.trim="repository" maxlength="140" :disabled="!canManage || saving || !online"
          :prefix-icon="FolderOpened" aria-required="true" :placeholder="scope.placeholder" />
        <span v-if="repository && !validRepository" class="warning">{{ scope.hint }}</span>
        <!-- 格式示例本身符合仓库命名规则。提醒核对已有授权和新输入，保留用户选择同名仓库的能力。 -->
        <span v-else-if="repository.toLowerCase() === scope.example" role="alert" class="warning">
          {{ scope.example }} 是格式示例。查询会按原样发往该仓库，请核对实际的所有者和仓库名。
        </span>
        <p v-if="switchingRepo" class="warning">保存后旧仓库的工具绑定将失效，请到「智能体管理 → 白名单」重新勾选新仓库的工具。</p>
        <p v-else-if="validRepository" class="hint">仅查询此仓库。更换仓库或重新授权后需重新绑定。</p>
        <!-- 仅支持该开关的后端可申请免审批资格。切换仓库后需重新主动勾选。 -->
        <template v-if="scope.publicRead && row.publicRead !== undefined">
          <el-checkbox v-model="publicRead" class="public-read"
            :disabled="!editable || saving || !validRepository || (!online && !publicRead)">
            允许 Agent 对此公开仓库配置免审批
          </el-checkbox>
          <!-- 接收域名由服务端提供。单独确认跨域发送令牌，不随免审批开关默认勾选。 -->
          <div v-if="publicRead && canAuthenticate" class="verification">
            <el-checkbox v-model="authenticated" class="verification-token"
              :disabled="!editable || saving || (!online && !row.authenticatedVerification)">
              使用已登记的令牌核验仓库
            </el-checkbox>
            <p class="hint">勾选后将向 <strong>{{ row.verificationHost }}</strong> 发送此服务的令牌，使用认证额度。请确认令牌可读取仓库元数据。</p>
          </div>
          <p v-if="withdrawingToken" class="hint">取消令牌核验无需联网。后续免审批查询将使用匿名额度，已有工具绑定保留。</p>
          <p v-else-if="reducingPublicRead" class="hint">仅撤销未选工具，无需联网。其余工具保留原绑定，免审批查询时仍会核验仓库。</p>
          <p v-else-if="publicRead" class="hint">
            <template v-if="!authenticated">保存时将匿名向 {{ adapter?.name }} 核验仓库，共享出口 IP 的额度。</template>
            还需在「智能体管理 → 白名单」逐项选择免审批。核验失败时停止免审批查询。
          </p>
          <p v-else-if="row.publicRead && !switchingRepo" class="warning">关闭后本服务的旧工具绑定将失效，需在 Agent 白名单重新勾选。</p>
          <p v-else class="hint">默认每次审批。私有仓库请保持关闭，仍可在 Agent 白名单选择首次审批。</p>
        </template>
      </div>
      <!-- 仅有受限工具时直接展示原因。受限项不参与授权勾选，避免长列表淹没可用工具。 -->
      <details v-if="blockedGroups.length" class="blocked" :open="!available.length">
        <summary>
          <el-icon aria-hidden="true"><Lock /></el-icon>
          不可授权的工具（{{ row.tools.length - available.length }}）
          <el-icon class="arrow" aria-hidden="true"><ArrowDown /></el-icon>
        </summary>
        <div v-for="group in blockedGroups" :key="group.reason" class="blocked-group">
          <p>{{ group.reason }}</p>
          <div class="blocked-tools">
            <el-checkbox v-for="tool in group.tools" :key="tool.name" disabled :title="tool.title">
              <code>{{ tool.name }}</code>
            </el-checkbox>
          </div>
        </div>
      </details>
      <p v-if="available.length && canManage && online && !switchingRepo" class="hint help">
        <el-icon aria-hidden="true"><InfoFilled /></el-icon>
        仅授权可信工具。保存后可试查，对话使用还需在「智能体管理 → 白名单」勾选。
      </p>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">{{ editable ? '取消' : '关闭' }}</el-button>
      <el-button v-if="editable" :type="revoking ? 'danger' : 'primary'"
        :disabled="!changed" :loading="saving" @click="save">
        {{ revoking ? '撤销全部授权' : '保存授权' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowDown, FolderOpened, InfoFilled, Lock, Search } from '@element-plus/icons-vue'
import { mcpApi, type McpService, type McpTool } from '@/api/ai/mcp'
import { useResponsive } from '@/composables/useResponsive'
import { hasPermission } from '@/directives/permission'
import { mcpViewAdapter } from '../adapters'

/** 提交已查看的服务版本、工具名称和适用的仓库，失效、未适配或疑似写工具始终不可选。 */
const props = defineProps<{ modelValue: boolean; row: McpService; online: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: []; refresh: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const checked = ref([...props.row.grants])
const canManage = computed(() => hasPermission('ai:mcp:manage'))
const saving = ref(false)
// 按后端返回的原因分组，不根据工具名猜测授权范围。已授权的工具排在前面，勾选时保持位置不变。
const available = computed(() => props.row.tools.filter(tool => !tool.reason)
  .sort((a, b) => Number(props.row.grants.includes(b.name)) - Number(props.row.grants.includes(a.name))))
const editable = computed(() => canManage.value && !!props.row.checkedAt && available.value.length > 0)
const blockedGroups = computed(() => {
  const groups = new Map<string, McpTool[]>()
  for (const tool of props.row.tools) {
    if (!tool.reason) continue
    const tools = groups.get(tool.reason) ?? []
    tools.push(tool)
    groups.set(tool.reason, tools)
  }
  return Array.from(groups, ([reason, tools]) => ({ reason, tools }))
})
// 授权接口会完整替换工具清单，搜索仅过滤展示，不改变已勾选的工具和仓库范围。
const keyword = ref('')
const visibleTools = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  return available.value.filter(tool => (tool.title + ' ' + tool.name).toLowerCase().includes(query))
})
const revoking = computed(() => props.row.grants.length > 0 && !checked.value.length)
const original = props.row.tools.find(tool => tool.form?.repository)?.form?.repository ?? ''
const repository = ref(original)
const adapter = computed(() => mcpViewAdapter(props.row))
const scope = computed(() => adapter.value?.repository)
const scoped = computed(() => props.row.tools.some(tool => scope.value?.applies(tool) && checked.value.includes(tool.name)))
const publicRead = ref(props.row.publicRead === true)
const canAuthenticate = computed(() => !!props.row.verificationHost && props.row.authenticatedVerification !== undefined)
const authenticated = ref(canAuthenticate.value && publicRead.value && props.row.authenticatedVerification === true)
// 换仓、撤销全部工具或取消免审批后，必须再次确认令牌用途。
watch([repository, scoped], () => { publicRead.value = false })
watch(publicRead, enabled => { if (!enabled) authenticated.value = false })
const validRepository = computed(() => !!scope.value?.valid(repository.value))
// 仓库参与后端工具编码的计算。仅在已有授权换仓时提醒重新绑定，首次授权和撤销不受影响。
const switchingRepo = computed(() => scoped.value && !!original && validRepository.value && repository.value !== original)
// 同仓库仅撤权时不请求远端。即便减少工具，新勾选令牌核验仍须联网验证。
const sameScope = computed(() => publicRead.value && props.row.publicRead && scoped.value
  && repository.value === original && checked.value.every(name => props.row.grants.includes(name)))
const withdrawingToken = computed(() => sameScope.value && props.row.authenticatedVerification && !authenticated.value)
const reducingPublicRead = computed(() => sameScope.value && checked.value.length < props.row.grants.length
  && authenticated.value === !!props.row.authenticatedVerification)
const changed = computed(() => {
  if (scoped.value && !validRepository.value) return false
  if (scoped.value && publicRead.value !== !!props.row.publicRead) return true
  if (scoped.value && publicRead.value && canAuthenticate.value && authenticated.value !== props.row.authenticatedVerification) return true
  return (scoped.value && repository.value !== original) || checked.value.length !== props.row.grants.length
    || checked.value.some(name => !props.row.grants.includes(name))
})
let disposed = false

async function save() {
  if (!editable.value || saving.value || !changed.value) return
  saving.value = true
  try {
    if (scoped.value && scope.value?.publicRead && props.row.publicRead !== undefined) {
      if (canAuthenticate.value) {
        await mcpApi.grant(props.row, checked.value, repository.value, publicRead.value, publicRead.value && authenticated.value)
      } else await mcpApi.grant(props.row, checked.value, repository.value, publicRead.value)
    } else if (scoped.value) await mcpApi.grant(props.row, checked.value, repository.value)
    else await mcpApi.grant(props.row, checked.value)
    if (disposed) return
    if (switchingRepo.value) ElMessage.success('仓库已更换，请到「智能体管理 → 白名单」重新勾选工具')
    else if (withdrawingToken.value) ElMessage.success('已改用匿名核验，保留原工具绑定')
    else if (publicRead.value && !reducingPublicRead.value) ElMessage.success('公开仓库已核验，可到「智能体管理 → 白名单」逐项选择免审批')
    else ElMessage.success(checked.value.length ? '工具授权已更新' : '已撤销全部工具授权')
    visible.value = false
    emit('success')
  } catch {
    // 核验失败时保留工具和仓库，方便修改认证方式或仓库名后重试。
    if (disposed || publicRead.value) return
    visible.value = false
    emit('refresh')
  } finally {
    saving.value = false
  }
}
onBeforeUnmount(() => { disposed = true })
</script>

<style scoped>
/* 弹窗挂载在 body 下，只允许中间内容滚动，短屏展开完整工具清单后仍可操作页脚。 */
:global(.el-dialog.mcp-grant-dialog) {
  --grant-padding: clamp(14px, 3vw, 20px);
  display: flex;
  flex-direction: column;
  max-height: min(680px, calc(100dvh - 32px));
  padding: 0;
  overflow-wrap: anywhere;
}
:global(.mcp-grant-dialog .el-dialog__header) { padding: 14px 44px 14px var(--grant-padding); border-bottom: 1px solid var(--el-border-color-lighter); }
:global(.mcp-grant-dialog .el-dialog__body) { padding: 16px var(--grant-padding); overflow-y: auto; overscroll-behavior: contain; }
:global(.mcp-grant-dialog .el-dialog__footer) { padding: 12px var(--grant-padding); border-top: 1px solid var(--el-border-color-lighter); }
.dialog-title { display: flex; align-items: center; gap: 5px; white-space: nowrap; }
.dialog-title span { overflow: hidden; text-overflow: ellipsis; }
.content, .section, .repository, .tools { display: grid; grid-template-columns: minmax(0, 1fr); gap: 8px; }
.content { gap: 16px; line-height: 1.5; }
.verification { padding: 4px 12px 10px; background: var(--el-fill-color-light); border-radius: var(--el-border-radius-base); }
.verification .hint { margin: 0; }
.verification strong { color: var(--el-text-color-regular); }
.heading { display: flex; align-items: center; justify-content: space-between; }
.heading strong, .repository label { color: var(--el-text-color-primary); font-weight: 600; }
.count, .hint, .warning { font-size: 13px; }
.count, .hint { color: var(--el-text-color-secondary); }
.required { margin-left: 4px; }
.required, .warning { color: var(--el-color-danger); }
.help { display: flex; align-items: flex-start; gap: 6px; }
.help .el-icon { margin-top: 3px; flex-shrink: 0; }
.tool.el-checkbox {
  height: auto;
  min-height: 42px;
  margin: 0;
  padding: 9px 12px;
  border: 1px solid var(--el-border-color);
  border-radius: var(--el-border-radius-base);
}
.tool:not(.is-disabled):hover, .tool:focus-within { border-color: var(--el-color-primary); }
.tool.is-checked { background: var(--el-color-primary-light-9); border-color: var(--el-color-primary-light-5); }
.content :deep(.el-checkbox__label) { flex: 1; min-width: 0; white-space: normal; overflow-wrap: anywhere; line-height: 1.5; }
.tool-line { display: flex; align-items: center; flex-wrap: wrap; gap: 2px 12px; }
code { font-size: 13px; }
.tool-line span + code { color: var(--el-text-color-regular); margin-left: auto; }
.blocked { background: var(--el-fill-color-light); border-radius: var(--el-border-radius-base); font-size: 13px; }
summary { display: flex; align-items: center; gap: 7px; cursor: pointer; list-style: none; padding: 10px 12px; }
summary::-webkit-details-marker { display: none; }
.arrow { margin-left: auto; }
.blocked[open] .arrow { transform: rotate(180deg); }
.blocked-group { padding: 10px 12px; border-top: 1px solid var(--el-border-color); }
.blocked-tools { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 210px), 1fr)); gap: 6px 12px; margin-top: 8px; }
.blocked-tools .el-checkbox { height: auto; margin: 0; min-width: 0; }
.blocked-tools code { color: var(--el-text-color-regular); }
</style>
