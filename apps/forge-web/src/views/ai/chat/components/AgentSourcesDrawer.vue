<template>
  <el-drawer v-model="visible" :title="(editing ? recovery ? '核对恢复' : '核对重试' : '本轮来源') + ' · 运行 #' + runId"
    :size="isMobile ? '100%' : '520px'" append-to-body destroy-on-close>
    <div v-loading="loading" class="source-body">
      <div v-if="failed" class="unavailable" role="alert">
        无法读取本轮来源，请核对权限或稍后再试。
        <el-button link type="primary" @click="load">重新读取</el-button>
      </div>
      <template v-if="source">
        <div v-if="editing && target" class="retry-editor">
          <strong>{{ target.team ? '团队' : 'Agent' }} · {{ target.name }}</strong>
          <p v-if="!recovery">将按当前配置在原会话中新建运行，重新校验权限和审批。可能再次向外部服务发送查询参数，并产生模型用量。</p>
          <label for="retry-question">{{ recovery ? '原问题' : '本次问题' }}</label>
          <el-input id="retry-question" v-model="content" type="textarea" :autosize="{ minRows: recovery && !incomplete ? 1 : 3, maxRows: 9 }"
            :resize="recovery && !incomplete ? 'none' : 'vertical'"
            :readonly="!!recovery && !incomplete"
            placeholder="请重新输入完整问题" />
          <p v-if="incomplete" class="warning">历史仅保留了问题摘要，请重新输入完整{{ recovery ? '原问题，内容须完全一致' : '问题' }}。</p>
          <small v-if="!recovery">仅提交上面的文字。原图片和单次个人方法不会带入。</small>
        </div>
        <div v-else-if="editing" class="unavailable" role="status">
          {{ source.retryRunId ? '本轮已重试，请查看下方关联运行。' : '当前无法重试，请核对原运行状态和权限。' }}
        </div>
        <TeamRecoveryPanel v-if="editing && recovery" v-model="selected" :plan="recovery" />
        <div v-else-if="recovery" class="availability" role="status">
          {{ recovery.failed.length ? '可恢复 ' + recovery.failed.length + ' 项失败分派' : '成员均已交付，可单独恢复总结' }}
          <small v-if="recovery.reused.length">沿用 {{ recovery.reused.length }} 项交付</small>
        </div>
        <div v-if="source.retryOfRunId || source.retryRunId" class="links">
          <el-button v-if="source.retryOfRunId" link type="primary" @click="emit('detail', source.retryOfRunId)">
            原运行 #{{ source.retryOfRunId }}
          </el-button>
          <el-button v-if="source.retryRunId" link type="primary" @click="emit('detail', source.retryRunId)">
            重试运行 #{{ source.retryRunId }}
          </el-button>
        </div>
        <TeamResultPanel v-if="!editing && source.teamResult" :result="source.teamResult" :tools="source.tools" @refresh="load" />
        <TeamUsagePanel v-if="source.teamBills && hasPermission('ai:cost:query')" :bills="source.teamBills"
          :recovered="!!source.retryOfRunId" @refresh="load" />
        <section v-if="documents.length">
          <h4><el-icon><Document /></el-icon>知识引用</h4>
          <p>点击位置查看片段。每次查看都会重新核对文档权限和原文。</p>
          <AgentCitations v-for="tool in documents" :key="tool.stepId" :agent-id="tool.agentId"
            :step-id="tool.stepId" :items="tool.citations" />
        </section>
        <section v-if="source.tools.length || canTrace">
          <div class="links">
            <h4><el-icon><Tools /></el-icon>工具调用</h4>
            <el-button v-if="canTrace" link type="primary" @click="history = true">MCP 诊断</el-button>
          </div>
          <div v-for="tool in source.tools" :key="tool.stepId" class="entry">
            <span class="seq">#{{ tool.seq }}</span>
            <span>{{ tool.title }} <small v-if="tool.sourceRunId && tool.sourceRunId !== source.runId">原运行 #{{ tool.sourceRunId }}</small></span>
            <DictValue :dict-type="DICT_TYPE.AI_TASK_STATE" :value="tool.success ? 'SUCCEEDED' : 'FAILED'" />
          </div>
        </section>
        <section v-if="source.skills.length">
          <h4><el-icon><Collection /></el-icon>本轮绑定的技能</h4>
          <div v-for="skill in source.skills" :key="skill.roleId + '/' + skill.ref" class="skill">
            <span>{{ skill.name }}</span>
            <small v-if="skill.roleId">{{ skill.roleId === '0' ? '主管' : '专家 #' + skill.roleId }}</small>
            <code>{{ skill.ref }}</code>
          </div>
        </section>
        <p v-if="source.restricted && !source.teamResult?.hidden" class="unavailable">部分来源已失效或无权查看。</p>
        <p v-else-if="!source.teamResult && !recovery && !source.skills.length && !source.tools.length" class="unavailable">本轮没有可展示的知识、技能或工具记录。</p>
        <p v-if="source.modelSteps" class="usage">
          已记录 {{ source.modelSteps }} 个模型步骤 · 输入 {{ source.tokensIn }} / 输出 {{ source.tokensOut }} tokens{{ source.teamBills ? '，步骤统计仅供参考' : '' }}
        </p>
      </template>
    </div>
    <template #footer>
      <div class="footer">
        <el-button link type="primary" @click="emit('detail', runId)">查看运行详情</el-button>
        <el-button @click="visible = false">{{ editing ? '取消' : '关闭' }}</el-button>
        <el-button v-if="target && !editing" type="primary" plain :disabled="busy" @click="edit">
          {{ recovery ? '核对并恢复' : '核对并重试' }}
        </el-button>
        <el-button v-if="editing && target" type="primary" :disabled="!ready"
          :loading="submitted" @click="confirm">
          {{ recovery ? '确认恢复' : '确认重试' }}
        </el-button>
      </div>
    </template>
    <McpHistoryDrawer v-if="history && canTrace" v-model="history" :run-id="String(runId)" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, ref, watch } from 'vue'
import { Collection, Document, Tools } from '@element-plus/icons-vue'
import { getAgentChatSources, type AgentChatSources, type ConfirmedRetry } from '@/api/ai/agent'
import DictValue from '@/components/DictValue.vue'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import AgentCitations from '../../agent/run/components/AgentCitations.vue'
import TeamResultPanel from './TeamResultPanel.vue'
import TeamRecoveryPanel from './TeamRecoveryPanel.vue'
import TeamUsagePanel from './TeamUsagePanel.vue'

const McpHistoryDrawer = defineAsyncComponent(() => import('../../mcp/components/McpHistoryDrawer.vue'))
const { isMobile } = useResponsive()
/** 每次打开时挂载。问题取自同一轮的用户消息，历史摘要可能截断，不能默认为完整问题。 */
const props = defineProps<{
  modelValue: boolean
  runId: string | number
  question: string
  archived: boolean
  retry: boolean
  busy: boolean
}>()
/** detail 只传运行编号，外层重新鉴权。retry 仅在用户核对文本并主动确认后触发一次。 */
const emit = defineEmits<{ 'update:modelValue': [boolean]; detail: [string | number]; retry: [ConfirmedRetry] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const history = ref(false)
const source = ref<AgentChatSources>()
const loading = ref(false)
const failed = ref(false)
const submitted = ref(false)
const editing = ref(props.retry)
const incomplete = computed(() => props.archived && props.question.length >= 400)
const content = ref(incomplete.value ? '' : props.question)
const target = computed(() => hasPermission('ai:agent:run') && source.value?.retryTarget || undefined)
const recovery = computed(() => target.value?.team ? source.value?.recovery : undefined)
const selected = ref<string[]>([])
let selectionFor: string | undefined
const ready = computed(() => !!content.value.trim() && !props.busy && !submitted.value
  && (!recovery.value?.failed.length || !!selected.value.length))
const canTrace = computed(() => source.value?.diagnostics && hasPermission('ai:mcp:query'))
// 已随结论展示的引用不再重复铺开。独立授权的其他文档仍可从知识引用查看。
const documents = computed(() => {
  const covered = new Set(editing.value ? [] : source.value?.teamResult?.findings.flatMap(f => f.contributions.flatMap(c => c.toolSeqs)))
  return source.value?.tools.filter(tool => tool.citations.length && !covered.has(tool.seq)) ?? []
})
let version = 0

// 片段和授权结果只在当前抽屉有效。切换身份、权限或会话后，旧请求不得覆盖正在查看的运行。
async function load() {
  const current = ++version
  failed.value = false
  source.value = undefined
  loading.value = true
  try {
    const data = await getAgentChatSources(props.runId)
    if (current !== version || !visible.value) return
    if (data.runId !== String(props.runId)) throw new Error('运行编号不匹配')
    // 刷新账单可能同时触发重新鉴权。不得重新勾选用户已经排除的分派。
    const available = data.recovery?.failed.map(item => item.ref) ?? []
    selected.value = selectionFor === data.runId ? selected.value.filter(key => available.includes(key)) : available
    selectionFor = data.runId
    source.value = data
  } catch {
    if (current === version) failed.value = true
  } finally {
    if (current === version) loading.value = false
  }
}
watch(() => [props.modelValue, props.runId], () => {
  if (visible.value) void load()
  else version++
}, { immediate: true })

async function edit() {
  editing.value = true
  await nextTick()
  const body = document.getElementById('retry-question')?.closest('.el-drawer__body')
  if (body) body.scrollTop = 0
}

function confirm() {
  const dest = target.value
  if (!dest || !editing.value || !ready.value) return
  submitted.value = true
  emit('retry', {
    retryOfRunId: String(props.runId), confirmed: true, content: content.value.trim(),
    ...(recovery.value ? { recoverAssignments: [...selected.value] } : {}),
    ...(dest.team ? { teamCode: dest.code } : { agentCode: dest.code })
  })
  visible.value = false
}
</script>

<style scoped lang="scss">
.source-body {
  min-height: 120px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  overflow-wrap: anywhere;
  font-size: 14px;
  line-height: 1.6;
  color: var(--el-text-color-regular);
  h4 { gap: 6px; margin: 0; color: var(--el-text-color-primary); }
  p, small { margin: 5px 0; font-size: 13px; color: var(--el-text-color-secondary); }
  .warning { color: var(--el-color-warning-dark-2); }
}
h4, .links, .skill, .footer { display: flex; flex-wrap: wrap; align-items: center; gap: 6px 10px; }
.links { justify-content: space-between; }
.entry {
  display: grid;
  align-items: center;
  grid-template-columns: 32px minmax(0, 1fr) auto;
  gap: 8px;
}
.entry, .skill { padding: 10px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.seq, code { font-size: 12px; color: var(--el-text-color-secondary); }
code { margin-left: auto; }
.unavailable, .retry-editor { padding: 12px 14px; background: var(--el-fill-color-light); border-radius: 8px; }
.availability { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; justify-content: space-between;
  padding: 8px 12px; border-radius: 8px; color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.retry-editor label { display: block; margin: 12px 0 4px; font-weight: 600; }
.footer { justify-content: flex-end; }
.footer .el-button, .links .el-button { margin-left: 0; }
.footer .el-button:first-child { margin-right: auto; }
</style>
