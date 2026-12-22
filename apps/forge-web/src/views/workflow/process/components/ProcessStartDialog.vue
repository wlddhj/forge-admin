<template>
  <el-dialog v-model="visible" title="发起流程" width="660px" class="dialog-form-responsive" :close-on-click-modal="false">
    <div v-loading="loading" class="start-body">
      <el-alert v-if="failed" title="流程信息加载失败，请重新打开后再发起。" type="error" :closable="false" />
      <el-form :label-position="isMobile ? 'top' : 'right'" label-width="100px" @submit.prevent>
        <el-form-item label="流程名称"><strong>{{ row.name }}</strong></el-form-item>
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
          v-if="assistVersion" v-show="!submitting"
          :process-id="row.id" :form-version="assistVersion" :values="values" :fill="fill"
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
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" :disabled="loading || failed || checking" @click="start">确定发起</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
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

// 每次打开由列表传入部署行并新建弹窗，只有正式发起成功才通知列表刷新。
const props = defineProps<{ modelValue: boolean; row: ProcessDefinition }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const user = useUserStore()
const { isMobile } = useResponsive()
const { dictData: urgentOptions } = useDict(DICT_TYPE.WF_URGENT)
const loading = ref(false)
const failed = ref(false)
const checking = ref(false)
const pending = ref(0)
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
    tasks.value = (nodes || []).filter(node => node.candidateStrategy === 35)
    titleRule.value = detail.titleRule || ''
    if (detail.formId && detail.formType !== 20) {
      const form = await formApi.getById(detail.formId)
      if (!active) return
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
.pending { font-size: 12px; color: var(--el-color-warning-dark-2); margin-right: 12px; }
@media (max-width: 580px) {
  .pending { display: block; margin: 0 0 8px; }
}
.title-preview {
  color: var(--el-color-primary);
  padding: 4px 8px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
  overflow-wrap: anywhere;
}
</style>
