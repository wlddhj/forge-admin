<template>
  <div class="node-wrap">
    <div class="node-wrap-box" @click="show">
      <div class="title" style="background: #ff943e">
        <el-icon class="icon"><UserFilled /></el-icon>
        <span>{{ nodeConfig.nodeName }}</span>
        <el-icon class="close" @click.stop="delNode()"><Close /></el-icon>
      </div>
      <div class="content">
        <span v-if="toText(nodeConfig)">{{ toText(nodeConfig) }}</span>
        <span v-else class="placeholder">请选择</span>
      </div>
    </div>
    <add-node :model-value="nodeConfig.childNode ?? null" @update:model-value="nodeConfig.childNode = $event"></add-node>
    <el-drawer v-model="drawer" class="wf-node-drawer" title="审批人设置" destroy-on-close append-to-body :size="500">
      <template #header>
        <div class="node-wrap-drawer__title">
          <label v-if="!isEditTitle" @click="editTitle">
            {{ form.nodeName }}
            <el-icon class="node-wrap-drawer__title-edit"><Edit /></el-icon>
          </label>
          <el-input
            v-if="isEditTitle"
            ref="nodeTitleRef"
            v-model="form.nodeName"
            clearable
            @blur="saveTitle"
            @keyup.enter="saveTitle"
          ></el-input>
        </div>
      </template>
      <el-container>
        <el-main style="padding: 0 20px 20px 20px">
          <el-form label-position="top">
            <el-form-item label="审批人员类型">
              <el-select v-model="form.setType" @change="changeSetType">
                <el-option :value="1" label="指定成员"></el-option>
                <el-option :value="2" label="部门负责人"></el-option>
                <el-option :value="3" label="指定角色"></el-option>
                <el-option :value="4" label="发起人自选"></el-option>
                <el-option :value="5" label="发起人自己"></el-option>
                <el-option :value="6" label="审批人自选"></el-option>
                <el-option :value="7" label="连续多级部门负责人"></el-option>
                <el-option :value="8" label="表达式"></el-option>
              </el-select>
            </el-form-item>

            <el-form-item v-if="form.setType == 1" label="选择成员">
              <el-button type="primary" icon="Plus" round @click="selectHandle(1, form.nodeAssigneeList ?? [])">
                选择人员
              </el-button>
              <div class="tags-list">
                <el-tag v-for="(user, index) in form.nodeAssigneeList" :key="user.id" closable @close="delUser(index)">
                  {{ user.name }}
                </el-tag>
              </div>
            </el-form-item>

            <el-form-item v-if="form.setType == 2" label="指定部门负责人">
              发起人的第
              <el-input-number v-model="form.examineLevel" :min="1" />
              级部门负责人
            </el-form-item>

            <el-form-item v-if="form.setType == 3" label="选择角色">
              <el-button type="primary" icon="Plus" round @click="selectHandle(2, form.nodeAssigneeList ?? [])">
                选择角色
              </el-button>
              <div class="tags-list">
                <el-tag
                  v-for="(role, index) in form.nodeAssigneeList"
                  :key="role.id"
                  type="info"
                  closable
                  @close="delRole(index)"
                >
                  {{ role.name }}
                </el-tag>
              </div>
            </el-form-item>

            <el-form-item v-if="form.setType == 4" label="发起人自选">
              <el-radio-group v-model="form.selectMode">
                <el-radio :value="1">自选一个人</el-radio>
                <el-radio :value="2">自选多个人</el-radio>
              </el-radio-group>
            </el-form-item>

            <el-form-item v-if="form.setType == 5" label="发起人自己">
              <el-alert title="审批人为发起人自己" type="info" :closable="false" />
            </el-form-item>

            <el-form-item v-if="form.setType == 6" label="审批人自选">
              <el-alert title="由上一节点审批人选择本节点审批人" type="info" :closable="false" />
            </el-form-item>

            <el-form-item v-if="form.setType == 7" label="连续部门负责人审批终点">
              <el-radio-group v-model="form.directorMode">
                <el-radio :value="0">直到最上层部门负责人</el-radio>
                <el-radio :value="1">自定义审批终点</el-radio>
              </el-radio-group>
              <p v-if="form.directorMode == 1">
                直到发起人的第
                <el-input-number v-model="form.directorLevel" :min="1" />
                级部门负责人
              </p>
            </el-form-item>

            <el-form-item v-if="form.setType == 8" label="表达式">
              <el-input v-model="form.expression" placeholder="输入表达式，如：${approver}" />
              <el-alert
                title="表达式将在运行时动态计算审批人"
                type="info"
                :closable="false"
                style="margin-top: 10px"
              />
            </el-form-item>

            <el-divider></el-divider>
            <el-form-item label="">
              <el-checkbox v-model="form.termAuto" label="超时自动审批"></el-checkbox>
            </el-form-item>
            <template v-if="form.termAuto">
              <el-form-item label="审批期限（为 0 则不生效）">
                <el-input-number v-model="form.term" :min="0" />
                小时
              </el-form-item>
              <el-form-item label="审批期限超时后执行">
                <el-radio-group v-model="form.termMode">
                  <el-radio :value="0">自动通过</el-radio>
                  <el-radio :value="1">自动拒绝</el-radio>
                </el-radio-group>
              </el-form-item>
            </template>
            <el-divider></el-divider>
            <el-form-item label="">
              <el-checkbox v-model="form.remindAuto" label="启用超时提醒"></el-checkbox>
            </el-form-item>
            <template v-if="form.remindAuto">
              <el-form-item label="提前提醒时间">
                <el-input-number v-model="form.remindAdvanceMinutes" :min="1" :max="720" />
                分钟（在超时前提前提醒）
              </el-form-item>
              <el-form-item label="提醒间隔">
                <el-input-number v-model="form.remindIntervalHours" :min="1" :max="168" />
                小时（重复提醒间隔）
              </el-form-item>
              <el-form-item label="提醒渠道">
                <el-checkbox-group v-model="form.remindChannels">
                  <el-checkbox value="websocket" label="WebSocket（实时推送）"></el-checkbox>
                </el-checkbox-group>
              </el-form-item>
            </template>
            <el-divider></el-divider>
            <el-form-item label="多人审批时审批方式">
              <el-radio-group v-model="form.examineMode">
                <p style="width: 100%"><el-radio :value="1">按顺序依次审批</el-radio></p>
                <p style="width: 100%"><el-radio :value="2">会签 (可同时审批，每个人必须审批通过)</el-radio></p>
                <p style="width: 100%"><el-radio :value="3">或签 (有一人审批通过即可)</el-radio></p>
                <p style="width: 100%"><el-radio :value="4">票签 (按权重投票，已投权重达标即通过)</el-radio></p>
              </el-radio-group>
            </el-form-item>
            <template v-if="form.examineMode === 4">
              <el-form-item label="通过权重门槛">
                <el-input-number v-model="form.passWeight" :min="1" :max="99" />
                %（所有参与者权重合计按 100 计，已投权重达到该门槛即通过）
              </el-form-item>
              <el-form-item v-if="form.setType == 1 && (form.nodeAssigneeList?.length || 0) > 0" label="参与人权重（合计应为 100）">
                <div class="weight-list">
                  <div v-for="assignee in form.nodeAssigneeList" :key="assignee.id" class="weight-item">
                    <span class="weight-name">{{ assignee.name }}</span>
                    <el-input-number v-model="assignee.weight" :min="1" :max="100" size="small" />
                  </div>
                </div>
                <el-button size="small" style="margin-top: 8px" @click="averageWeights">平均分配权重</el-button>
              </el-form-item>
            </template>
            <el-divider></el-divider>
            <el-form-item label="驳回策略">
              <el-radio-group v-model="rejectStrategyValue">
                <p style="width: 100%"><el-radio :value="0">默认（驳回后流程终止）</el-radio></p>
                <p style="width: 100%"><el-radio :value="1">退回发起人重新提交</el-radio></p>
                <p style="width: 100%"><el-radio :value="2">退回上一审批节点</el-radio></p>
                <p style="width: 100%"><el-radio :value="3">退回指定节点</el-radio></p>
              </el-radio-group>
            </el-form-item>
            <template v-if="rejectStrategyValue !== 0">
              <el-form-item label="重新提交后从哪继续">
                <el-radio-group v-model="form.rejectStart">
                  <el-radio :value="1">从被驳回的节点继续往下</el-radio>
                  <el-radio :value="2">从被驳回节点的上一节点重新审批</el-radio>
                </el-radio-group>
              </el-form-item>
              <el-form-item v-if="rejectStrategyValue === 3" label="指定退回节点">
                <el-select v-model="form.rejectTargetKey" filterable placeholder="选择退回目标节点" style="width: 100%">
                  <el-option v-for="opt in rejectTargetOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
                </el-select>
              </el-form-item>
            </template>
            <el-divider v-if="businessAi.enabled" />
            <el-form-item v-if="businessAi.enabled" label="">
              <el-checkbox v-model="form.aiApproval" label="启用 AI 智能审批"></el-checkbox>
            </el-form-item>
            <template v-if="businessAi.enabled && form.aiApproval">
              <el-form-item label="AI 模型提供商">
                <el-select v-model="form.aiApprovalConfig!.provider" placeholder="选择 AI 提供商">
                  <el-option value="deepseek" label="DeepSeek"></el-option>
                  <el-option value="qwen" label="通义千问"></el-option>
                  <el-option value="glm" label="智谱 GLM"></el-option>
                  <el-option value="ernie" label="百度文心"></el-option>
                </el-select>
              </el-form-item>
              <el-form-item label="模型名称">
                <el-input
                  v-model="form.aiApprovalConfig!.modelName"
                  placeholder="如：deepseek-chat、qwen-turbo"
                />
              </el-form-item>
              <el-form-item label="置信度阈值">
                <el-input-number
                  v-model="form.aiApprovalConfig!.confidenceThreshold"
                  :min="0"
                  :max="100"
                />
                %（AI 决策置信度超过此值才自动执行）
              </el-form-item>
              <el-form-item label="回退策略">
                <el-select v-model="form.aiApprovalConfig!.fallbackStrategy" placeholder="选择回退策略">
                  <el-option value="MANUAL" label="转人工处理"></el-option>
                  <el-option value="DEFAULT_PASS" label="默认通过"></el-option>
                  <el-option value="DEFAULT_REJECT" label="默认驳回"></el-option>
                </el-select>
                <el-alert
                  title="当 AI 服务异常或置信度不足时的处理方式"
                  type="info"
                  :closable="false"
                  style="margin-top: 8px"
                />
              </el-form-item>
              <el-form-item label="自定义审批提示词">
                <el-input
                  v-model="form.aiApprovalConfig!.customPrompt"
                  type="textarea"
                  :rows="3"
                  placeholder="可选：输入自定义的审批判断提示词，帮助 AI 更准确地做出决策"
                />
              </el-form-item>
              <el-alert
                title="AI 审批说明"
                type="warning"
                :closable="false"
                style="margin-top: 10px"
              >
                <template #default>
                  <p>启用 AI 审批后，任务创建时会自动调用 AI 服务分析审批内容。</p>
                  <p>AI 将根据流程数据和自定义提示词判断是否应该通过审批。</p>
                  <p style="color: #e6a23c">注意：AI 审批结果仅供参考，请根据业务场景谨慎配置。</p>
                </template>
              </el-alert>
            </template>
          </el-form>
        </el-main>
        <el-footer>
          <el-button type="primary" @click="save">保存</el-button>
          <el-button @click="drawer = false">取消</el-button>
        </el-footer>
      </el-container>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { ref, watch, nextTick, inject, computed, type Ref } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { ElMessage } from 'element-plus'
import { UserFilled, Close, Edit } from '@element-plus/icons-vue'
import addNode from './addNode.vue'
import { useNodeKeyOptions } from '@/composables/useNodeKeyOptions'
import type { FlowlongNodeModel, FlowlongNodeAssignee, FlowlongAiApprovalConfig } from '@/composables/useFlowLongDataTransform'

const businessAi = useBusinessAiStore()
const props = defineProps<{
  modelValue: FlowlongNodeModel
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: FlowlongNodeModel | null): void
}>()

// 从父组件注入的选择器方法
const select = inject<(type: number, data: FlowlongNodeAssignee[]) => void>('select')
// 设计器根引用（驳回策略"指定节点"下拉数据源）
const designerRoot = inject<Ref<FlowlongNodeModel | null> | null>('designerRoot', null)
const { collect } = useNodeKeyOptions()

const nodeConfig = ref<FlowlongNodeModel>({} as FlowlongNodeModel)
const drawer = ref(false)
const isEditTitle = ref(false)
const nodeTitleRef = ref<HTMLInputElement | null>(null)
const form = ref<FlowlongNodeModel>({} as FlowlongNodeModel)
// 保留抽屉未保存的普通编辑，撤销本次未提交的 AI 参数。
watch(() => businessAi.enabled, enabled => {
  if (enabled || !drawer.value) return
  form.value.aiApproval = nodeConfig.value.aiApproval
  form.value.aiApprovalConfig = nodeConfig.value.aiApprovalConfig
    ? { ...nodeConfig.value.aiApprovalConfig } : undefined
})

// 驳回策略编辑值：0=未配置（默认终止），1/2/3 对应引擎策略
const rejectStrategyValue = ref(0)

// 退回目标仅列审批类节点（可重新审批），排除发起人与自身子树
const rejectTargetOptions = computed(() =>
  collect(designerRoot?.value ?? null, nodeConfig.value.nodeKey)
    .filter(opt => opt.type === 1 || opt.type === 3)
)

watch(rejectStrategyValue, (val) => {
  if (val === 0) {
    form.value.rejectStrategy = undefined
    form.value.rejectStart = undefined
    form.value.rejectTargetKey = undefined
  } else {
    form.value.rejectStrategy = val
    if (form.value.rejectStart === undefined) {
      form.value.rejectStart = 1
    }
  }
})

// 默认 AI 审批配置
const defaultAiApprovalConfig: FlowlongAiApprovalConfig = {
  enabled: true,
  provider: 'deepseek',
  modelName: 'deepseek-chat',
  confidenceThreshold: 80,
  fallbackStrategy: 'MANUAL',
  customPrompt: '',
  timeoutSeconds: 30
}

// 监听 AI 审批开关变化，自动初始化配置
watch(
  () => form.value.aiApproval,
  (val) => {
    if (val && !form.value.aiApprovalConfig) {
      form.value.aiApprovalConfig = { ...defaultAiApprovalConfig }
    }
    if (form.value.aiApprovalConfig) {
      form.value.aiApprovalConfig.enabled = val ?? false
    }
  }
)

watch(
  () => props.modelValue,
  (val) => {
    if (val) {
      nodeConfig.value = val
    }
  },
  { immediate: true }
)

const show = () => {
  form.value = JSON.parse(JSON.stringify(nodeConfig.value))
  // 驳回策略编辑值回填（未配置=0）
  rejectStrategyValue.value = form.value.rejectStrategy ?? 0
  // 票签默认门槛
  if (form.value.examineMode === 4 && form.value.passWeight === undefined) {
    form.value.passWeight = 50
  }
  // 初始化提醒配置默认值
  if (form.value.remindAuto && !form.value.remindChannels) {
    form.value.remindChannels = ['websocket']
  }
  if (form.value.remindAuto && !form.value.remindAdvanceMinutes) {
    form.value.remindAdvanceMinutes = 30
  }
  if (form.value.remindAuto && !form.value.remindIntervalHours) {
    form.value.remindIntervalHours = 24
  }
  // 初始化 AI 审批配置默认值
  if (form.value.aiApproval && !form.value.aiApprovalConfig) {
    form.value.aiApprovalConfig = {
      enabled: true,
      provider: 'deepseek',
      modelName: 'deepseek-chat',
      confidenceThreshold: 80,
      fallbackStrategy: 'MANUAL',
      customPrompt: '',
      timeoutSeconds: 30
    }
  }
  // 确保 AI 审批配置的 enabled 与开关状态一致
  if (form.value.aiApprovalConfig) {
    form.value.aiApprovalConfig.enabled = form.value.aiApproval ?? false
  }
  drawer.value = true
}

const editTitle = () => {
  isEditTitle.value = true
  nextTick(() => {
    nodeTitleRef.value?.focus()
  })
}

const saveTitle = () => {
  isEditTitle.value = false
}

const save = () => {
  // 驳回策略校验
  if (rejectStrategyValue.value === 3 && !form.value.rejectTargetKey) {
    ElMessage.warning('驳回策略为"退回指定节点"时必须选择目标节点')
    return
  }
  if (rejectStrategyValue.value === 0) {
    form.value.rejectStrategy = undefined
    form.value.rejectStart = undefined
    form.value.rejectTargetKey = undefined
  }
  // 票签权重合计提示（不阻断，合计≠100 时引擎按剩余权重计算）
  if (form.value.examineMode === 4 && form.value.setType === 1 && (form.value.nodeAssigneeList?.length || 0) > 0) {
    const total = (form.value.nodeAssigneeList || []).reduce((sum, a) => sum + (a.weight || 0), 0)
    if (total !== 100) {
      ElMessage.warning(`票签权重合计为 ${total}（建议 100），已按当前值保存`)
    }
  }
  // 确保 AI 审批配置的 enabled 与开关状态一致
  if (form.value.aiApprovalConfig) {
    form.value.aiApprovalConfig.enabled = form.value.aiApproval ?? false
  }
  // 如果关闭了 AI 审批，清除配置
  if (!form.value.aiApproval) {
    form.value.aiApprovalConfig = undefined
  }
  emit('update:modelValue', form.value)
  drawer.value = false
}

// 票签权重平均分配（100/n，余数补到第一人）
const averageWeights = () => {
  const list = form.value.nodeAssigneeList || []
  if (!list.length) return
  const base = Math.floor(100 / list.length)
  list.forEach(a => { a.weight = base })
  list[0].weight = 100 - base * (list.length - 1)
}

const delNode = () => {
  emit('update:modelValue', nodeConfig.value.childNode || null)
}

const delUser = (index: number) => {
  form.value.nodeAssigneeList?.splice(index, 1)
}

const delRole = (index: number) => {
  form.value.nodeAssigneeList?.splice(index, 1)
}

const selectHandle = (type: number, data: FlowlongNodeAssignee[]) => {
  select?.(type, data)
}

const changeSetType = () => {
  form.value.nodeAssigneeList = []
}

const toText = (nodeConfig: FlowlongNodeModel): string | false => {
  if (nodeConfig.setType == 1) {
    if (nodeConfig.nodeAssigneeList && nodeConfig.nodeAssigneeList.length > 0) {
      const users = nodeConfig.nodeAssigneeList.map((item) => item.name).join('、')
      return users
    } else {
      return false
    }
  } else if (nodeConfig.setType == 2) {
    return nodeConfig.examineLevel == 1
      ? '直接部门负责人'
      : `发起人的第${nodeConfig.examineLevel}级部门负责人`
  } else if (nodeConfig.setType == 3) {
    if (nodeConfig.nodeAssigneeList && nodeConfig.nodeAssigneeList.length > 0) {
      const roles = nodeConfig.nodeAssigneeList.map((item) => item.name).join('、')
      return '角色-' + roles
    } else {
      return false
    }
  } else if (nodeConfig.setType == 4) {
    return '发起人自选'
  } else if (nodeConfig.setType == 5) {
    return '发起人自己'
  } else if (nodeConfig.setType == 6) {
    return '审批人自选'
  } else if (nodeConfig.setType == 7) {
    return '连续多级部门负责人'
  } else if (nodeConfig.setType == 8) {
    return `表达式：${nodeConfig.expression || ''}`
  }
  return false
}
</script>

<style scoped lang="scss">
.weight-list {
  width: 100%;
  display: flex;
  flex-direction: column;
  gap: 6px;

  .weight-item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 2px 8px;
    background: #f5f7fa;
    border-radius: 4px;

    .weight-name {
      font-size: 13px;
      color: #606266;
    }
  }
}
</style>