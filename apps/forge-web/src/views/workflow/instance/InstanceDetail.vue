<template>
  <div class="app-container">
    <div v-if="!embedded" class="detail-header">
      <el-page-header @back="router.back()">
        <template #content>
          <span class="page-title">{{ instance?.processDefinitionName || '流程实例详情' }}</span>
        </template>
      </el-page-header>
    </div>

    <div v-loading="loading" class="detail-content">
      <div class="info-section">
        <!-- 实例信息 -->
        <el-card shadow="never" class="info-card">
          <template #header>
            <div class="card-header">
              <span>实例信息</span>
              <div class="instance-actions">
                <el-button
                  v-if="instance && instanceId && canSummarizeProgress"
                  size="small"
                  @click="progressDialogVisible = true"
                >
                  AI 进度摘要
                </el-button>
                <el-button
                  v-if="instanceId && canDiagnose"
                  size="small"
                  @click="diagnosisDialogVisible = true"
                >
                  排查异常
                </el-button>
                <el-button
                  v-if="!readOnly && !instance?.endTime"
                  v-permission="'workflow:instance:urge'"
                  type="warning"
                  size="small"
                  :loading="urging"
                  @click="handleUrge"
                >
                  催办
                </el-button>
                <el-button
                  v-if="!readOnly && !instance?.endTime"
                  v-permission="'workflow:instance:query'"
                  size="small"
                  @click="copyDialogVisible = true"
                >
                  抄送
                </el-button>
                <el-button
                  v-if="!readOnly && instance?.deleteReason"
                  v-permission="'workflow:instance:resume'"
                  type="success"
                  size="small"
                  :loading="resuming"
                  @click="handleResume"
                >
                  唤醒
                </el-button>
                <el-button type="primary" size="small" @click="diagramDialogVisible = true">
                  查看流程图
                </el-button>
                <el-button type="primary" size="small" plain @click="handlePrint">
                  打印
                </el-button>
              </div>
            </div>
          </template>
          <!-- 加载中不渲染，避免兜底文案（运行中/常规）随加载闪变；加载失败仍渲染占位 -->
          <el-descriptions v-if="instance || !loading" :column="isMobile ? 1 : 2" size="small" border>
            <el-descriptions-item label="流程编号">
              {{ instance?.processNo || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="流程名称">
              {{ instance?.processDefinitionName || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="发起人">
              {{ instance?.startUserName || '-' }}
            </el-descriptions-item>
            <el-descriptions-item label="发起时间">
              {{ formatDateTime(instance?.startTime) }}
            </el-descriptions-item>
            <el-descriptions-item label="状态">
              <el-tag v-if="!instance?.endTime" type="primary">运行中</el-tag>
              <el-tag v-else-if="instance?.deleteReason" type="danger">已终止</el-tag>
              <el-tag v-else type="success">已结束</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="紧急程度">
              <dict-value :dict-type="DICT_TYPE.WF_URGENT" :value="instance?.urgent ?? 0" />
            </el-descriptions-item>
            <el-descriptions-item v-if="!instance?.endTime" label="当前节点">
              <el-tag v-if="instance?.currentActivityName" type="warning">{{ instance.currentActivityName }}</el-tag>
              <span v-else style="color: #909399">-</span>
            </el-descriptions-item>
            <el-descriptions-item v-if="!instance?.endTime" label="处理人">
              <template v-if="instance?.currentAssigneeNames && instance.currentAssigneeNames.length > 0">
                {{ instance.currentAssigneeNames.join(', ') }}
              </template>
              <template v-else-if="instance?.currentCandidateNames && instance.currentCandidateNames.length > 0">
                <el-tag type="warning" size="small">待认领</el-tag>
                <span style="margin-left: 4px; color: #909399; font-size: 12px">{{ instance.currentCandidateNames.join(', ') }}</span>
              </template>
              <span v-else style="color: #909399">-</span>
            </el-descriptions-item>
            <el-descriptions-item label="业务标识">
              {{ instance?.businessKey || '-' }}
            </el-descriptions-item>
          </el-descriptions>
        </el-card>

        <!-- 业务单据卡（formType=20 业务表单，SPI 命中时展示；预览/附件经参与人鉴权代理端点） -->
        <BizViewCard
          v-if="bizViewData?.available && instance?.id"
          :instance-id="instance.id"
          :data="bizViewData"
        />

        <!-- 流程表单 -->
        <el-card v-else-if="formReady && formRule.length > 0" shadow="never" class="form-card">
          <template #header>申请表单</template>
          <form-create
            ref="formCreateRef"
            v-model="formData"
            :rule="formRule"
            :option="formOption"
          />
        </el-card>

        <!-- 申请数据兜底：无流程表单且无业务单据视图时平铺实例变量（剔除系统变量） -->
        <SnapshotCard v-else :variables="snapshotVariables" />

        <!-- 审批进度时间线（默认收起，点击头部展开） -->
        <el-card v-if="approvalNodes.length" shadow="never" class="timeline-card">
          <template #header>
            <div class="collapsible-header" @click="timelineExpanded = !timelineExpanded">
              <span>审批进度</span>
              <el-icon class="toggle-icon" :class="{ expanded: timelineExpanded }">
                <ArrowDown />
              </el-icon>
            </div>
          </template>
          <ApprovalTimeline v-show="timelineExpanded" :nodes="approvalNodes" />
        </el-card>

        <!-- AI 决策记录（分支路由 + 审批决策，两组皆空隐藏） -->
        <el-card v-if="aiDecisions && (aiDecisions.routings.length || aiDecisions.approvals.length)" shadow="never" class="timeline-card">
          <template #header>AI 决策记录</template>

          <div v-if="aiDecisions.routings.length" class="ai-decision-block">
            <div class="ai-decision-block__title">分支路由</div>
            <el-table :data="aiDecisions.routings" size="small">
              <el-table-column prop="createTime" label="时间" width="170">
                <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
              </el-table-column>
              <el-table-column label="网关" min-width="140">
                <template #default="{ row }">
                  {{ row.gatewayNodeName || row.gatewayNodeKey }}
                  <el-tag size="small" type="info" style="margin-left: 4px">{{ row.gatewayTypeName }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column label="选中分支" min-width="140">
                <template #default="{ row }">
                  <template v-if="row.selectedBranchNames.length">
                    <el-tag v-for="name in row.selectedBranchNames" :key="name" size="small" style="margin-right: 4px">
                      {{ name }}
                    </el-tag>
                  </template>
                  <span v-else style="color: #909399">未采纳（已降级）</span>
                </template>
              </el-table-column>
              <el-table-column prop="confidence" label="置信度" width="90" align="center">
                <template #default="{ row }">{{ row.confidence != null ? row.confidence : '-' }}</template>
              </el-table-column>
              <el-table-column label="状态" width="120" align="center">
                <template #default="{ row }">
                  <el-tag :type="aiStatusTagType(row.status)" size="small">{{ aiStatusText(row.status) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="reasoning" label="AI 理由" min-width="200" show-overflow-tooltip>
                <template #default="{ row }">{{ row.reasoning || '-' }}</template>
              </el-table-column>
            </el-table>
          </div>

          <div v-if="aiDecisions.approvals.length" class="ai-decision-block">
            <div class="ai-decision-block__title">审批决策</div>
            <el-table :data="aiDecisions.approvals" size="small">
              <el-table-column prop="createTime" label="时间" width="170">
                <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
              </el-table-column>
              <el-table-column prop="taskName" label="审批节点" min-width="140" />
              <el-table-column label="决策" width="100" align="center">
                <template #default="{ row }">
                  <el-tag :type="row.decision === 'APPROVE' ? 'success' : row.decision === 'REJECT' ? 'danger' : 'info'" size="small">
                    {{ row.decision === 'APPROVE' ? '通过' : row.decision === 'REJECT' ? '驳回' : '转人工' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="confidence" label="置信度" width="90" align="center">
                <template #default="{ row }">{{ row.confidence != null ? row.confidence : '-' }}</template>
              </el-table-column>
              <el-table-column label="状态" width="120" align="center">
                <template #default="{ row }">
                  <el-tag :type="aiStatusTagType(row.status)" size="small">{{ aiStatusText(row.status) }}</el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="reasoning" label="AI 理由" min-width="200" show-overflow-tooltip>
                <template #default="{ row }">{{ row.reasoning || '-' }}</template>
              </el-table-column>
            </el-table>
          </div>
        </el-card>

        <!-- 审批记录 -->
        <el-card shadow="never" class="timeline-card">
          <template #header>审批记录</template>
          <el-table v-if="comments.length" :data="comments" size="small">
            <el-table-column type="index" label="序号" width="50" align="center" />
            <el-table-column prop="userName" label="审批人" width="100" />
            <el-table-column prop="actionType" label="动作" width="80" align="center">
              <template #default="{ row }">
                <dict-value :dict-type="DICT_TYPE.WF_ACTION_TYPE" :value="row.actionType" />
              </template>
            </el-table-column>
            <el-table-column prop="taskName" label="任务名称" width="110" />
            <el-table-column prop="commentText" label="审批意见" min-width="200">
              <template #default="{ row }">
                <div class="comment-text">{{ row.commentText || '-' }}</div>
                <div v-if="row.attachments?.length" class="comment-attachments">
                  <el-link
                    v-for="att in row.attachments"
                    :key="att.id"
                    type="primary"
                    :underline="false"
                    class="attachment-link"
                    @click.stop="saveAttachmentById(att.id, att.originalName)"
                  >
                    <el-icon><Paperclip /></el-icon>{{ att.originalName }}
                  </el-link>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="createTime" label="时间" width="130">
              <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
            </el-table-column>
          </el-table>
          <el-empty v-else description="暂无审批记录" :image-size="60" />
        </el-card>
      </div>
    </div>

    <!-- 流程图弹窗 -->
    <FlowDiagramDialog
      v-model="diagramDialogVisible"
      :process-instance-id="instanceId"
    />

    <!-- 手动抄送弹窗 -->
    <InstanceCopyDialog
      v-model="copyDialogVisible"
      :instance-id="instanceId"
    />

    <InstanceDiagnosisDialog v-if="canDiagnose" v-model="diagnosisDialogVisible" :instance-id="instanceId" />
    <InstanceProgressSummaryDialog v-if="canSummarizeProgress" v-model="progressDialogVisible" :instance-id="instanceId" />

    <!-- 打印区域（屏幕隐藏，打印时挂到 body 顶层输出：实例信息/申请表单/审批记录） -->
    <div ref="printAreaRef" class="flow-print-area">
      <h1 class="print-title">{{ instance?.processDefinitionName || '流程审批单' }}</h1>
      <div class="print-meta">
        <span>流程编号：{{ instance?.processNo || instance?.id }}</span>
        <span>打印时间：{{ formatDateTime(printTime) }}</span>
      </div>

      <h2 class="print-section">一、实例信息</h2>
      <table class="print-table">
        <tbody>
          <tr>
            <th>流程名称</th>
            <td>{{ instance?.processDefinitionName || '-' }}</td>
            <th>业务标识</th>
            <td>{{ instance?.businessKey || '-' }}</td>
          </tr>
          <tr>
            <th>发起人</th>
            <td>{{ instance?.startUserName || '-' }}</td>
            <th>发起时间</th>
            <td>{{ formatDateTime(instance?.startTime) }}</td>
          </tr>
          <tr>
            <th>结束时间</th>
            <td>{{ instance?.endTime ? formatDateTime(instance.endTime) : '-' }}</td>
            <th>紧急程度</th>
            <td>{{ wfUrgentLabel(instance?.urgent ?? 0) }}</td>
          </tr>
          <tr>
            <th>当前状态</th>
            <td colspan="3">
              {{ instance?.endTime ? (instance.deleteReason ? `已终止（${instance.deleteReason}）` : '已结束') : `运行中（当前节点：${instance?.currentActivityName || '-'}）` }}
            </td>
          </tr>
        </tbody>
      </table>

      <!-- 业务单据（formType=20）：与界面「业务单据」卡对应，单据标题置首行 -->
      <template v-if="printBizAvailable">
        <h2 class="print-section">二、业务单据</h2>
        <table class="print-table">
          <tbody>
            <tr v-if="bizViewData?.title">
              <th class="print-form-label">单据标题</th>
              <td colspan="3">{{ bizViewData.title }}</td>
            </tr>
            <tr v-for="(row, rowIndex) in printBizRows" :key="rowIndex">
              <template v-for="item in row" :key="item.label">
                <th class="print-form-label">{{ item.label }}</th>
                <td :colspan="row.length === 1 ? 3 : 1">{{ formatBizViewField(item) }}</td>
              </template>
            </tr>
            <tr v-if="printAttachmentList">
              <th class="print-form-label">附件</th>
              <td colspan="3">{{ printAttachmentList }}</td>
            </tr>
          </tbody>
        </table>
      </template>

      <template v-else-if="printFormVisible">
        <h2 class="print-section">二、{{ printUseSnapshot ? '申请数据' : '申请表单' }}</h2>
        <table v-if="printUseSnapshot" class="print-table">
        <tbody>
          <tr v-for="(row, rowIndex) in printSnapshotRows" :key="rowIndex">
            <template v-for="(item, colIndex) in row" :key="item.key">
              <th class="print-form-label">{{ item.key }}</th>
              <td v-if="colIndex === 0 && row.length === 1" colspan="3">{{ item.value }}</td>
              <td v-else>{{ item.value }}</td>
            </template>
          </tr>
        </tbody>
      </table>
      <table v-else-if="printFormItems.length" class="print-table">
        <tbody>
          <!-- 与详情页栅格一致：一行两个属性，末行奇数项值列跨到行尾 -->
          <tr v-for="(row, rowIndex) in printFormRows" :key="rowIndex">
            <template v-for="(item, colIndex) in row" :key="item.field">
              <th class="print-form-label">{{ item.title }}</th>
              <td v-if="colIndex === 0 && row.length === 1" colspan="3">{{ printFormField(item.field) }}</td>
              <td v-else>{{ printFormField(item.field) }}</td>
            </template>
          </tr>
        </tbody>
      </table>
      </template>

      <h2 class="print-section">{{ printRecordSectionNo }}、审批记录</h2>
      <table v-if="printRecords.length" class="print-table print-records">
        <thead>
          <tr>
            <th style="width: 18%">审批节点</th>
            <th style="width: 14%">处理人</th>
            <th style="width: 14%">动作</th>
            <th style="width: 34%">审批意见</th>
            <th style="width: 20%">时间</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(record, index) in printRecords" :key="index">
            <td style="text-align: center">{{ record.nodeName }}</td>
            <td style="text-align: center">{{ record.userName }}</td>
            <td style="text-align: center">
              <!-- 打印用纯文本（发起人节点固定"提交"），不带字典标签样式 -->
              {{ record.actionText }}
            </td>
            <td class="print-pre">{{ record.comment || '-' }}</td>
            <td>{{ record.time ? formatDateTime(record.time) : '-' }}</td>
          </tr>
        </tbody>
      </table>
      <p v-else class="print-empty">（暂无审批记录）</p>
    </div>
  </div>
</template>

<script setup lang="ts">
import { saveAttachmentById } from '@/api/system'
import { ref, computed, watch, onMounted, nextTick } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, Paperclip } from '@element-plus/icons-vue'
import { processInstanceApi } from '@/api/workflow/process-instance'
import { hasPermission } from '@/directives/permission'
import { formApi } from '@/api/workflow/form'
import type { ProcessInstance, ApprovalNode, ApprovalComment, AiDecisionRecords, BizViewData } from '@/types/workflow'
import { formatDateTime } from '@/utils/dateFormat'
import { decodeFieldsDisabled } from '@/utils/formCreate'
import FlowDiagramDialog from '@/views/workflow/process/components/FlowDiagramDialog.vue'
import BizViewCard from '@/views/workflow/components/BizViewCard.vue'
import { formatBizViewField } from '@/views/workflow/components/bizViewFormat'
import SnapshotCard from '@/views/workflow/components/SnapshotCard.vue'
import ApprovalTimeline from './components/ApprovalTimeline.vue'
import InstanceCopyDialog from './components/InstanceCopyDialog.vue'
import InstanceDiagnosisDialog from './components/InstanceDiagnosisDialog.vue'
import InstanceProgressSummaryDialog from './components/InstanceProgressSummaryDialog.vue'
import { useInstanceDiagnosisAccess, useInstanceProgressAccess } from './useInstanceDiagnosisAccess'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'

const props = defineProps<{
  /** 实例ID：抽屉等嵌入场景注入；不传则取路由 query.id（页面模式） */
  instanceId?: string
  /** 嵌入模式：隐藏页面头与返回按钮（由容器提供标题） */
  embedded?: boolean
  /** 从业务单据查看审批时保留只读信息和进度。 */
  readOnly?: boolean
}>()

const { isMobile } = useResponsive()
const route = useRoute()
const router = useRouter()

const loading = ref(false)
const instance = ref<ProcessInstance | null>(null)
const approvalNodes = ref<ApprovalNode[]>([])
const comments = ref<ApprovalComment[]>([])
const aiDecisions = ref<AiDecisionRecords | null>(null)
const diagramDialogVisible = ref(false)
const diagnosisDialogVisible = ref(false)
const canDiagnose = useInstanceDiagnosisAccess()
const progressDialogVisible = ref(false)
const canSummarizeProgress = useInstanceProgressAccess()
watch([canDiagnose, canSummarizeProgress], ([diagnose, summarize]) => {
  if (!diagnose) diagnosisDialogVisible.value = false
  if (!summarize) progressDialogVisible.value = false
})
// 审批进度默认收起
const timelineExpanded = ref(false)

// ========== 打印（实例信息/申请表单/审批记录） ==========
const printAreaRef = ref<HTMLElement | null>(null)
// 毫秒时间戳（formatDateTime 字符串分支不认 ISO 格式）；打印瞬间刷新为当前时间
const printTime = ref<number>(Date.now())
const { getDictLabel: wfActionLabel } = useDict(DICT_TYPE.WF_ACTION_TYPE)
const { getDictLabel: wfUrgentLabel } = useDict(DICT_TYPE.WF_URGENT)

// 扁平化 form-create 规则（fcRow/col 嵌套 children）为 field/title 列表
const printFormItems = computed(() => {
  const items: { field: string; title: string }[] = []
  const walk = (rules: { field?: string; title?: string; children?: unknown[] }[] | undefined) => {
    for (const rule of rules || []) {
      if (rule.field && rule.title) {
        items.push({ field: rule.field, title: rule.title })
      }
      if (Array.isArray(rule.children)) {
        walk(rule.children as { field?: string; title?: string; children?: unknown[] }[])
      }
    }
  }
  walk(formRule.value)
  return items
})

// 两两成行（与详情页一行两属性对齐），末行奇数项由模板跨列补齐
const printFormRows = computed(() => {
  const rows: { field: string; title: string }[][] = []
  for (let i = 0; i < printFormItems.value.length; i += 2) {
    rows.push(printFormItems.value.slice(i, i + 2))
  }
  return rows
})

// 业务单据打印（formType=20）：结构化字段两两成行 + 附件清单文字（PDF 全文走业务模块自有打印）
const printBizAvailable = computed(() => !!(bizViewData.value?.available && instance.value?.id))
const printBizRows = computed(() => {
  const items = (bizViewData.value?.fields || []).filter(f => f.label)
  const rows: typeof items[] = []
  for (let i = 0; i < items.length; i += 2) {
    rows.push(items.slice(i, i + 2))
  }
  return rows
})
const printAttachmentList = computed(() =>
  (bizViewData.value?.attachments || []).map(a => a.name).filter(Boolean).join('、')
)

// 申请数据打印兜底：无表单且无业务单据视图时平铺实例变量（剔除系统变量，与界面 SnapshotCard 同口径）
const printSnapshotItems = computed(() => {
  if (printBizAvailable.value || formRule.value.length > 0) return [] as Array<{ key: string; value: string }>
  return Object.entries(snapshotVariables.value ?? {})
    .filter(([key]) => !key.startsWith('__'))
    .map(([key, raw]) => ({ key, value: formatSnapshotValue(raw) }))
})
const printSnapshotRows = computed(() => {
  const rows: Array<{ key: string; value: string }[]> = []
  for (let i = 0; i < printSnapshotItems.value.length; i += 2) {
    rows.push(printSnapshotItems.value.slice(i, i + 2))
  }
  return rows
})
const formatSnapshotValue = (raw: unknown): string => {
  if (raw === null || raw === undefined || raw === '') return '-'
  if (Array.isArray(raw)) return raw.length > 0 ? raw.map(v => String(v)).join('、') : '-'
  if (typeof raw === 'object') return JSON.stringify(raw)
  return String(raw)
}
const printUseSnapshot = computed(() =>
  formRule.value.length === 0 && !printBizAvailable.value && printSnapshotItems.value.length > 0
)
// 表单节显示条件：有流程表单或快照数据才出节，无数据整节不打印（含标题，不留「未配置表单」占位）
const printFormVisible = computed(() => printUseSnapshot.value || printFormItems.value.length > 0)

// 打印节序号：业务单据/表单节按实际存在动态编排
const printRecordSectionNo = computed(() => printBizAvailable.value || printFormVisible.value ? '三' : '二')

const printFormField = (field: string): string => {
  const value = formData.value?.[field]
  if (value == null || value === '') return '-'
  return String(value)
}

// 已到达节点的任务记录（未到达不输出）；发起人节点（activityType=0）动作固定显示"提交"
const printRecords = computed(() =>
  approvalNodes.value
    .filter(node => node.status !== 0)
    .flatMap(node => {
      const isStartNode = node.activityType === '0'
      const actionFallback = node.status === 1 ? '进行中' : '已完成'
      const rows = (node.tasks || []).map(task => ({
        nodeName: node.activityName,
        userName: task.userName,
        actionText: isStartNode
          ? '提交'
          : (task.actionType ? wfActionLabel(task.actionType) : actionFallback),
        comment: task.comment,
        time: task.endTime || task.createTime
      }))
      if (rows.length) return rows
      // 节点已到达但无任务明细（如自动通过/触发器节点），输出节点级记录
      return [{
        nodeName: node.activityName,
        userName: '-',
        actionText: isStartNode ? '提交' : actionFallback,
        comment: '',
        time: node.endTime || node.startTime
      }]
    })
)

const handlePrint = async () => {
  printTime.value = Date.now()
  await nextTick()
  const area = printAreaRef.value
  if (!area) return
  // 抽屉/弹窗带 transform 形成 containing block，打印区须挂到 body 顶层再输出
  const parent = area.parentNode
  document.body.appendChild(area)
  const restore = () => {
    parent?.appendChild(area)
    window.removeEventListener('afterprint', restore)
  }
  window.addEventListener('afterprint', restore)
  window.print()
  // Safari 等不触发 afterprint 的兜底：同步还原由打印快照机制兜住，视觉无残留
}
const copyDialogVisible = ref(false)
const urging = ref(false)

// 唤醒已结束实例（被驳回/终止/撤销/超时结束的可唤醒）
const resuming = ref(false)
const handleResume = async () => {
  try {
    await ElMessageBox.confirm('确定唤醒该流程？流程将恢复到上次中断的节点继续办理', '提示', { type: 'warning' })
    resuming.value = true
    await processInstanceApi.resume(instanceId.value)
    ElMessage.success('唤醒成功')
    getInstanceDetail()
  } catch {
    // 用户取消或后端错误
  } finally {
    resuming.value = false
  }
}

// AI 决策状态展示
const aiStatusTagType = (status: string): 'success' | 'warning' | 'danger' | 'info' => {
  if (status === 'SUCCESS') return 'success'
  if (status === 'TIMEOUT' || status === 'ERROR') return 'danger'
  if (status === 'FALLBACK' || status === 'LOW_CONFIDENCE' || status === 'FAILURE') return 'warning'
  return 'info'
}
const aiStatusText = (status: string): string => {
  const map: Record<string, string> = {
    SUCCESS: '已采纳',
    FALLBACK: '已降级',
    LOW_CONFIDENCE: '低置信度',
    TIMEOUT: '超时',
    ERROR: '异常',
    FAILURE: '失败'
  }
  return map[status] || status
}

// 催办当前全部活动审批任务
const handleUrge = async () => {
  let comment = ''
  try {
    const { value } = await ElMessageBox.prompt('将通知当前所有审批任务的处理人', '催办', {
      confirmButtonText: '催办',
      cancelButtonText: '取消',
      inputPlaceholder: '催办留言（选填）',
      inputType: 'textarea',
      inputValue: ''
    })
    comment = value || ''
  } catch {
    return
  }
  urging.value = true
  try {
    await processInstanceApi.urge(instanceId.value, comment ? { comment } : undefined)
    ElMessage.success('催办成功，已通知当前审批人')
  } finally {
    urging.value = false
  }
}

const instanceId = computed(() => props.instanceId || (route.query.id as string))

// 抽屉复用同一组件实例切换实例时重载
watch(() => props.instanceId, (val) => {
  if (val) getInstanceDetail()
})

// 表单相关
const formCreateRef = ref<any>(null)
const formRule = ref<any[]>([])
const formOption = ref({ submitBtn: false, resetBtn: false, disabled: true } as any)
const formData = ref<Record<string, any>>({})
const formReady = ref(false)

// 业务单据视图（formType=20）与实例变量快照（兜底展示）
const bizViewData = ref<BizViewData | null>(null)
const snapshotVariables = ref<Record<string, unknown> | null>(null)

// 获取实例详情
const getInstanceDetail = async () => {
  if (!instanceId.value) return
  loading.value = true
  formReady.value = false
  formRule.value = []
  bizViewData.value = null
  snapshotVariables.value = null
  try {
    const [instanceData, detailData, commentsData, aiDecisionsData, variablesData] = await Promise.allSettled([
      processInstanceApi.getById(instanceId.value),
      processInstanceApi.getApprovalDetail(instanceId.value),
      processInstanceApi.getComments(instanceId.value),
      processInstanceApi.getAiDecisions(instanceId.value),
      processInstanceApi.getVariables(instanceId.value)
    ])

    // 实例变量统一此处拉取：流程表单回填与快照兜底共用，避免重复请求
    if (variablesData.status === 'fulfilled') {
      snapshotVariables.value = variablesData.value || null
    }

    if (instanceData.status === 'fulfilled') {
      instance.value = instanceData.value
      // 已授权实例携带其绑定版本的表单信息，业务人员无需流程定义管理权限。
      if (instanceData.value?.processDefinitionId) {
        const processDef = instanceData.value
        try {
          // 业务表单流程（formType=20）：拉取业务单据视图；失败静默降级为快照兜底
          if (processDef.formType === 20) {
            try {
              bizViewData.value = await processInstanceApi.getBizView(instanceId.value)
            } catch { /* ignore */ }
          }
          if (processDef.formId && hasPermission('workflow:form:query')) {
            const formDefData = await formApi.getById(processDef.formId)
            if (formDefData.conf && formDefData.fields) {
              formRule.value = decodeFieldsDisabled(formDefData.fields)
              try {
                formOption.value = JSON.parse(formDefData.conf)
              } catch { /* ignore */ }
              formOption.value.submitBtn = false
              formOption.value.resetBtn = false
              formOption.value.disabled = true

              formData.value = snapshotVariables.value ? { ...snapshotVariables.value } : {}

              formReady.value = true

              nextTick(() => {
                if (formCreateRef.value) {
                  const fApi = formCreateRef.value.fApi || formCreateRef.value
                  if (fApi && fApi.disabled) {
                    fApi.disabled(true)
                  }
                }
              })
            }
          } else {
            formReady.value = true
          }
        } catch {
          formReady.value = true
        }
      } else {
        formReady.value = true
      }
    }

    if (detailData.status === 'fulfilled' && detailData.value) {
      approvalNodes.value = detailData.value.nodes || []
    }

    if (commentsData.status === 'fulfilled') {
      comments.value = commentsData.value || []
    }

    if (aiDecisionsData.status === 'fulfilled') {
      aiDecisions.value = aiDecisionsData.value || { routings: [], approvals: [] }
    }
  } catch (error) {
    console.error('获取实例详情失败:', error)
    ElMessage.error('获取实例详情失败')
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  getInstanceDetail()
})
</script>

<style scoped lang="scss">
// 审批意见保留审批时输入的换行
.comment-text {
  white-space: pre-wrap;
}

.comment-attachments {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 4px;

  .attachment-link {
    display: inline-flex;
    align-items: center;
    gap: 2px;
    width: fit-content;
    font-size: 12px;
  }
}

.detail-header {
  padding: 16px 20px;
  background: #fff;
  border-bottom: 1px solid #ebeef5;

  .page-title {
    font-size: 16px;
    font-weight: 600;
  }
}

.detail-content {
  padding: 8px 10px;

  .info-section {
    display: flex;
    flex-direction: column;
    gap: 8px;
    max-width: 900px;

    .info-card {
      .card-header {
        display: flex;
        justify-content: space-between;
        align-items: center;
        gap: 8px 12px;
        flex-wrap: wrap;
      }

      .instance-actions {
        display: flex;
        flex-wrap: wrap;
        gap: 6px;

        :deep(.el-button + .el-button) {
          margin-left: 0;
        }
      }
    }

    .collapsible-header {
      display: flex;
      justify-content: space-between;
      align-items: center;
      cursor: pointer;
      user-select: none;

      .toggle-icon {
        transition: transform 0.2s;
        color: var(--el-text-color-secondary);

        &.expanded {
          transform: rotate(180deg);
        }
      }
    }

    .form-card,
    .timeline-card {
      :deep(.el-card__body) {
        max-height: 500px;
        overflow-y: auto;
      }
    }

    .timeline-card {
      flex: 1;

      :deep(.el-card__body) {
        max-height: none;
        overflow-y: auto;
      }
    }
  }
}

@media (max-width: 768px) {
  .detail-content {
    .info-section {
      max-width: 100%;
    }
  }
}

.ai-decision-block {
  &:not(:first-child) {
    margin-top: 12px;
  }

  &__title {
    font-size: 13px;
    font-weight: 600;
    color: #646a73;
    margin-bottom: 8px;
  }
}
</style>

<!-- 打印样式：打印时只输出打印区（打印区会被临时挂到 body 顶层，须全局作用） -->
<style lang="scss">
.flow-print-area {
  display: none;
}

@media print {
  body * {
    visibility: hidden;
  }

  .flow-print-area,
  .flow-print-area * {
    visibility: visible;
  }

  .flow-print-area {
    display: block;
    position: absolute;
    left: 0;
    top: 0;
    width: 100%;
    box-sizing: border-box;
    padding: 16px;
    color: #000;
    background: #fff;

    .print-title {
      text-align: center;
      font-size: 20px;
      margin: 0 0 8px;
    }

    .print-meta {
      display: flex;
      justify-content: space-between;
      font-size: 12px;
      color: #333;
      margin-bottom: 12px;
    }

    .print-section {
      font-size: 15px;
      margin: 14px 0 6px;
    }

    .print-table {
      width: 100%;
      border-collapse: collapse;
      font-size: 13px;
      table-layout: fixed;

      th,
      td {
        border: 1px solid #333;
        padding: 5px 8px;
        text-align: left;
        word-break: break-all;
      }

      th {
        background: #f2f2f2;
        width: 15%;
        font-weight: 600;
      }

      thead th {
        text-align: center;
      }

      .print-form-label {
        width: 22%;
      }
    }

    .print-pre {
      white-space: pre-wrap;
    }

    .print-empty {
      font-size: 13px;
      color: #666;
    }
  }
}
</style>
