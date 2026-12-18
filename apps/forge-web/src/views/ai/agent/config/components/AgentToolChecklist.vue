<template>
  <div class="checklist">
    <div class="scope">
      <p>勾选后对本租户所有用户生效，仍需角色和资源权限。</p>
      <label v-if="policy.candidates.length" class="toggle">
        显示工具标识
        <el-switch v-model="showCodes" size="small" aria-label="显示工具标识" />
      </label>
    </div>
    <p v-if="!policy.revision">当前沿用入口范围。首次保存后，只允许勾选的工具，新注册的工具默认关闭。</p>
    <div v-if="usesPublicRead || usesFirst" class="notice" role="alert">
      <el-icon aria-hidden="true"><WarningFilled /></el-icon>
      <div>
        <p v-if="usesPublicRead">
          <strong>公开仓库查询将跳过人工待办</strong>
          新会话也可直接外发查询参数。仓库转为私有或无法核验时，系统会停止免审批查询。
        </p>
        <p v-if="usesFirst">
          <strong>首次审批仅在同一会话内有效</strong>
          首次批准并查询成功后，同一用户使用该 Agent 的同一仓库工具，后续单次查询可更换参数直接执行。新会话、换仓或修改白名单后需重新审批。
        </p>
      </div>
    </div>
    <el-empty v-if="!policy.candidates.length" :image-size="72" description="该 Agent 没有声明可用工具。" />
    <el-checkbox-group v-else v-model="codes" :disabled="saving" aria-label="租户工具白名单">
      <section v-for="group in groups" :key="group.name" class="tool-group" :aria-label="group.name">
        <div class="columns group-head">
          <h3>
            <el-icon aria-hidden="true"><component :is="group.icon" /></el-icon>
            {{ group.name }}
            <small>{{ group.items.length }}</small>
          </h3>
          <span>风险等级</span>
          <span>审批方式</span>
        </div>
        <div v-for="item in group.items" :key="item.code" class="columns tool-row">
          <el-checkbox :value="item.code" :aria-label="item.title" :title="item.title">
            <span class="tool-name">{{ item.name }}</span>
          </el-checkbox>
          <div v-if="item.source || showCodes" class="details">
            <span v-if="item.source" class="source">{{ item.source }}</span>
            <code v-if="showCodes">{{ item.code }}</code>
          </div>
          <dict-value class="risk" :dict-type="DICT_TYPE.AI_TOOL_RISK" :value="item.risk" />
          <div class="approval">
            <!-- 审批选项只取服务端下发的范围。未勾选表示禁止调用，旧接口仍只显示是否需要审批。 -->
            <template v-if="policy.approvals && item.approvalOptions?.length">
              <span v-if="!codes.includes(item.code)" class="disabled">{{ approvalLabel('DENY') }}</span>
              <span v-else-if="item.approvalOptions.length === 1" class="locked" title="平台锁定的审批方式无法调整">
                <el-icon aria-hidden="true"><Lock /></el-icon>{{ approvalLabel(item.approvalOptions[0]) }}
              </span>
              <el-select v-else :model-value="approvals[item.code]" :aria-label="item.title + '审批方式'"
                :disabled="saving" @update:model-value="emit('approval', item.code, $event)">
                <el-option v-for="option in item.approvalOptions" :key="option" :value="option" :label="approvalLabel(option)" />
              </el-select>
            </template>
            <el-tag v-else-if="item.requiresApproval" type="warning" size="small">需审批</el-tag>
          </div>
        </div>
      </section>
    </el-checkbox-group>
    <div v-if="external.length" class="external">
      <p><el-icon aria-hidden="true"><InfoFilled /></el-icon>MCP 仅限有权限的用户在独立对话中使用。查询参数会发往外部服务，结果交给模型总结。</p>
      <p v-if="needsPublicGrant">如需免审批，请先在「MCP 工具 → 工具授权」为支持的公开仓库开启免审批资格。</p>
    </div>
    <p v-if="policy.candidates.length && !codes.length" class="empty-warning" role="alert">
      保存后，本租户的该 Agent 将无法调用任何工具。
    </p>
  </div>
</template>

<script setup lang="ts">
import { computed, ref } from 'vue'
import { Connection, Grid, InfoFilled, Lock, WarningFilled } from '@element-plus/icons-vue'
import type { AgentToolPolicy, ToolApproval } from '@/api/ai/agentAccess'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'

// 分组只影响展示。白名单和审批方式均以原工具编码为键，保存与版本校验仍由抽屉统一处理。
const props = defineProps<{
  policy: AgentToolPolicy
  approvals: Record<string, ToolApproval>
  saving: boolean
  usesFirst: boolean
  usesPublicRead: boolean
}>()
const codes = defineModel<string[]>({ required: true })
const emit = defineEmits<{ approval: [code: string, mode: ToolApproval] }>()
const { getDictLabel: approvalLabel } = useDict(DICT_TYPE.AI_TOOL_APPROVAL)
const showCodes = ref(false)

// MCP 标题由服务编码、工具名和可选的仓库组成。未知格式原样显示，禁止用展示文本推断审批权限。
const tools = computed(() => props.policy.candidates.map(item => {
  const mcp = item.code.startsWith('mcp_')
  const parts = mcp ? item.title.split(' · ') : []
  const split = (parts.length === 2 || parts.length === 3) && /^[A-Z][A-Z0-9_]*$/.test(parts[0]) && parts.every(Boolean)
  const source = split ? [parts[0], parts[2]].filter(Boolean).join(' · ') : ''
  return { ...item, mcp, name: split ? parts[1] : item.title, source }
}))
const external = computed(() => tools.value.filter(item => item.mcp))
const groups = computed(() => [
  { name: '内置工具', icon: Grid, items: tools.value.filter(item => !item.mcp) },
  { name: 'MCP 工具', icon: Connection, items: external.value }
].filter(group => group.items.length))
const needsPublicGrant = computed(() => external.value.some(item =>
  item.approvalOptions?.includes('FIRST') && !item.approvalOptions.includes('NONE')))
</script>

<style scoped>
.checklist { min-width: 0; display: grid; gap: 14px; color: var(--el-text-color-regular); font-size: 13px; line-height: 1.6; }
.scope, .toggle, .group-head h3, .locked { display: flex; align-items: center; gap: 8px; }
.scope { justify-content: space-between; }
.toggle { flex: none; cursor: pointer; }
.tool-group { border: 1px solid var(--el-border-color-light); border-radius: 8px; overflow: hidden; font-size: 13px; }
.tool-group + .tool-group { margin-top: 16px; }
.columns {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 94px 120px;
  align-items: center;
  column-gap: 14px;
  padding: 9px 16px;
}
.group-head { text-align: center; background: var(--el-fill-color-light); color: var(--el-text-color-regular); }
.group-head h3 { font-size: 14px; font-weight: 600; color: var(--el-text-color-primary); }
.group-head .el-icon { color: var(--el-color-primary); font-size: 16px; }
.group-head small { font-size: 12px; font-weight: 400; color: var(--el-text-color-secondary); }
.tool-row { min-height: 52px; border-top: 1px solid var(--el-border-color-lighter); }
.tool-row:hover, .tool-row:focus-within { background: var(--el-fill-color-lighter); }
.tool-row .el-checkbox { margin: 0; min-width: 0; height: auto; }
.tool-row :deep(.el-checkbox__label) { padding-left: 10px; min-width: 0; white-space: normal; overflow-wrap: anywhere; }
.tool-name { color: var(--el-text-color-primary); line-height: 1.5; font-size: 14px; font-weight: 500; }
.details { grid-column: 1; grid-row: 2; padding-left: 24px; overflow-wrap: anywhere; line-height: 1.55; font-size: 12px; color: var(--el-text-color-secondary); }
.source, code { display: block; }
.risk, .approval { display: flex; align-items: center; justify-content: center; min-width: 0; }
.risk { grid-column: 2; }
.approval { grid-column: 3; }
.details ~ .risk, .details ~ .approval { grid-row: 1 / 3; }
.risk :deep(.el-tag) { margin-right: 0 !important; }
.locked { gap: 5px; }
.disabled { color: var(--el-text-color-secondary); }
.external { font-size: 12px; }
.external p { position: relative; padding-left: 20px; }
.external .el-icon { position: absolute; left: 0; top: 3px; font-size: 14px; color: var(--el-text-color-secondary); }
.notice { display: flex; gap: 9px; padding: 10px 12px; border-radius: 6px; background: var(--el-color-warning-light-9); }
.notice .el-icon { margin-top: 2px; color: var(--el-color-warning); font-size: 16px; }
.notice strong { display: block; font-weight: 600; color: var(--el-text-color-primary); }
.notice p + p { margin-top: 6px; }
.empty-warning { color: var(--el-color-danger); }
@media (max-height: 840px) {
  .checklist { gap: 10px; }
  .tool-group + .tool-group { margin-top: 12px; }
  .tool-row { min-height: 44px; padding-block: 6px; }
}
@media (max-width: 560px) {
  .scope { align-items: flex-start; }
  .columns { grid-template-columns: minmax(0, 1fr) 66px 96px; gap: 2px 8px; padding-inline: 10px; }
  .tool-row .el-checkbox { min-height: 32px; }
  .details { grid-column: 1 / -1; }
  .details ~ .risk, .details ~ .approval { grid-row: 1; }
  .approval :deep(.el-select__wrapper) { font-size: 13px; padding-inline: 8px; gap: 4px; }
}
@media (max-width: 359px) {
  .columns { grid-template-columns: minmax(0, 1fr) 64px 88px; column-gap: 4px; padding-inline: 8px; }
  .group-head h3 { gap: 4px; }
  .tool-name { font-size: 13px; }
}
</style>
