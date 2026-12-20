<template>
  <el-dialog v-model="visible" class="mcp-service-dialog" align-center :title="row ? '编辑 MCP 服务' : '新增 MCP 服务'"
    :width="isMobile ? '94%' : '540px'" append-to-body destroy-on-close
    :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving">
    <el-form ref="formRef" :model="form" :rules="rules" label-position="top" :disabled="saving" @submit.prevent="submit">
      <div v-if="!row" class="presets" role="group" aria-label="GitHub 只读预设">
        <span>GitHub 只读预设</span>
        <el-button v-for="preset in mcpPresets" :key="preset.code" size="small"
          :type="form.endpoint === preset.endpoint ? 'primary' : 'default'" :aria-pressed="form.endpoint === preset.endpoint"
          :disabled="!!form.token" @click="fillPreset(preset)">
          {{ preset.label }}
        </el-button>
        <small v-if="form.token">清空令牌后可切换预设。</small>
      </div>
      <el-form-item label="服务名称" prop="name">
        <el-input v-model="form.name" maxlength="64" placeholder="例如，订单处理中心" />
      </el-form-item>
      <el-form-item label="服务编码" prop="code">
        <el-input v-model="form.code" maxlength="32" placeholder="例如，ORDER_CENTER" :disabled="!!row" />
      </el-form-item>
      <el-form-item label="MCP 服务地址" prop="endpoint">
        <el-input v-model="form.endpoint" maxlength="512" placeholder="https://orders.example.com/mcp" />
        <small>填写接收方提供的公网 HTTPS 地址，使用 443 端口。地址中不能包含凭据或查询参数。</small>
      </el-form-item>
      <el-form-item label="整轮调用超时（秒）" prop="timeoutSeconds">
        <div class="timeout">
          <el-input-number v-model="form.timeoutSeconds" :min="1" :max="60" :precision="0" controls-position="right"
            :placeholder="'默认 ' + defaultTimeout + ' 秒'" aria-label="整轮调用超时（秒）" />
          <el-button v-if="form.timeoutSeconds != null" type="primary" link @click="form.timeoutSeconds = undefined">恢复默认</el-button>
        </div>
        <small>可设 1–60 秒，留空默认 {{ defaultTimeout }} 秒。初始化、工具发现和查询共用这段时间。</small>
      </el-form-item>
      <el-form-item label="只读令牌" prop="token" :required="needsToken">
        <el-input v-model="form.token" type="password" show-password autocomplete="new-password" maxlength="4096"
          :placeholder="needsToken ? '填写令牌，无需 Bearer 前缀' : '留空保留原凭据'" />
        <small>{{ row && needsToken ? '地址已更换，请提供新服务的只读令牌。' : '仅使用限定本租户数据范围的只读令牌。保存后加密存储，不再回显。' }}</small>
      </el-form-item>
      <el-form-item label="流程回调（可选）" prop="callbackId">
        <el-select v-if="canList" v-model="form.callbackId" clearable filterable remote reserve-keyword
          :remote-method="callbacks" :loading="looking" placeholder="输入名称搜索已启用的终态回调"
          @visible-change="(open: boolean) => open && callbacks('')">
          <el-option v-for="item in options" :key="item.id" :value="item.id" :label="item.label" />
        </el-select>
        <el-input v-else v-model="form.callbackId" maxlength="19" placeholder="流程管理中的业务回调编号" />
        <small>只有查询流程处理回执时才需要关联。订单积压、库存预警可留空。</small>
      </el-form-item>
      <el-alert v-if="timeoutOnly" type="info" :closable="false" show-icon
        title="仅调整超时，保留测试结果、工具授权、仓库和回执绑定。" />
      <el-alert v-else-if="row" type="warning" :closable="false" show-icon
        title="保存后将停用本服务的工具和回执绑定，需要重新测试并授权。" />
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="needsToken && !form.token" @click="submit">
        {{ timeoutOnly ? '保存超时设置' : row ? '保存并重置授权' : '保存服务' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { mcpApi, type McpService } from '@/api/ai/mcp'
import { callbackApi } from '@/api/workflow/callback'
import { useResponsive } from '@/composables/useResponsive'
import { hasPermission } from '@/directives/permission'
import { mcpDefaultTimeout, mcpPresets, type McpPreset } from '../adapters'

/** 每次打开新建实例，编辑只回显登记信息，组件销毁即清空令牌。 */
const props = defineProps<{ modelValue: boolean; row?: McpService }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const canList = computed(() => hasPermission('workflow:callback:list'))
const formRef = ref<FormInstance>()
const form = reactive({
  name: props.row?.name ?? '', code: props.row?.code ?? '', endpoint: props.row?.endpoint ?? '',
  token: '', callbackId: props.row?.callbackId ?? '', timeoutSeconds: props.row?.timeoutSeconds ?? undefined
})
// 仅填入公开地址。切换前不得携带此前为其他服务填写的令牌。
function fillPreset(preset: McpPreset) {
  if (props.row || saving.value || form.token) return
  const { name, code, endpoint } = preset
  Object.assign(form, { name, code, endpoint, callbackId: '' })
  formRef.value?.clearValidate()
}
const needsToken = computed(() => !props.row || form.endpoint.trim() !== props.row.endpoint)
/** 按正在填写的地址提示当前默认值。留空提交 null，实际时限由服务端判定。 */
const defaultTimeout = computed(() => mcpDefaultTimeout(form.endpoint))
// 与服务端比对相同的登记字段。变更地址、凭据或回调时仍明确提示需要重新授权。
const timeoutOnly = computed(() => {
  const row = props.row
  return !!row && !needsToken.value && !form.token && form.code === row.code && form.name.trim() === row.name
    && (form.callbackId || null) === (row.callbackId ?? null)
    && (form.timeoutSeconds ?? null) !== (row.timeoutSeconds ?? null)
})
const rules: FormRules = {
  name: [{ required: true, whitespace: true, message: '请输入服务名称' }],
  code: [{ required: true, pattern: /^[A-Z][A-Z0-9_]{0,31}$/, message: '请以大写字母开头，仅用大写字母、数字和下划线' }],
  endpoint: [{ required: true, pattern: /^https:\/\/[^?#@\s]+$/, message: '请填写有效的 HTTPS 服务地址' }],
  token: [{ required: false, pattern: /^[A-Za-z0-9._~+/-]+=*$/, message: '请填写有效的只读令牌，不含 Bearer 前缀或空格' }],
  callbackId: [{ pattern: /^[1-9]\d{0,18}$/, message: '请输入有效的回调编号' }]
}
const saving = ref(false)
const looking = ref(false)
const options = ref<{ id: string; label: string }[]>([])
let version = 0
let disposed = false

/** 仅保留当前输入对应的可用终态订阅，不把地址或签名信息带入 MCP 服务登记。 */
async function callbacks(name: string) {
  if (!canList.value) return
  const key = ++version
  looking.value = true
  try {
    const page = await callbackApi.page({ pageNum: 1, pageSize: 20, enabled: 1, name: name || undefined })
    if (key === version) options.value = page.list.filter(item => item.events.includes('instanceFinished'))
      .map(item => ({ id: String(item.id), label: item.name + ' · #' + item.id }))
  } catch {
    if (key === version) options.value = []
  } finally {
    if (key === version) looking.value = false
  }
}

/** 更换目标地址后必须由登记人重新提供令牌，回车提交和按钮共用同一校验。 */
async function submit() {
  if (saving.value || disposed || (needsToken.value && !form.token)) return
  if (!await formRef.value?.validate().catch(() => false) || disposed || saving.value) return
  saving.value = true
  try {
    await mcpApi.save(props.row?.id, {
      name: form.name.trim(), code: form.code, endpoint: form.endpoint.trim(),
      timeoutSeconds: form.timeoutSeconds ?? null,
      callbackId: form.callbackId || null, token: form.token || undefined, revision: props.row?.revision
    })
    if (disposed) return
    ElMessage.success(timeoutOnly.value ? '超时设置已保存，原有授权保持不变' : '服务已保存，请测试连接并授权工具')
    visible.value = false
    emit('success')
  } catch {
    // 请求层展示具体错误，移除已输入的令牌。
  } finally {
    form.token = ''
    saving.value = false
  }
}

onBeforeUnmount(() => {
  disposed = true
  version++
  form.token = ''
})
</script>

<style scoped>
/* 窄屏与结果展开时只滚动内容区，保留标题和操作按钮。 */
:global(.el-dialog.mcp-service-dialog) { display: flex; flex-direction: column; max-height: calc(100dvh - 32px); }
:global(.mcp-service-dialog .el-dialog__body) { overflow-y: auto; overscroll-behavior: contain; padding: 0 2px; }
.presets { display: flex; flex-wrap: wrap; gap: 8px; align-items: center; margin-bottom: 16px; }
.presets .el-button { margin: 0; }
.presets small { width: 100%; margin: 0; }
@media (max-width: 520px) { .presets span { width: 100%; } }
.timeout { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; width: 100%; }
small { display: block; color: var(--el-text-color-secondary); line-height: 1.55; margin-top: 4px; }
.el-select { width: 100%; }
</style>
