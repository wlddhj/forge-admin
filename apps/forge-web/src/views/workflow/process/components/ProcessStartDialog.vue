<template>
  <el-dialog v-model="visible" title="发起流程" width="660px" class="dialog-form-responsive" :close-on-click-modal="false">
    <div v-loading="loading" class="start-body">
      <el-alert v-if="failed" title="流程信息加载失败，请重新打开后再发起。" type="error" :closable="false" />
      <el-form :label-position="isMobile ? 'top' : 'right'" label-width="100px" @submit.prevent>
        <el-form-item label="流程名称">
          <strong>{{ row.name }}</strong>
          <span v-if="initialText" class="process-key">{{ row.key }} · V{{ row.version }}</span>
        </el-form-item>
        <el-form-item v-if="initialText && !loading && !(businessAi.enabled && assistVersion && rules.length)" label="查找说明">
          <div class="reference">
            <div>{{ initialText }}</div>
            <span>仅供填表参考，不会随流程提交。</span>
          </div>
        </el-form-item>
        <el-form-item v-if="titleRule" label="流程标题">
          <span class="title-preview">{{ titlePreview || '填写表单后生成' }}</span>
        </el-form-item>
        <el-form-item label="业务标识">
          <el-input v-model="businessKey" placeholder="请输入业务标识（可选）" />
        </el-form-item>
        <el-form-item label="紧急程度">
          <el-select v-if="isMobile" v-model="urgent" aria-label="紧急程度">
            <el-option v-for="item in urgentOptions" :key="item.dictValue" :value="Number(item.dictValue)" :label="item.dictLabel" />
          </el-select>
          <el-radio-group v-else v-model="urgent">
            <el-radio-button v-for="item in urgentOptions" :key="item.dictValue" :value="Number(item.dictValue)">
              {{ item.dictLabel }}
            </el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="comment" type="textarea" :rows="2" placeholder="请输入备注（可选）" />
        </el-form-item>
      </el-form>
      <template v-if="rules.length">
        <el-divider content-position="left">流程表单</el-divider>
        <FormAssistPanel
          v-if="businessAi.enabled && assistVersion" v-show="!submitting"
          :process-id="row.id" :form-version="assistVersion" :initial-text="initialText" :values="values" :fill="fill"
          @checking="checking = $event"
          @pending="pending = $event"
        />
        <form-create v-model:api="api" v-model="values" :rule="rules" :option="options" />
      </template>
      <template v-if="tasks.length">
        <el-divider content-position="left">审批人选择</el-divider>
        <el-form label-width="100px">
          <el-form-item v-for="task in tasks" :key="task.taskDefKey" :label="task.taskName" required>
            <el-select
              v-model="selectedUsers[task.taskDefKey]" multiple filterable remote reserve-keyword
              placeholder="请输入用户名搜索" :remote-method="searchUsers" :loading="searching"
            >
              <el-option v-for="item in users" :key="item.id" :label="item.nickname + '（' + item.username + '）'" :value="item.id" />
            </el-select>
          </el-form-item>
        </el-form>
      </template>
    </div>
    <template #footer>
      <span v-if="pending" class="pending" role="status">还有 {{ pending }} 项建议未应用，发起时仅提交表单内容</span>
      <div :class="{ 'finder-actions': initialText }">
        <el-button v-if="initialText && businessAi.enabled" :disabled="checking || submitting" @click="reselect">重选流程</el-button>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="loading || failed || checking" @click="start">确定发起</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getUserList } from '@/api/system'
import { formApi } from '@/api/workflow/form'
import { processDefinitionApi } from '@/api/workflow/process-definition'
import { processInstanceApi } from '@/api/workflow/process-instance'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { useUserStore } from '@/stores/user'
import type { User } from '@/types/system'
import type { ProcessDefinition, UserTaskNode } from '@/types/workflow'
import { decodeFields } from '@/utils/formCreate'
import { renderTitle } from '@/utils/titleRule'
import FormAssistPanel from './FormAssistPanel.vue'

const businessAi = useBusinessAiStore()
// 从列表或查找结果新建弹窗。原说明不参与提交，重选时只保留查找页的数据。
const props = defineProps<{
  modelValue: boolean
  row: Pick<ProcessDefinition, 'id' | 'name' | 'key' | 'version'>
  initialText?: string
}>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: []; reselect: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const user = useUserStore()
const { isMobile } = useResponsive()
const { dictData: urgentOptions } = useDict(DICT_TYPE.WF_URGENT)
const loading = ref(false)
const failed = ref(false)
const checking = ref(false)
const pending = ref(0)
// 卸载建议组件后不会再收到其复核事件，及时释放手工发起按钮，保留已应用的值。
watch(() => businessAi.enabled, enabled => {
  if (!enabled) {
    checking.value = false
    pending.value = 0
  }
})
const submitting = ref(false)
// 弹窗在切换租户或关闭时被销毁，异步控件校验返回后不得继续发起。
let disposed = false
onBeforeUnmount(() => { disposed = true })
const titleRule = ref('')
const businessKey = ref('')
const comment = ref('')
const urgent = ref(0)
const rules = ref<Record<string, unknown>[]>([])
const options = ref<Record<string, unknown>>({})
const values = ref<Record<string, unknown>>({})
const assistVersion = ref('')
const tasks = ref<UserTaskNode[]>([])
const selectedUsers = ref<Record<string, number[]>>({})
const users = ref<User[]>([])
const searching = ref(false)

// 只依赖 form-create 的表单公开接口，不向未注册的字段写入 appendData。
interface FormControl {
  hidden?: boolean
  display?: boolean
  disabled?: boolean
  readonly?: boolean
  props?: { disabled?: boolean; readonly?: boolean; readOnly?: boolean }
}
const api = shallowRef<{
  model: () => Record<string, FormControl>
  setValue: (patch: Record<string, string | number>) => void
  validate: () => Promise<boolean>
}>()
const titlePreview = computed(() => renderTitle(titleRule.value, {
  processName: props.row.name,
  initiatorName: user.userInfo?.nickname || user.userInfo?.username,
  businessKey: businessKey.value || undefined,
  variables: values.value
}))

watch(visible, async (open, _, onCleanup) => {
  if (!open) return
  let active = true
  onCleanup(() => { active = false })
  loading.value = true
  try {
    const [detail, nodes] = await Promise.all([
      processDefinitionApi.getById(props.row.id), processDefinitionApi.getUserTaskNodes(props.row.id)
    ])
    if (!active) return
    // 选中复核与详情加载是两个请求，禁止把说明带给后续变更的流程。
    if (props.initialText && (detail.id !== props.row.id || detail.key !== props.row.key ||
      detail.version !== props.row.version || detail.name !== props.row.name || detail.processState !== 1)) {
      failed.value = true
      return
    }
    tasks.value = (nodes || []).filter(node => node.candidateStrategy === 35)
    titleRule.value = detail.titleRule || ''
    if (detail.formId && detail.formType !== 20) {
      const form = await formApi.getById(detail.formId)
      if (!active) return
      if (props.initialText && form.status !== 0) {
        failed.value = true
        return
      }
      options.value = { ...JSON.parse(form.conf || '{}'), submitBtn: false, resetBtn: false }
      rules.value = decodeFields(form.fields)
      // 流程和表单详情是两个请求，任何一侧版本缺失或过期均只允许手填。
      if (detail.formType === 10 && form.status === 0 && form.formVersion === detail.assistFormVersion) {
        assistVersion.value = form.formVersion || ''
      }
    }
  } catch {
    // 不允许详情加载失败时以空表单或空审批人列表提交。
    failed.value = true
  } finally {
    loading.value = false
  }
}, { immediate: true })

async function reselect() {
  if (businessKey.value || comment.value || urgent.value || pending.value ||
    Object.values(values.value).some(value => value != null && value !== '') ||
    Object.values(selectedUsers.value).some(ids => ids.length)) {
    try {
      await ElMessageBox.confirm('将保留原查找说明，当前表单和未应用的建议会被清空。', '重选流程', {
        confirmButtonText: '继续重选', cancelButtonText: '留在当前表单'
      })
    } catch {
      return
    }
  }
  if (businessAi.enabled && !disposed && visible.value && !submitting.value && !checking.value) emit('reselect')
}

function fill(patch: Record<string, string | number>) {
  if (disposed || !api.value || !visible.value || submitting.value) return false
  const model = api.value.model()
  for (const key of Object.keys(patch)) {
    const control = model[key]
    if (!control || control.hidden || control.display === false || control.disabled || control.readonly ||
      control.props?.disabled || control.props?.readonly || control.props?.readOnly) return false
  }
  api.value.setValue(patch)
  return true
}

async function searchUsers(query: string) {
  if (!query) return
  searching.value = true
  try {
    users.value = (await getUserList({ pageNum: 1, pageSize: 20, username: query })).list
  } finally {
    searching.value = false
  }
}

// 提取与应用均不经过此入口。业务变量只从原控件收集，不合并模型响应和申请说明。
async function start() {
  if (submitting.value || checking.value || loading.value || failed.value) return
  const startUserSelectActors: Record<string, string[]> = {}
  for (const task of tasks.value) {
    const ids = selectedUsers.value[task.taskDefKey]
    if (!ids?.length) {
      ElMessage.warning('请为「' + task.taskName + '」选择审批人')
      return
    }
    startUserSelectActors[task.taskDefKey] = ids.map(String)
  }
  submitting.value = true
  try {
    if (rules.value.length && (!api.value || !await api.value.validate().catch(() => false))) {
      ElMessage.warning('请检查流程表单中的必填项和格式')
      return
    }
    if (disposed || !visible.value) return
    await processInstanceApi.start({
      processDefinitionId: props.row.id,
      businessKey: businessKey.value || undefined,
      variables: Object.keys(values.value).length ? { ...values.value } : undefined,
      comment: comment.value || undefined,
      urgent: urgent.value,
      startUserSelectActors
    })
    if (disposed) return
    ElMessage.success('流程发起成功')
    visible.value = false
    emit('success')
  } catch {
    // 原发起接口负责提示错误，保留表单供用户修正。
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped lang="scss">
.start-body { min-height: 100px; max-height: 68vh; overflow: auto; padding: 2px 8px 0 0; }
.process-key { margin-left: 8px; color: var(--el-text-color-secondary); font-size: 12px; overflow-wrap: anywhere; }
.reference {
  width: 100%;
  font-size: 13px;
  line-height: 1.6;

  div { white-space: pre-wrap; overflow-wrap: anywhere; max-height: 110px; overflow: auto; }
  span { color: var(--el-text-color-secondary); font-size: 12px; }
}
.pending { font-size: 12px; color: var(--el-color-warning-dark-2); margin-right: 12px; }
@media (max-width: 580px) {
  .pending { display: block; margin: 0 0 8px; }
  .finder-actions {
    display: grid;
    grid-template-columns: 1fr auto 1fr;
    gap: 8px;

    .el-button:not(.is-circle) { padding-inline: 12px; margin: 0; }
  }
}
.title-preview {
  color: var(--el-color-primary);
  padding: 4px 8px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  overflow-wrap: anywhere;
}
</style>
