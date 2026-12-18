<template>
  <el-drawer v-model="visible" :title="(knowledgeMode ? '个人知识库' : '租户工具白名单') + ' · ' + row?.agentName"
    :size="isMobile ? '100%' : '560px'" append-to-body destroy-on-close :close-on-click-modal="false"
    :close-on-press-escape="!saving" :show-close="!saving">
    <div v-loading="loading" class="access">
      <div v-if="failed" class="feedback">
        无法读取授权，请检查权限或重新加载。
        <el-button link type="primary" @click="load">重试</el-button>
      </div>
      <template v-else-if="knowledge">
        <el-alert :closable="false" show-icon type="info" title="仅供本人在当前租户使用"
          description="选择你已上传并解析完成的文档。独立对话与团队中的同一 Agent 共用此范围，定时任务不能读取。" />
        <el-alert v-if="!knowledge.toolsEnabled" type="warning" :closable="false"
          title="租户已关闭文档检索。仍可维护绑定，开放工具后才可使用。" />
        <el-alert v-if="knowledge.unavailable" type="warning" :closable="false"
          :title="knowledge.unavailable + ' 篇文档已失效，本次保存将清理这些绑定。'" />
        <div class="heading">
          <h3>已绑定 <small>{{ selected.length }} / 50</small></h3>
          <el-button v-if="selected.length" link type="danger" :disabled="saving" @click="selected = []">全部移除</el-button>
        </div>
        <p v-if="!selected.length">没有选择文档。保存空列表后，该 Agent 将无法检索个人文档。</p>
        <div v-for="doc in selected" :key="doc.id" class="entry">
          <div>{{ doc.fileName }} <small>#{{ doc.id }}</small></div>
          <el-button link type="danger" :disabled="saving" @click="remove(doc)">移除</el-button>
        </div>
        <h3>添加文档</h3>
        <div class="search">
          <el-input v-model="keyword" placeholder="按文件名搜索" clearable maxlength="100" aria-label="文件名"
            :disabled="saving" @keyup.enter="search" @clear="search" />
          <el-button :loading="searching" :disabled="saving" @click="search">搜索</el-button>
        </div>
        <p v-if="searchFailed" class="feedback">搜索失败，请重新搜索。</p>
        <p v-else-if="!searching">{{ results.length ? '显示最近匹配的文档，最多 30 篇。' : '没有匹配的已解析文档。' }}</p>
        <div v-for="doc in results" :key="doc.id" class="entry">
          <div>{{ doc.fileName }} <small>#{{ doc.id }}</small></div>
          <el-button link type="primary" :disabled="saving || selected.length >= 50 || includes(doc)"
            @click="add(doc)">
{{ includes(doc) ? '已选择' : '添加' }}
</el-button>
        </div>
      </template>
      <template v-else-if="policy">
        <el-alert type="info" :closable="false" show-icon title="对当前租户的所有用户生效"
          description="取消勾选会禁止调用。已启用的工具仍需满足角色和资源权限。平台锁定的审批方式无法调整。" />
        <div class="heading">
          <h3>允许的工具 <small>{{ codes.length }} / {{ policy.candidates.length }}</small></h3>
          <el-button link type="danger" :disabled="saving || !codes.length" @click="codes = []">全部关闭</el-button>
        </div>
        <p v-if="!policy.revision">当前沿用入口范围。首次保存后，只允许勾选的工具，新注册的工具默认关闭。</p>
        <p v-if="policy.candidates.some(item => item.code.startsWith('mcp_'))">
          MCP 仅供有调用权限的用户在独立对话中使用。查询参数会发往外部服务，结果会交给模型总结。
        </p>
        <p v-if="policy.candidates.some(item => item.approvalOptions?.includes('FIRST') && !item.approvalOptions.includes('NONE'))">
          如需免审批，请先在「MCP 工具 → 工具授权」开启 GitHub 公开仓库免审批资格。
        </p>
        <el-alert v-if="usesPublicRead" type="warning" :closable="false" show-icon title="公开仓库查询将跳过人工待办"
          description="对有调用权限的用户，新会话也可直接外发查询参数。仓库转为私有或无法核验时，系统会停止免审批查询。" />
        <el-alert v-if="usesFirst" type="warning" :closable="false" show-icon title="首次审批仅在同一会话内有效"
          description="首次批准并查询成功后，同一用户使用该 Agent 的同一仓库工具，后续单次查询可更换参数直接执行。新会话、换仓或修改白名单后需重新审批。" />
        <p v-if="!policy.candidates.length">该 Agent 没有声明可用工具。</p>
        <el-checkbox-group v-model="codes" :disabled="saving" aria-label="租户工具白名单">
          <div v-for="item in policy.candidates" :key="item.code" class="entry">
            <el-checkbox :value="item.code">
              <strong>{{ item.title }}</strong>
              <code>{{ item.code }}</code>
            </el-checkbox>
            <div class="badges">
              <dict-value :dict-type="DICT_TYPE.AI_TOOL_RISK" :value="item.risk" />
              <!-- 禁用仍沿用白名单语义。下拉项只来自平台提供的范围，字典仅负责翻译。 -->
              <template v-if="policy.approvals && item.approvalOptions?.length">
                <dict-value v-if="!codes.includes(item.code)" :dict-type="DICT_TYPE.AI_TOOL_APPROVAL" value="DENY" />
                <dict-value v-else-if="item.approvalOptions.length === 1" :dict-type="DICT_TYPE.AI_TOOL_APPROVAL"
                  :value="item.approvalOptions[0]" />
                <el-select v-else v-model="approvals[item.code]" :aria-label="item.title + '审批方式'" size="small"
                  class="approval" :disabled="saving">
                  <el-option v-for="option in item.approvalOptions" :key="option" :value="option" :label="approvalLabel(option)" />
                </el-select>
              </template>
              <el-tag v-else-if="item.requiresApproval" type="warning" size="small">需审批</el-tag>
            </div>
          </div>
        </el-checkbox-group>
        <p v-if="policy.candidates.length && !codes.length" class="feedback">保存后，本租户的该 Agent 将无法调用任何工具。</p>
      </template>
      <el-alert v-if="saveFailed" type="error" :closable="false" title="保存失败，已保留本次选择。若授权已变更，请重新打开核对。" />
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!changed || loading || failed" @click="save">
        {{ knowledgeMode ? '保存知识库' : '保存白名单' }}
      </el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { agentAccessApi, type AgentKnowledge, type AgentToolPolicy, type KnowledgeDocument, type ToolApproval } from '@/api/ai/agentAccess'
import type { AgentConfig } from '@/api/ai/agent'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'

// 父页按权限选择入口。一次仅装载和保存一个范围，切换行或关闭时废弃旧请求。
const props = defineProps<{ modelValue: boolean; row?: AgentConfig; mode: 'knowledge' | 'tools' }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const knowledgeMode = computed(() => props.mode === 'knowledge')
const { isMobile } = useResponsive()
const policy = ref<AgentToolPolicy>()
const knowledge = ref<AgentKnowledge>()
const codes = ref<string[]>([])
const { getDictLabel: approvalLabel } = useDict(DICT_TYPE.AI_TOOL_APPROVAL)
const approvals = ref<Record<string, ToolApproval>>({})
const usesFirst = computed(() => codes.value.some(code => approvals.value[code] === 'FIRST'))
const usesPublicRead = computed(() => codes.value.some(code => code.startsWith('mcp_') && approvals.value[code] === 'NONE'))
const selected = ref<KnowledgeDocument[]>([])
const results = ref<KnowledgeDocument[]>([])
const keyword = ref('')
const loading = ref(false)
const searching = ref(false)
const saving = ref(false)
const failed = ref(false)
const searchFailed = ref(false)
const saveFailed = ref(false)
let generation = 0
let searchVersion = 0

const includes = (doc: KnowledgeDocument) => selected.value.some(item => String(item.id) === String(doc.id))
const add = (doc: KnowledgeDocument) => {
  if (!includes(doc) && selected.value.length < 50) selected.value.push(doc)
}
const remove = (doc: KnowledgeDocument) => {
  selected.value = selected.value.filter(item => String(item.id) !== String(doc.id))
}
const changed = computed(() => {
  if (policy.value) {
    const old = policy.value.codes
    // 首次固定白名单有独立含义，即使保持全选也可保存。
    return !policy.value.revision || old.length !== codes.value.length || old.some(code => !codes.value.includes(code)
      || (policy.value?.approvals && approvals.value[code] !== policy.value.approvals[code]))
  }
  if (!knowledge.value) return false
  const old = knowledge.value.documents
  return !!knowledge.value.unavailable || old.length !== selected.value.length || old.some(doc => !includes(doc))
})

const search = async () => {
  if (!props.row || !knowledge.value) return
  const version = ++searchVersion
  searching.value = true
  searchFailed.value = false
  results.value = []
  try {
    const matches = await agentAccessApi.search(props.row.id, keyword.value.trim())
    if (version === searchVersion) results.value = matches
  } catch {
    if (version === searchVersion) searchFailed.value = true
  } finally {
    if (version === searchVersion) searching.value = false
  }
}

const load = async () => {
  const current = ++generation
  ++searchVersion
  knowledge.value = undefined
  policy.value = undefined
  selected.value = []
  codes.value = []
  approvals.value = {}
  keyword.value = ''
  results.value = []
  failed.value = saveFailed.value = loading.value = saving.value = searching.value = false
  if (!props.modelValue || !props.row) return
  loading.value = true
  try {
    if (knowledgeMode.value) {
      const data = await agentAccessApi.knowledge(props.row.id)
      if (current !== generation) return
      knowledge.value = data
      selected.value = [...data.documents]
      void search()
    } else {
      const data = await agentAccessApi.tools(props.row.id)
      if (current !== generation) return
      policy.value = data
      codes.value = [...data.codes]
      // 新勾选的工具使用服务端默认值。禁用时仅保留当前抽屉的选择，保存不提交未勾选项。
      for (const item of data.candidates) {
        if (item.approvalOptions?.length) approvals.value[item.code] = data.approvals?.[item.code] ?? item.approvalOptions[0]
      }
    }
  } catch {
    if (current === generation) failed.value = true
  } finally {
    if (current === generation) loading.value = false
  }
}
watch(() => [props.modelValue, props.row?.id, props.mode], load, { immediate: true })

const save = async () => {
  if (!props.row || !changed.value || saving.value) return
  const current = generation
  const id = props.row.id
  saving.value = true
  saveFailed.value = false
  try {
    if (policy.value) {
      const plan = codes.value.length ? '将允许 ' + codes.value.length + ' 个工具，其他工具将被禁用。' : '将禁用所有工具。'
      const notice = (usesFirst.value ? '首次审批通过并查询成功后，同一会话内可自动发送后续查询参数。' : '')
        + (usesPublicRead.value ? '免审批的 GitHub 工具在新会话也可直接发送查询参数，无需人工确认。' : '')
      const confirmed = await ElMessageBox.confirm(plan + notice + '变更会影响当前租户的所有用户及待审批任务，已有首次审批将失效。', '更新租户白名单',
        { type: 'warning', confirmButtonText: '确认更新', cancelButtonText: '取消' }).then(() => true, () => false)
      if (!confirmed || current !== generation) return
      if (policy.value.approvals) {
        const selected = Object.fromEntries(codes.value.map(code => [code, approvals.value[code]]))
        await agentAccessApi.updateTools(id, policy.value.revision, [...codes.value], selected)
      } else {
        await agentAccessApi.updateTools(id, policy.value.revision, [...codes.value])
      }
    } else if (knowledge.value) {
      await agentAccessApi.updateKnowledge(id, knowledge.value.revision, selected.value.map(doc => doc.id))
    } else return
    if (current !== generation) return
    ElMessage.success(knowledgeMode.value ? '个人知识库已更新' : '租户工具白名单已更新')
    visible.value = false
  } catch {
    if (current === generation) saveFailed.value = true
  } finally {
    if (current === generation) saving.value = false
  }
}
</script>

<style scoped>
.access { min-height: 160px; display: grid; gap: 12px; align-content: start; }
.heading, .entry, .search, .badges { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.heading, h3 { margin: 6px 0 0; }
h3 { font-size: 15px; color: var(--el-text-color-primary); }
p, small, code { margin: 0; font-size: 13px; font-weight: normal; line-height: 1.6; color: var(--el-text-color-secondary); }
.feedback { color: var(--el-color-danger); }
.entry { border-bottom: 1px solid var(--el-border-color-lighter); padding: 10px 0; font-size: 14px; }
.entry > div, .entry :deep(.el-checkbox__label) { min-width: 0; overflow-wrap: anywhere; white-space: normal; }
.entry .el-checkbox { margin: 0; min-width: 0; height: auto; }
.entry code { display: block; font-size: 12px; }
.badges { flex-shrink: 0; flex-wrap: wrap; }
.approval { width: 112px; }
@media (max-width: 500px) {
  .badges { flex-direction: column; align-items: end; }
}
</style>
