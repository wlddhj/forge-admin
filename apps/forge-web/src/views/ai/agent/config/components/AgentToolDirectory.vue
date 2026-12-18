<template>
  <el-dialog v-model="visible" :title="agent ? `${agent.agentName} · 工具范围` : title"
    width="960px" class="dialog-form-responsive" @closed="requestVersion++">
    <el-alert v-if="failed" title="工具信息加载失败" type="error" :closable="false" />
    <el-descriptions v-if="agent" :column="2" border class="tool-scope">
      <el-descriptions-item label="授权来源">{{ sourceLabels[agent.source] }}</el-descriptions-item>
      <el-descriptions-item label="Agent 状态">{{ agent.enabled ? '启用' : '停用' }}</el-descriptions-item>
      <el-descriptions-item v-if="agent.configuredCodes.length" label="配置允许的工具编码" :span="2">
        {{ agent.configuredCodes.join('、') }}
      </el-descriptions-item>
    </el-descriptions>
    <!-- spec-guard-disable-r4: 工具目录由已部署模块声明，全量展示便于查看归属 -->
    <!-- 多行内容随单元格撑开；停用虚拟滚动以免套用单行高度。 -->
    <vxe-table v-if="!failed" id="agentToolDirectoryTable" class="tool-directory"
      :data="tools" :loading="loading" :max-height="440"
      :empty-text="agent?.configuredCodes.length ? '工具由业务调用方按次提供' : '没有可展示的工具'"
      :row-config="{ isHover: true }" :row-style="{ height: '56px' }"
      :show-overflow="false" :scroll-x="{ enabled: false }" :scroll-y="{ enabled: false }">
      <vxe-column type="seq" title="序号" width="55" />
      <vxe-column title="工具" min-width="170">
        <template #default="{ row }">
          <div>{{ row.definition.title }}</div>
          <small>{{ row.definition.code }}</small>
        </template>
      </vxe-column>
      <vxe-column field="definition.module" title="模块" width="90" />
      <vxe-column title="范围与审批" min-width="150">
        <template #default="{ row }">
          <div>{{ availability(row) }}</div>
          <dict-value :dict-type="DICT_TYPE.AI_TOOL_RISK" :value="row.definition.risk" />
          <dict-value v-if="row.approvalMode" :dict-type="DICT_TYPE.AI_TOOL_APPROVAL" :value="row.approvalMode" />
          <small>{{ row.definition.effect === 'READ' ? '只读' : '写入' }}{{ !row.approvalMode && row.definition.requiresApproval ? ' · 需人工确认' : '' }}</small>
        </template>
      </vxe-column>
      <vxe-column field="definition.description" title="说明" min-width="190" />
      <vxe-column v-if="!agent" title="关联 Agent" min-width="155">
        <template #default="{ row }">
          <div v-for="entry in row.agents" :key="entry.code">
            {{ entry.name }}{{ entry.enabled ? '' : '（停用）' }}
          </div>
          <span v-if="!row.agents.length">—</span>
        </template>
      </vxe-column>
      <vxe-column title="参数" width="90" fixed="right">
        <template #default="{ row }">
          <el-popover trigger="click" placement="left" :width="360" :title="`${row.definition.title} · 参数 Schema`">
            <template #reference>
              <el-button type="primary" link size="small">查看</el-button>
            </template>
            <pre class="tool-schema">{{ JSON.stringify(row.definition.inputSchema, null, 2) }}</pre>
          </el-popover>
        </template>
      </vxe-column>
    </vxe-table>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { DICT_TYPE } from '@/constants/dict'
import { agentToolsApi } from '@/api/ai/agentTools'
import type { AgentToolItem, AgentTools } from '@/api/ai/agentTools'

const visible = ref(false)
const loading = ref(false)
const failed = ref(false)
const title = ref('工具目录')
const tools = ref<AgentToolItem[]>([])
const agent = ref<AgentTools>()
let requestVersion = 0

const sourceLabels: Record<AgentTools['source'], string> = {
  CONVERSATION: '按租户白名单、用户与入口取交集',
  BUSINESS_DEFINITION: '业务模块声明，按已授权资源开放',
  BUSINESS_CONFIG: '兼容业务配置，由调用入口绑定'
}

const availability = (row: AgentToolItem) => {
  if (row.definition.scope === 'BUSINESS') return row.available ? '按业务授权' : '当前未开放'
  if (!agent.value && row.definition.code === 'document_search') return '按个人绑定'
  return row.available ? '通用 · 可用' : '通用 · 不可用'
}

/** 打开完整目录或指定 Agent 的工具详情。仅应用最近一次请求的结果。 */
const open = async (id?: number) => {
  const version = ++requestVersion
  agent.value = undefined
  tools.value = []
  title.value = id === undefined ? '工具目录' : 'Agent 工具范围'
  loading.value = true
  failed.value = false
  visible.value = true
  try {
    if (id === undefined) {
      const result = await agentToolsApi.list()
      if (version === requestVersion) tools.value = result
    } else {
      const result = await agentToolsApi.get(id)
      if (version === requestVersion) {
        agent.value = result
        tools.value = result.tools
      }
    }
  } catch {
    if (version === requestVersion) failed.value = true
  } finally {
    if (version === requestVersion) loading.value = false
  }
}

defineExpose({ open })
</script>

<style scoped>
.tool-scope {
  margin-bottom: 12px;
}

.tool-directory :deep(.vxe-body--column > .vxe-cell) {
  padding-block: 8px;
  line-height: 20px;
  overflow-wrap: anywhere;
}

.tool-schema {
  max-height: 360px;
  overflow: auto;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
</style>
