<template>
  <div class="app-container">
    <el-card shadow="never" class="search-card">
      <el-form :model="queryParams" inline @submit.prevent>
        <el-form-item v-if="focusId">
          <el-tag closable @close="clearFocus">待办 #{{ focusId }}</el-tag>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.status" placeholder="全部状态" clearable style="width: 160px">
            <el-option v-for="item in statusOptions" :key="item.dictValue" :label="item.dictLabel" :value="item.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never" class="table-card">
      <!-- 关闭单行省略和虚拟滚动，让行高随可见内容增长；列表最多展示四行，详情展示全文。 -->
      <vxe-table id="agentTodoTable" ref="tableRef" class="agent-todo-table" :data="tableData" :height="tableHeight" :loading="loading"
        :row-config="{ isHover: true }" stripe :show-overflow="false"
        :scroll-x="{ enabled: false }" :scroll-y="{ enabled: false }">
        <template v-if="!isMobile">
          <vxe-column type="seq" title="序号" width="60" :seq-method="seqMethod" />
          <vxe-column field="id" title="待办ID" width="90" />
          <vxe-column field="runId" title="运行ID" width="90" />
          <vxe-column field="title" title="标题" min-width="200" />
          <vxe-column title="内容" min-width="260">
            <template #default="{ row }">
              <span class="todo-content">{{ row.content }}</span>
            </template>
          </vxe-column>
          <vxe-column title="状态" width="100">
            <template #default="{ row }">
              <dict-value :dict-type="DICT_TYPE.AI_AGENT_TODO_STATUS" :value="row.status" />
            </template>
          </vxe-column>
          <vxe-column v-if="assignedOnly" title="执行状态" width="110">
            <template #default="{ row }">
              <dict-value :dict-type="DICT_TYPE.AI_AGENT_RUN_STATUS" :value="row.runStatus" />
            </template>
          </vxe-column>
          <vxe-column field="handlerName" title="处理人" width="100" />
          <vxe-column field="handleTime" title="处理时间" width="170">
            <template #default="{ row }">{{ row.handleTime ? formatDateTime(row.handleTime) : '-' }}</template>
          </vxe-column>
        </template>
        <vxe-column :title="isMobile ? '待办与操作' : '操作'" :width="isMobile ? undefined : 195" :fixed="isMobile ? undefined : 'right'">
          <template #default="{ row }">
            <div v-if="isMobile" class="mobile-todo">
              <strong>{{ row.title }}</strong>
              <dict-value :dict-type="DICT_TYPE.AI_AGENT_TODO_STATUS" :value="row.status" />
              <p class="todo-content">{{ row.content }}</p>
              <span>待办 #{{ row.id }} · 运行 #{{ row.runId }}</span>
            </div>
            <el-button type="primary" link size="small" @click.stop="handleDetail(row)">详情</el-button>
            <template v-if="row.status === 'PENDING'">
              <template v-if="row.approverIds && (!row.botReport || canReview)">
                <!-- BOT 的候选人即使有通用审批权也须持有专属权限。 -->
                <el-button type="success" link size="small" @click.stop="handle(row, true)">通过</el-button>
                <el-button type="danger" link size="small" @click.stop="handle(row, false)">驳回</el-button>
              </template>
              <template v-else-if="!row.botReport">
                <el-button v-permission="'ai:agent:approve'" type="success" link size="small" @click.stop="handle(row, true)">通过</el-button>
                <el-button v-permission="'ai:agent:reject'" type="danger" link size="small" @click.stop="handle(row, false)">驳回</el-button>
              </template>
            </template>
          </template>
        </vxe-column>
      </vxe-table>
      <TablePagination v-model:page-num="queryParams.pageNum" v-model:page-size="queryParams.pageSize"
        :total="total" @change="getList" />
    </el-card>

    <TodoDetailDialog v-model="detailVisible" :todo="currentTodo" />
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'
import TodoDetailDialog from './components/TodoDetailDialog.vue'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import { computed, ref, reactive, onMounted, onBeforeUnmount, watch, h } from 'vue'
import { botReportApi } from '@/api/ai/botReport'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance } from 'vxe-table'
import { getAgentTodos, agentApi } from '@/api/ai/agent'
import type { AgentTodo } from '@/api/ai/agent'
import { formatDateTime } from '@/utils/dateFormat'
import { useResponsive } from '@/composables/useResponsive'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'

defineOptions({ name: 'AiAgentTodo' })
const props = defineProps<{ assignedOnly?: boolean; focusId?: string }>()
const router = useRouter()
/** 离开精确定位后恢复本人指派范围，不能把通用审批列表带入个人待办。 */
function clearFocus() {
  void router.replace({ path: '/my/agent-todos' })
}
const store = useUserStore()
const { isMobile } = useResponsive()
const canReview = computed(() => hasPermission('ai:bot:approve') && hasPermission('ai:bot:query'))
let scope = 0
let pending = 0
let confirming = false

const { dictData: statusOptions } = useDict(DICT_TYPE.AI_AGENT_TODO_STATUS)
const { tableHeight } = useTableHeight()
const { seqMethod } = useTableSeq({
  currentPage: computed(() => queryParams.pageNum),
  pageSize: computed(() => queryParams.pageSize)
})

const tableRef = ref<VxeTableInstance | null>(null)
const loading = ref(false)
const tableData = ref<AgentTodo[]>([])
const total = ref(0)
const queryParams = reactive({ status: '', pageNum: 1, pageSize: 10 })

onMounted(() => {
  getList()
})

const getList = async () => {
  const token = ++pending
  loading.value = true
  try {
    // 指定编号仍须命中原候选人或通用审批权限。精确定位也允许已办理的记录回显最新状态。
    const result = await getAgentTodos({
      assignedOnly: props.focusId ? false : props.assignedOnly, todoId: props.focusId,
      status: queryParams.status || undefined, pageNum: queryParams.pageNum, pageSize: queryParams.pageSize
    })
    if (token !== pending) return
    tableData.value = result.records
    total.value = Number(result.total)
  } finally {
    if (token === pending) loading.value = false
  }
}

const handleQuery = () => { queryParams.pageNum = 1; getList() }
const handleReset = () => { queryParams.status = ''; handleQuery() }

const detailVisible = ref(false)
const currentTodo = ref<AgentTodo | null>(null)
const handleDetail = (row: AgentTodo) => {
  currentTodo.value = row
  detailVisible.value = true
}

function endScope() {
  if (confirming) ElMessageBox.close()
  scope++
  pending++
  detailVisible.value = false
  currentTodo.value = null
  tableData.value = []
  total.value = 0
}
// 已打开的正文也受各模板的业务权限约束，撤权后关闭弹窗并让迟到响应失效。
watch([() => store.tenantId, () => store.userInfo?.userId, canReview, () => store.userInfo?.permissions?.join(',')],
  () => { endScope(); handleQuery() })
watch(() => props.focusId, () => { endScope(); handleReset() })
onBeforeUnmount(endScope)

// 普通待办沿用原摘要。BOT 通过前必须重新取回本次冻结的正文，失权时仍能明确驳回。
const handle = async (row: AgentTodo, approved: boolean) => {
  if (confirming) return
  const token = scope
  let detail = row.content || '（无调用明细）'
  if (row.botReport && approved) {
    try {
      const text = await botReportApi.review(row.runId)
      if (token !== scope || confirming || !text || !canReview.value) return
      detail += '\n\n' + text
    } catch {
      if (token === scope) ElMessage.warning('无法核对汇报正文，未提交审批')
      return
    }
  }
  confirming = true
  ElMessageBox.prompt(
    h('div', null, [
      h('div', { class: 'todo-review-detail' }, detail),
      h('div', { style: 'margin-top:10px;color:var(--el-text-color-regular);' },
        approved ? '确认执行以上操作？可填写意见。' : '确认驳回以上操作？可填写意见。')
    ]),
    approved ? '通过确认' : '驳回确认',
    { type: 'warning', inputPlaceholder: '处理意见（可选）', customStyle: { maxWidth: '640px', width: '90%' } }
  ).then(async ({ value }) => {
    if (token !== scope) return
    const run = approved
      ? await agentApi.approveTodo(row.id, value).then(r => r.data)
      : await agentApi.rejectTodo(row.id, value).then(r => r.data)
    if (token !== scope) return
    ElMessage.success(run.status === 'CANCELLED' ? '已驳回，业务操作已取消' : `已提交，运行 #${run.id} 将继续执行`)
    getList()
  }).catch(() => { /* 取消 */ }).finally(() => { confirming = false })
}

</script>

<style scoped lang="scss">
.mobile-todo {
  margin: 8px 0 6px;
  overflow-wrap: anywhere;
  white-space: normal;
  strong { margin-right: 8px; }
  p { margin: 6px 0; }
  > span:last-child { font-size: 12px; color: var(--el-text-color-secondary); }
}

.agent-todo-table :deep(.vxe-body--column > .vxe-cell) {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 4;
  line-clamp: 4;
  overflow: hidden;
}

.todo-content {
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 12px;
}

:global(.el-message-box .todo-review-detail) {
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 13px;
  line-height: 1.6;
  max-height: 320px;
  overflow-y: auto;
  padding: 10px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
}
</style>
