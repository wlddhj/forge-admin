<template>
  <div class="chat-workspace" :class="{ 'is-mobile': isMobile }">
    <ChatHistory
      v-show="!isMobile || mobileHistoryOpen"
      ref="historyRef"
      :conversations="agentMode ? agentConversations : conversationList"
      :active-id="agentMode ? currentAgentConversationId : currentConversation?.id"
      :agent-mode="agentMode"
      :loading="agentMode ? agentHistoryLoading : chatHistoryLoading"
      :creating="creatingConversation"
      :show-back="isMobile"
      @back="closeMobileHistory"
      @create="handleCreateConversation"
      @select="handleHistorySelect"
      @rename="conversation => 'conversationId' in conversation
        ? handleRenameAgentConversation(conversation) : handleRenameConversation(conversation)"
      @delete="conversation => 'conversationId' in conversation
        ? handleDeleteAgentConversation(conversation) : handleDeleteConversation(conversation)"
    />

    <section v-show="!isMobile || !mobileHistoryOpen" class="chat-panel" aria-label="聊天">
      <header class="chat-header">
        <div class="chat-heading">
          <button
            v-if="isMobile"
            ref="historyToggle"
            type="button"
            class="history-toggle"
            aria-label="打开会话记录"
            @click="openMobileHistory"
          >
            <el-icon><ChatLineRound /></el-icon>
          </button>
          <h1 class="chat-title" :title="chatTitle">{{ chatTitle }}</h1>
          <el-button v-if="canUseMethods" class="memory-entry" text @click="methodsOpen = true">我的方法</el-button>
          <el-button v-if="canUseMemory" class="memory-entry" :icon="Collection" text @click="memoryOpen = true">
            长期记忆
          </el-button>
        </div>
        <div class="chat-settings">
          <el-select v-if="!agentMode" v-model="selectedModelId" :disabled="busy" class="chat-target" aria-label="模型" placeholder="选择模型" @change="assistant.manual">
            <el-option v-for="model in modelList" :key="model.id" :label="model.modelName" :value="model.id" />
          </el-select>
          <el-select v-else v-model="selectedAgentTarget" :disabled="busy || fromApplication" class="chat-target" aria-label="Agent 或团队" placeholder="选择 Agent / 团队" @change="assistant.manual">
            <el-option-group label="单 Agent">
              <el-option v-for="agent in agentList" :key="agent.agentCode" :label="agent.agentName"
                :value="'agent:' + agent.agentCode" />
            </el-option-group>
            <el-option-group v-if="teamList.length" label="团队协作（Supervisor 调度）">
              <el-option v-for="team in teamList" :key="team.teamCode" :label="`团队：${team.teamName}`"
                :value="'team:' + team.teamCode" />
            </el-option-group>
          </el-select>
          <label v-permission="'ai:agent:run'" class="mode-control">
            <span>Agent 模式</span>
            <el-switch v-model="agentMode" :disabled="busy || fromApplication" aria-label="Agent 模式" @change="assistant.manual" />
          </label>
        </div>
      </header>

      <el-alert v-if="warning" :title="warning" type="warning" :closable="false" show-icon />
      <div ref="messageContainerRef" class="message-container">
        <div v-if="showConversationEmpty" class="chat-empty">
          <div class="empty-icon"><el-icon><ChatDotRound /></el-icon></div>
          <h2>{{ emptyTitle }}</h2>
          <p v-if="emptyDescription">{{ emptyDescription }}</p>
          <el-button
            v-if="!agentMode && !currentConversation && canCreateConversation"
            type="primary" plain :icon="Plus" :loading="creatingConversation" @click="handleCreateConversation"
          >
            新建对话
          </el-button>
        </div>
        <template v-if="agentMode">
          <div v-for="(item, index) in agentSessions" :key="index" :class="['message-item', item.role]">
            <div class="message-avatar">
              <el-avatar v-if="item.role === 'user'" :size="32">{{ userStore.userInfo?.nickname?.charAt(0) ?? "U" }}</el-avatar>
              <el-avatar v-else :size="32" class="ai-avatar">AI</el-avatar>
            </div>
            <div class="message-content">
              <template v-if="item.role === 'user'">
                <div class="message-bubble">
                  <div v-for="(img, i) in item.images" :key="i" class="agent-image">
                    <el-image :src="img" :preview-src-list="item.images" fit="cover" style="width: 120px; height: 120px; border-radius: 6px" />
                  </div>
                  <MarkdownRenderer :content="item.content" />
                </div>
              </template>
              <template v-else>
                <div class="message-bubble">
                  <div v-if="item.approvalNotice" class="approval-notice">
                    <el-icon style="margin-right: 4px"><Checked /></el-icon>{{ item.approvalNotice }}
                  </div>
                  <AgentStepTimeline :frames="item.frames" :waiting="item.status === 'WAITING'" />
                  <template v-if="item.answer">
                    <el-divider style="margin: 8px 0" />
                    <MarkdownRenderer :content="item.answer" />
                    <div v-if="item.status === 'DONE' && item.runId" class="answer-actions">
                      <MemoryAction :run-id="item.runId" />
                      <ExperienceAction :run-id="item.runId" />
                      <el-button v-if="allowed && canViewAgent" link type="primary" size="small"
                        @click="assistant.inspect({ runId: item.runId })">
本轮参考
</el-button>
                    </div>
                  </template>
                </div>
              </template>
            </div>
          </div>
        </template>
        <template v-else>
          <div v-for="msg in messageList" :key="msg.id" :class="['message-item', msg.role]">
            <div class="message-avatar">
              <el-avatar v-if="msg.role === 'user'" :size="32">{{ userStore.userInfo?.nickname?.charAt(0) ?? "U" }}</el-avatar>
              <el-avatar v-else :size="32" class="ai-avatar">AI</el-avatar>
            </div>
            <div class="message-content">
              <div class="message-bubble">
                <div v-if="msg.reasoningContent" class="reasoning-block" :class="{ collapsed: !expandedReasoningIds.has(msg.id) }">
                  <div class="reasoning-header" @click="toggleReasoning(msg.id)">
                    <el-icon class="caret"><CaretRight /></el-icon>
                    <span>深度思考</span>
                  </div>
                  <div v-show="expandedReasoningIds.has(msg.id)" class="reasoning-body">
                    <MarkdownRenderer :content="msg.reasoningContent" />
                  </div>
                </div>
                <MarkdownRenderer v-if="msg.content" :content="msg.content" />
                <span v-if="msg.status === 0">回复未完成</span>
                <!-- 流式占位不提供入口，收到完成帧并读回正式回复后才允许提取。 -->
                <div v-if="msg.role === 'assistant'" class="answer-actions">
                  <MemoryAction :reply="msg" />
                  <el-button v-if="allowed && msg.status === 1" link type="primary" size="small"
                    @click="assistant.inspect({ replyId: msg.id })">
本轮参考
</el-button>
                </div>
              </div>
              <div class="message-time">{{ formatDateTime(msg.createTime) }}</div>
            </div>
          </div>
          <div v-if="currentConversation?.id === streamingConversationId && (streamingContent || streamingReasoning || connectingModel)" class="message-item assistant streaming">
            <div class="message-avatar">
              <el-avatar :size="32" class="ai-avatar">AI</el-avatar>
            </div>
            <div class="message-content">
              <div class="message-bubble">
                <div v-if="connectingModel" class="model-connecting">
                  <el-icon class="is-loading"><Loading /></el-icon>
                  正在连接模型，上游排队中…
                </div>
                <div v-if="streamingReasoning" class="reasoning-block" :class="{ collapsed: !streamingReasoningExpanded, active: reasoningActive }">
                  <div class="reasoning-header" @click="streamingReasoningExpanded = !streamingReasoningExpanded">
                    <el-icon class="caret"><CaretRight /></el-icon>
                    <span>{{ reasoningActive ? `深度思考中 ${reasoningSeconds}s` : `已深度思考 ${reasoningSeconds}s` }}</span>
                  </div>
                  <div v-show="streamingReasoningExpanded" class="reasoning-body">
                    <MarkdownRenderer :content="streamingReasoning" />
                  </div>
                </div>
                <MarkdownRenderer v-if="streamingContent" :content="streamingContent" />
              </div>
            </div>
          </div>
        </template>
      </div>

      <div v-if="selected" class="selected-method">
        <details>
          <summary>仅本轮使用 · {{ selected.title }}</summary>
          <div>{{ selected.instructions }}</div>
        </details>
        <el-button link type="primary" :disabled="busy" @click="selected = undefined">移除方法</el-button>
      </div>
      <div v-if="agentMode || (currentConversation && canCreateConversation)" class="composer-area">
        <div class="composer">
          <div v-if="agentMode && agentImages.length" class="agent-upload-preview">
            <el-image v-for="(img, i) in agentImages" :key="i" :src="img" fit="cover" class="upload-image" />
            <el-button link type="danger" size="small" @click="agentImages = []">清空</el-button>
          </div>
          <el-input
            ref="inputRef"
            v-model="inputMessage"
            type="textarea"
            :autosize="{ minRows: 2, maxRows: 5 }"
            aria-label="输入消息"
            :placeholder="agentMode ? '给 Agent 或团队发送消息…' : '输入消息…'"
            :disabled="busy"
            @keydown.enter.ctrl="handleSend"
          />
          <div class="composer-actions">
            <el-button v-if="agentMode" :icon="Picture" :disabled="busy" text @click="pickImages">
              添加图片
            </el-button>
            <input v-if="agentMode" ref="imageInputRef" type="file" accept="image/*" multiple hidden @change="onImagesPicked" />
            <span v-if="!isMobile" class="composer-shortcut">Ctrl + Enter 发送</span>
            <span v-else class="composer-spacer" />
            <el-button type="primary" :icon="Promotion" :loading="isStreaming"
              :disabled="busy || !inputMessage.trim() || (agentMode && !selectedAgentTarget)" @click="handleSend">
              发送
            </el-button>
          </div>
        </div>
      </div>
    </section>
    <PersonalMethodDrawer v-if="methodsOpen && canUseMethods" v-model="methodsOpen"
      :busy="busy" :disable-insert="!agentMode && !(currentConversation && canCreateConversation)"
      @pick="assistant.pick" @use="insertMethod" />
    <AssistantTurnDialog v-if="showing && turn && allowed" v-model="showing" :turn="turn" />
    <MemoryDrawer v-if="memoryOpen && canUseMemory" v-model="memoryOpen" />
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onUnmounted, onActivated, onDeactivated, nextTick, watch } from 'vue'
import { ChatDotRound, ChatLineRound, Collection, Picture, Plus, Promotion } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { useResponsive } from '@/composables/useResponsive'
import { useWebSocket } from '@/composables/useWebSocket'
import { useApplicationEntry } from '@/composables/useApplicationEntry'
import { hasPermission } from '@/directives/permission'
import { getModelList, AI_MODEL_TYPE_TEXT } from '@/api/ai/model'
import { createConversation, getConversationList, getConversationMessages, deleteConversation, updateConversationTitle, generateConversationTitle } from '@/api/ai/chat'
import { createSSE, parseSSEData } from '@/utils/sse'
import type { ModelConfigResponse } from '@/api/ai/model'
import type { ConversationResponse, MessageResponse } from '@/api/ai/chat'
import { formatDateTime } from '@/utils/dateFormat'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'
import AgentStepTimeline from './components/AgentStepTimeline.vue'
import { restoreAgentSteps } from './agentProgress'
import ChatHistory from './components/ChatHistory.vue'
import ExperienceAction from '../components/ExperienceAction.vue'
import PersonalMethodDrawer from './components/PersonalMethodDrawer.vue'
import MemoryDrawer from './components/MemoryDrawer.vue'
import MemoryAction from './components/MemoryAction.vue'
import type { MemoryId } from '@/api/ai/memory'
import AssistantTurnDialog from './components/AssistantTurnDialog.vue'
import { useChatAssistant, agentCodeFor } from './useChatAssistant'
import { getAgentConfigs, streamAgentChat, getAgentRun, getAgentRuns, getAgentSteps, getAgentConversations, agentApi } from '@/api/ai/agent'
import type { AgentConfig, AgentEventFrame, AgentConversation } from '@/api/ai/agent'
import { getAgentTeams } from '@/api/ai/agentTeam'
import type { AgentTeam } from '@/api/ai/agentTeam'

const userStore = useUserStore()
const { isMobile } = useResponsive()
const canCreateConversation = computed(() => hasPermission('ai:chat:create'))
const canUseMemory = computed(() => hasPermission('ai:memory:use'))
const memoryOpen = ref(false)
const canUseMethods = computed(() => hasPermission('ai:experience:submit') && hasPermission('ai:agent:query'))
const methodsOpen = ref(false)
const canViewAgent = computed(() => hasPermission('ai:agent:query'))
let identity = 0

// 用户可检查、修改或移除步骤，保留原输入，不触发发送或常驻召回。
function insertMethod(steps: string) {
  if (busy.value || !canUseMethods.value) return
  inputMessage.value += (inputMessage.value ? '\n\n' : '') + '请按以下方法处理本次问题。\n' + steps + '\n'
}

// 切离缓存页面、变更身份或失权时清空长期记忆面板。
function closeMemory() {
  methodsOpen.value = false
  memoryOpen.value = false
  assistant.closeTurn()
}

watch([() => userStore.tenantId, () => userStore.userInfo?.userId, canUseMemory, canUseMethods], closeMemory)
onDeactivated(closeMemory)

const historyRef = ref<InstanceType<typeof ChatHistory>>()
const historyToggle = ref<HTMLButtonElement>()
const mobileHistoryOpen = ref(false)
const creatingConversation = ref(false)

// 窄屏一次显示一个面板，切换后把键盘焦点移到当前可见的导航按钮。
const openMobileHistory = () => {
  mobileHistoryOpen.value = true
  nextTick(() => historyRef.value?.focusBack())
}

const closeMobileHistory = () => {
  if (!mobileHistoryOpen.value) return
  mobileHistoryOpen.value = false
  nextTick(() => historyToggle.value?.focus())
}

const modelList = ref<ModelConfigResponse[]>([])
const selectedModelId = ref<number>()
const conversationList = ref<ConversationResponse[]>([])
const chatHistoryLoading = ref(true)
let chatHistoryRequest = 0
const currentConversation = ref<ConversationResponse | null>(null)
const messageList = ref<MessageResponse[]>([])
const inputRef = ref()
const inputMessage = ref('')
const isStreaming = ref(false)
const streamingContent = ref('')
const streamingConversationId = ref<number>()
const messageContainerRef = ref<HTMLElement | null>(null)
/** 首帧未到时的连接中状态：上游排队/慢网络时给用户"在转"的反馈，而非黑屏干等 */
const connectingModel = ref(false)
let connectingTimer: number | null = null

// ========== 思考过程（reasoning_content）流式状态 ==========
const streamingReasoning = ref('')
const reasoningActive = ref(false)
const reasoningSeconds = ref(0)
const streamingReasoningExpanded = ref(true)
/** 历史消息中展开思考块的 msg.id 集合（默认折叠） */
const expandedReasoningIds = ref<Set<MessageResponse['id']>>(new Set())
let reasoningTimer: number | null = null

const startThinking = () => {
  if (reasoningActive.value) return
  reasoningActive.value = true
  streamingReasoningExpanded.value = true
  reasoningSeconds.value = 0
  reasoningTimer = window.setInterval(() => {
    if (reasoningActive.value) reasoningSeconds.value++
  }, 1000)
}

const stopThinking = () => {
  if (!reasoningActive.value) return
  reasoningActive.value = false
  streamingReasoningExpanded.value = false
  if (reasoningTimer != null) {
    clearInterval(reasoningTimer)
    reasoningTimer = null
  }
}

const resetThinking = () => {
  stopThinking()
  streamingReasoning.value = ''
  reasoningSeconds.value = 0
}

/** 流发起后 2 秒仍无任何帧 → 显示「连接中」；首个 reasoning/content 帧到达即解除 */
const startConnectingWatch = () => {
  stopConnectingWatch()
  connectingModel.value = false
  connectingTimer = window.setTimeout(() => {
    if (isStreaming.value && !streamingContent.value && !streamingReasoning.value) {
      connectingModel.value = true
    }
  }, 2000)
}

const stopConnectingWatch = () => {
  if (connectingTimer != null) {
    clearTimeout(connectingTimer)
    connectingTimer = null
  }
  connectingModel.value = false
}

const toggleReasoning = (msgId: MessageResponse['id']) => {
  const next = new Set(expandedReasoningIds.value)
  if (next.has(msgId)) {
    next.delete(msgId)
  } else {
    next.add(msgId)
  }
  expandedReasoningIds.value = next
}

const sseClient = createSSE()

// ===== Agent 模式 =====
const agentMode = ref(false)
const agentList = ref<AgentConfig[]>([])
const teamList = ref<AgentTeam[]>([])
/** Agent 模式目标：'agent:<code>' 或 'team:<code>' */
const selectedAgentTarget = ref('')
const selectedAgentCode = computed(() =>
  selectedAgentTarget.value.startsWith('agent:') ? selectedAgentTarget.value.slice(6) : '')
const selectedTeamCode = computed(() =>
  selectedAgentTarget.value.startsWith('team:') ? selectedAgentTarget.value.slice(5) : '')
const agentImages = ref<string[]>([])
const imageInputRef = ref<HTMLInputElement | null>(null)

interface AgentSessionItem {
  /** 仅在成功后可用作个人偏好的来源。 */
  runId?: MemoryId
  role: 'user' | 'assistant'
  content: string
  images?: string[]
  frames: AgentEventFrame[]
  answer: string
  status: 'RUNNING' | 'DONE' | 'WAITING' | 'FAILED'
  /** 审批已处理、运行尚未结束时的提示。仅凭运行中状态无法区分通过和驳回。 */
  approvalNotice?: string
}
const agentSessions = ref<AgentSessionItem[]>([])
const agentConversations = ref<AgentConversation[]>([])
const agentHistoryLoading = ref(false)
const currentAgentConversationId = ref<number>()

const selectedAgent = computed(() => agentList.value.find(a => a.agentCode === selectedAgentCode.value))
const selectedTeam = computed(() => teamList.value.find(t => t.teamCode === selectedTeamCode.value))
const chatTitle = computed(() => {
  if (!agentMode.value) return currentConversation.value ? currentConversation.value.title || '新对话' : '智能对话'
  const active = agentConversations.value.find(item => item.conversationId === currentAgentConversationId.value)
  return active?.title || (selectedTeam.value && `团队：${selectedTeam.value.teamName}`)
    || selectedAgent.value?.agentName || 'Agent 对话'
})
const showConversationEmpty = computed(() => agentMode.value
  ? !agentSessions.value.length
  : !messageList.value.length && !(streamingConversationId.value && currentConversation.value?.id === streamingConversationId.value))
const emptyTitle = computed(() => agentMode.value
  ? '开始 Agent 对话'
  : currentConversation.value ? '暂无消息' : '开始一段对话')
const emptyDescription = computed(() => {
  if (agentMode.value) return selectedAgentTarget.value ? '在下方输入消息，也可以附上图片。' : '先选择一个 Agent 或团队。'
  if (!canCreateConversation.value) return currentConversation.value ? '' : '从会话记录中选择一段对话。'
  if (currentConversation.value) return '在下方发送第一条消息。'
  return selectedModelId.value ? '新建对话，或从会话记录中继续。' : '先选择一个模型，再新建对话。'
})

/** 历史面板只负责展示，打开或新建会话时由页面切回聊天区。 */
const handleHistorySelect = (conversation: ConversationResponse | AgentConversation) => {
  if (busy.value) return
  assistant.clear()
  closeMobileHistory()
  return 'conversationId' in conversation
    ? handleSelectAgentConversation(conversation)
    : handleSelectConversation(conversation)
}

const handleCreateConversation = async () => {
  // 左栏和欢迎页共用提交状态，避免快速点击时重复创建会话。
  const token = identity
  if (busy.value || !await assistant.verify() || token !== identity || busy.value) return
  creatingConversation.value = true
  try {
    const created = agentMode.value ? await handleNewAgentConversation() : await handleNewConversation()
    if (created) {
      historyRef.value?.clearSearch()
      closeMobileHistory()
    }
  } finally {
    if (token === identity) creatingConversation.value = false
  }
}

/** WebSocket 实时消费审批恢复推送（轮询的秒级前置）：审批通过亮提示、完成立即回填 */
const { onNotification } = useWebSocket()
const unsubscribeNotification = onNotification(async (notification) => {
  const runId = notification.relatedId
  if (!runId) return
  const reply = findReplyByRunId(runId)
  if (!reply) return
  if (notification.type === 'AGENT_RUN_STATUS') {
    if (reply.status === 'WAITING') {
      reply.status = 'RUNNING'
      reply.approvalNotice = notification.content || '人工审批已处理，正在更新执行结果…'
      scrollToBottom()
    }
  } else if (notification.type === 'AGENT_RUN_EVENT') {
    // 恢复执行的过程帧（审批通过后 resume 事件经 WebSocket 回传），与 SSE 流同渲染
    try {
      const frame = JSON.parse(notification.content || '') as AgentEventFrame
      if (frame?.event) {
        if (reply.status === 'WAITING') reply.status = 'RUNNING'
        applyAgentFrame(reply, frame)
      }
    } catch { /* 帧解析失败忽略，完成推送/轮询兜底终态 */ }
  } else if (notification.type === 'AGENT_RUN') {
    // 完成推送先于轮询命中：直接拉一次 run 回填终态
    try {
      const run = await getAgentRun(runId)
      applyRunResult(reply, run)
    } catch { /* 拉取失败由轮询兜底 */ }
  }
})
onUnmounted(() => {
  identity++
  stream?.abort()
  unsubscribeNotification()
  sseClient.abort()
  if (reasoningTimer != null) clearInterval(reasoningTimer)
  stopConnectingWatch()
})

// 普通模型与 Agent 独立加载。旧租户的响应和应用中心导航不能覆盖新的选择。
async function loadModels() {
  const token = identity
  const models = hasPermission('ai:model:query') ? await getModelList(AI_MODEL_TYPE_TEXT).catch(() => []) : []
  if (token !== identity) return
  modelList.value = models.filter(model => model.status === 1)
  if (!modelList.value.length && hasPermission('ai:chat:query')) void loadConversations()
  else chatHistoryLoading.value = false
}

let targetRequest = 0
/** 两种来源分别鉴权。应用中心进入时禁止默认选中首项，迟到的原页面请求也不得恢复默认值。 */
async function loadTargets() {
  const requestId = ++targetRequest
  const [agents, teams] = await Promise.all([
    hasPermission('ai:agent:query') ? getAgentConfigs(1).catch(() => []) : [],
    hasPermission('ai:team:query') ? getAgentTeams(1).catch(() => []) : []
  ])
  if (requestId !== targetRequest) return
  agentList.value = agents
  teamList.value = teams
}

const pickImages = () => imageInputRef.value?.click()

const onImagesPicked = (e: Event) => {
  const token = identity
  const files = (e.target as HTMLInputElement).files
  if (!files) return
  const readers: Promise<string>[] = []
  for (const file of Array.from(files)) {
    if (file.size > 2 * 1024 * 1024) {
      ElMessage.warning(`图片 ${file.name} 超过 2MB，已跳过`)
      continue
    }
    readers.push(new Promise(resolve => {
      const reader = new FileReader()
      reader.onload = () => resolve(String(reader.result))
      reader.readAsDataURL(file)
    }))
  }
  Promise.all(readers).then(bases => {
    if (token !== identity) return
    agentImages.value = [...agentImages.value, ...bases].slice(0, 3)
  })
  ;(e.target as HTMLInputElement).value = ''
}

/** 终态回填（轮询与 WebSocket 推送共用）：成功/失败写回气泡 */
const applyRunResult = (reply: AgentSessionItem, run: { status: string; finalAnswer?: string | null; errorMsg?: string | null }) => {
  if (reply.status === 'DONE' || reply.status === 'FAILED') return
  if (run.status === 'SUCCEEDED') {
    reply.status = 'DONE'
    reply.approvalNotice = undefined
    reply.answer = run.finalAnswer || reply.answer || ''
    scrollToBottom()
  } else if (run.status === 'FAILED' || run.status === 'CANCELLED' || run.status === 'INVALID_OUTPUT') {
    reply.status = 'FAILED'
    reply.approvalNotice = undefined
    reply.answer = run.errorMsg ? `运行失败：${run.errorMsg}` : reply.answer
    scrollToBottom()
  } else if (run.status === 'RUNNING' && reply.status === 'WAITING') {
    reply.status = 'RUNNING'
    reply.approvalNotice = '人工审批已处理，正在更新执行结果…'
    scrollToBottom()
  } else if (run.status === 'WAITING_APPROVAL' && reply.status === 'RUNNING') {
    reply.status = 'WAITING'
    reply.approvalNotice = undefined
    scrollToBottom()
  }
}

/** 单帧应用（SSE 流与 WebSocket 恢复事件共用）：入时间线 + 终态/增量/中断分支 */
const applyAgentFrame = (reply: AgentSessionItem, frame: AgentEventFrame) => {
  reply.frames.push(frame)
  if (frame.event === 'FINAL' || frame.event === 'ERROR' || frame.event === 'APPROVAL_REQUIRED') {
    reply.approvalNotice = undefined
  }
  if (frame.event === 'FINAL' || frame.event === 'APPROVAL_REQUIRED') {
    const id = frame.data?.runId
    if (typeof id === 'string' || typeof id === 'number') reply.runId = id
  }
  if (frame.event === 'FINAL') {
    reply.answer = String(frame.data?.answer ?? '')
    reply.status = 'DONE'
  } else if (frame.event === 'CONTENT') {
    reply.answer = (reply.answer || '') + String(frame.data?.delta ?? '')
  } else if (frame.event === 'APPROVAL_REQUIRED') {
    reply.status = 'WAITING'
    if (reply.runId) pollRunResult(reply, reply.runId)
  } else if (frame.event === 'ERROR') {
    reply.status = 'FAILED'
    if (frame.data?.message) ElMessage.error(String(frame.data.message))
  }
  scrollToBottom()
}

/** 订阅按运行编号定位审批气泡，避免长整数编号转成数字后匹配到其他运行。 */
const findReplyByRunId = (runId: number | string): AgentSessionItem | undefined =>
  agentSessions.value.find(item =>
    item.role === 'assistant'
    && item.status !== 'DONE' && item.status !== 'FAILED'
    && String(item.runId) === String(runId)
  )

// 同一运行可能多次中断。只保留一个串行轮询，终态只补一次步骤。
const polling = new WeakSet<AgentSessionItem>()
const pollRunResult = (reply: AgentSessionItem, runId: number | string) => {
  if (!runId || polling.has(reply)) return
  polling.add(reply)
  let attempts = 0
  const token = identity
  const current = () => token === identity && agentSessions.value.includes(reply)
  const finished = () => reply.status === 'DONE' || reply.status === 'FAILED'
  const poll = async () => {
    if (!current()) return
    try {
      if (!finished()) {
        const run = await getAgentRun(runId)
        if (!current()) return
        applyRunResult(reply, run)
      }
    } catch {
      // 轮询失败忽略，下轮重试
    }
    if (!current()) return
    if (!finished() && ++attempts < 300) {
      setTimeout(poll, 3000)
      return
    }
    polling.delete(reply)
    // 其他节点的 WebSocket 帧可能无法送达。先展示答案，步骤接口失败也不影响已确认的终态。
    if (finished() && canViewAgent.value) {
      const steps = await getAgentSteps(runId).catch(() => [])
      if (!current()) return
      reply.frames = restoreAgentSteps(reply.frames, steps)
      scrollToBottom()
    }
  }
  setTimeout(poll, 3000)
}

/** Agent 会话列表 */
let agentHistoryRequest = 0
const loadAgentConversations = async () => {
  if (!hasPermission('ai:agent:query')) return
  const token = ++agentHistoryRequest
  agentHistoryLoading.value = true
  try {
    const list = await getAgentConversations()
    if (token === agentHistoryRequest) agentConversations.value = list
  } catch {
    // 忽略，不影响新对话
  } finally {
    if (token === agentHistoryRequest) agentHistoryLoading.value = false
  }
}

const handleNewAgentConversation = async () => {
  const token = identity
  const targetName = selectedTeam.value ? `团队：${selectedTeam.value.teamName}` : selectedAgent.value?.agentName || '对话'
  const conv = await createConversation({
    title: `Agent：${targetName}`
  })
  if (token !== identity) return false
  currentAgentConversationId.value = conv.id
  agentSessions.value = []
  loadAgentConversations()
  return true
}

const handleSelectAgentConversation = async (conv: AgentConversation) => {
  currentAgentConversationId.value = conv.conversationId
  await loadAgentHistory(conv.conversationId)
}

const handleRenameAgentConversation = (conv: AgentConversation) => {
  const token = identity
  ElMessageBox.prompt('请输入新的会话名称', '重命名', {
    inputValue: conv.title || '',
    inputValidator: (v: string) => (v && v.trim().length <= 50) || '名称不能为空且不超过 50 字',
  }).then(async ({ value }) => {
    if (token !== identity) return
    await updateConversationTitle(conv.conversationId, value.trim())
    if (token !== identity) return
    ElMessage.success('重命名成功')
    loadAgentConversations()
  }).catch(() => { /* 取消 */ })
}

const handleDeleteAgentConversation = (conv: AgentConversation) => {
  const token = identity
  ElMessageBox.confirm(`确定删除会话"${conv.title || 'Agent 对话'}"吗？其 ${conv.runCount} 次运行记录将一并删除。`, '提示', {
    type: 'warning'
  }).then(async () => {
    if (token !== identity) return
    await agentApi.removeConversation(conv.conversationId)
    if (token !== identity) return
    if (currentAgentConversationId.value === conv.conversationId) {
      currentAgentConversationId.value = undefined
      agentSessions.value = []
    }
    ElMessage.success('删除成功')
    loadAgentConversations()
  }).catch(() => { /* 取消 */ })
}

/** 加载指定 Agent 会话的运行记录渲染为问答对 */
const loadAgentHistory = async (conversationId?: number) => {
  const token = identity
  agentSessions.value = []
  try {
    const result = await getAgentRuns({
      triggerType: 'CONVERSATION',
      conversationId,
      pageNum: 1,
      pageSize: 50
    })
    // 用户可能在请求期间打开另一段会话。
    if (token !== identity || currentAgentConversationId.value !== conversationId) return
    const runs = (result.records || []).slice().reverse()
    for (const run of runs) {
      agentSessions.value.push({
        role: 'user', content: run.inputSummary || '', frames: [], answer: '', status: 'DONE'
      })
      const reply: AgentSessionItem = reactive({
        role: 'assistant', runId: run.id, content: '', frames: [], answer: run.finalAnswer || '', status: 'DONE'
      })
      if (run.status === 'WAITING_APPROVAL') {
        reply.frames.push({
          event: 'APPROVAL_REQUIRED', node: null, name: 'approval',
          data: { runId: run.id, todoId: null }
        })
        reply.status = 'WAITING'
        pollRunResult(reply, run.id)
      } else if (run.status === 'FAILED' || run.status === 'CANCELLED') {
        reply.answer = run.errorMsg ? `运行失败：${run.errorMsg}` : '运行失败'
        reply.status = 'FAILED'
      } else if (run.status === 'RUNNING') {
        reply.status = 'RUNNING'
        pollRunResult(reply, run.id)
      }
      agentSessions.value.push(reply)
    }
    scrollToBottom()
  } catch {
    // 无权限或接口异常时保持空白，不打断新对话
  }
}

watch(agentMode, (enabled) => {
  if (enabled) {
    loadAgentConversations()
  }
  scrollToBottom()
})

const assistant = useChatAssistant({
  model: selectedModelId, models: modelList, agents: agentList, teams: teamList,
  agentMode, agentTarget: selectedAgentTarget, canUseMethods,
  busy: () => isStreaming.value || creatingConversation.value,
  hasDraft: () => !!inputMessage.value || !!agentImages.value.length,
  hasSession: () => !!currentConversation.value || !!currentAgentConversationId.value,
  clearSession() {
    currentConversation.value = null
    messageList.value = []
    currentAgentConversationId.value = undefined
    agentSessions.value = []
  },
  async loadChoices() {
    await Promise.all([loadTargets(), loadModels()])
  }
})
const { selected, showing, turn, allowed, checking, warning } = assistant
const busy = computed(() => isStreaming.value || creatingConversation.value || checking.value)
let targetsReady: Promise<void>
// 从应用中心进入新上下文。旧会话仍可从历史找回，直到手动发送才创建新会话。
const fromApplication = useApplicationEntry('/ai/chat', async (key, current) => {
  await targetsReady
  if (!current() || !agentMode.value || selectedAgentTarget.value || currentAgentConversationId.value) return false
  selectedAgentTarget.value = agentCodeFor(key, agentList.value, teamList.value)
  return !!selectedAgentTarget.value
}, () => {
  if (isStreaming.value || creatingConversation.value || inputMessage.value || agentImages.value.length || selected.value) {
    ElMessage.warning('请先处理当前对话或未发送的内容，再从应用中心切换')
    return false
  }
  selectedAgentTarget.value = ''
  currentAgentConversationId.value = undefined
  agentSessions.value = []
  agentMode.value = hasPermission('ai:agent:run')
  assistant.clear()
  targetsReady = loadTargets()
  if (!modelList.value.length) void nextTick(loadModels)
  return true
})

let stream: AbortController | undefined
// 先失效所有旧请求，再释放缓存。即使创建会话的响应迟到，也不能将旧输入发送到新租户。
watch([() => userStore.tenantId, () => userStore.userInfo?.userId], () => {
  identity++
  assistant.clear()
  stream?.abort()
  sseClient.abort()
  stopConnectingWatch()
  resetThinking()
  isStreaming.value = creatingConversation.value = agentMode.value = false
  streamingContent.value = ''
  streamingConversationId.value = undefined
  currentConversation.value = null
  selectedModelId.value = undefined
  modelList.value = []
  conversationList.value = []
  messageList.value = []
  expandedReasoningIds.value.clear()
  titleGeneratedIds.clear()
  chatHistoryRequest++
  targetRequest++
  agentHistoryRequest++
  agentList.value = []
  teamList.value = []
  agentConversations.value = []
  agentHistoryLoading.value = false
  selectedAgentTarget.value = ''
  currentAgentConversationId.value = undefined
  agentSessions.value = []
  agentImages.value = []
  inputMessage.value = ''
}, { flush: 'sync' })

const handleAgentSend = async () => {
  const content = inputMessage.value.trim()
  if (!content || !selectedAgentTarget.value || isStreaming.value) return
  const token = identity
  isStreaming.value = true
  const images = [...agentImages.value]
  // 等会话预留成功后才消费输入和方法，预留失败允许用户原样重试。
  if (!currentAgentConversationId.value) {
    try {
      if (!await handleNewAgentConversation() || token !== identity) return
    } catch {
      if (token === identity) isStreaming.value = false
      return
    }
  }
  const personalMethod = assistant.consume()
  inputMessage.value = ''
  agentImages.value = []
  stream = new AbortController()

  agentSessions.value.push({ role: 'user', content, images, frames: [], answer: '', status: 'RUNNING' })
  // reactive：SSE/审批轮询等异步回调会跨渲染周期修改该对象，普通对象不触发视图更新
  const reply: AgentSessionItem = reactive({ role: 'assistant', content: '', frames: [], answer: '', status: 'RUNNING' })
  agentSessions.value.push(reply)
  scrollToBottom()

  await streamAgentChat(
    {
      agentCode: selectedAgentCode.value || undefined,
      teamCode: selectedTeamCode.value || undefined,
      conversationId: currentAgentConversationId.value,
      content,
      images,
      personalMethod
    },
    (frame) => {
      if (token === identity) applyAgentFrame(reply, frame)
    },
    (message) => {
      if (token !== identity) return
      reply.status = 'FAILED'
      ElMessage.error(message || 'Agent 执行失败')
      isStreaming.value = false
    },
    stream.signal
  )
  if (token !== identity) return
  stream = undefined
  isStreaming.value = false
  scrollToBottom()
  loadAgentConversations()
  // 首轮成功完成后 AI 生成会话标题（后端保留「Agent：」前缀；异步静默）
  const agentConvId = currentAgentConversationId.value
  if (agentConvId && reply.status !== 'FAILED') {
    const currentTitle = agentConversations.value.find(c => c.conversationId === agentConvId)?.title
    maybeGenerateTitle(agentConvId, content, currentTitle, (title) => {
      const item = agentConversations.value.find(c => c.conversationId === agentConvId)
      if (item) item.title = title
    })
  }
}

// ===== AI 自动生成会话标题（首轮回复完成后，fire-and-forget 静默）=====
/** 已请求过标题生成的会话（组件级防重；后端占位标题判定兜底） */
const titleGeneratedIds = new Set<number>()

/** 占位标题初筛：判定口径与后端 isPlaceholderTitle 保持一致 */
const isPlaceholderTitle = (title?: string | null): boolean =>
  !title || title === '新对话'
  || (title.startsWith('与 ') && title.endsWith(' 的对话'))
  || title.startsWith('Agent：')
  || title.startsWith('Agent:')

/** 按需生成标题；成功后由 applyTitle 把新标题写回各自的列表（普通对话 / Agent 会话） */
const maybeGenerateTitle = async (
  id: number,
  firstContent: string,
  currentTitle: string | null | undefined,
  applyTitle: (title: string) => void
) => {
  if (titleGeneratedIds.has(id) || (currentTitle != null && !isPlaceholderTitle(currentTitle))) return
  const token = identity
  titleGeneratedIds.add(id)
  try {
    const title = await generateConversationTitle(id, firstContent)
    if (title && token === identity) applyTitle(title)
  } catch {
    // 静默：失败保持默认标题，不打扰用户
  }
}

const loadConversations = async () => {
  const requestId = ++chatHistoryRequest
  chatHistoryLoading.value = true
  try {
    const result = await getConversationList({ pageNum: 1, pageSize: 50, modelId: selectedModelId.value })
    // 快速切换模型时，旧请求不能覆盖当前列表或提前结束加载状态。
    if (requestId === chatHistoryRequest) conversationList.value = result.list
  } catch {
    // 全局拦截器提示请求错误。
  } finally {
    if (requestId === chatHistoryRequest) chatHistoryLoading.value = false
  }
}

const handleNewConversation = async () => {
  if (!selectedModelId.value) {
    ElMessage.warning('请先选择模型')
    return false
  }
  const token = identity
  const model = modelList.value.find(m => m.id === selectedModelId.value)
  const conv = await createConversation({ modelId: selectedModelId.value, title: `与 ${model?.modelName} 的对话` })
  if (token !== identity) return false
  conversationList.value.unshift(conv)
  handleSelectConversation(conv)
  return true
}

const handleSelectConversation = async (conv: ConversationResponse) => {
  const token = identity
  if (currentConversation.value?.id !== conv.id) messageList.value = []
  currentConversation.value = conv
  const messages = await getConversationMessages(conv.id)
  if (token === identity && currentConversation.value?.id === conv.id) {
    messageList.value = messages
    scrollToBottom()
  }
}

const handleRenameConversation = (conv: ConversationResponse) => {
  const token = identity
  ElMessageBox.prompt('请输入新的会话名称', '重命名', {
    inputValue: conv.title || '',
    inputValidator: (v: string) => (v && v.trim().length <= 50) || '名称不能为空且不超过 50 字',
  }).then(async ({ value }) => {
    if (token !== identity) return
    await updateConversationTitle(conv.id, value.trim())
    if (token !== identity) return
    ElMessage.success('重命名成功')
    conv.title = value.trim()
  }).catch(() => { /* 取消 */ })
}

const handleDeleteConversation = (conv: ConversationResponse) => {
  const token = identity
  ElMessageBox.confirm('确定要删除该对话吗？', '提示', { type: 'warning' }).then(async () => {
    if (token !== identity) return
    await deleteConversation(conv.id)
    if (token !== identity) return
    conversationList.value = conversationList.value.filter(c => c.id !== conv.id)
    if (currentConversation.value?.id === conv.id) {
      currentConversation.value = null
      messageList.value = []
    }
    ElMessage.success('删除成功')
  }).catch(() => { /* 取消或接口错误，提示由拦截器处理 */ })
}

/** 流式请求始终绑定发起会话，收到提交确认后从服务端读取正式消息。 */
const handleSend = async () => {
  const token = identity
  if (busy.value || !inputMessage.value.trim() || !await assistant.verify() || token !== identity || busy.value) return
  if (agentMode.value) {
    await handleAgentSend()
    return
  }
  const conversation = currentConversation.value
  const content = inputMessage.value.trim()
  if (!content || !conversation || isStreaming.value) return

  inputMessage.value = ''
  isStreaming.value = true
  streamingConversationId.value = conversation.id
  streamingContent.value = ''
  resetThinking()
  startConnectingWatch()
  messageList.value.push({
    id: Date.now(),
    conversationId: conversation.id,
    role: 'user',
    content,
    createTime: new Date().toISOString()
  })
  scrollToBottom()

  let committed = false
  try {
    await sseClient.connectPost('/ai/chat/message/stream', {
      conversationId: conversation.id,
      content,
      personalMethod: assistant.consume()
    }, {
      requireDoneFrame: true,
      onReasoning: (text) => {
        if (token !== identity) return
        stopConnectingWatch()
        if (!reasoningActive.value) startThinking()
        streamingReasoning.value += text
        scrollToBottom()
      },
      onMessage: (frame) => {
        if (token !== identity) return
        const data = parseSSEData<{ content?: string; error?: boolean; message?: string }>(frame)
        if (data?.error) {
          throw new Error(data.message || 'AI 服务暂时不可用')
        }
        if (data?.content) {
          stopConnectingWatch()
          stopThinking()
          streamingContent.value += data.content
          scrollToBottom()
        }
      },
      onDone: () => { committed = true },
      onError: (error) => { if (token === identity) ElMessage.error(error.message || '发送失败') }
    })
    if (token !== identity) return
    if (currentConversation.value?.id === conversation.id) {
      const messages = await getConversationMessages(conversation.id)
      if (token !== identity) return
      if (currentConversation.value?.id === conversation.id) messageList.value = messages
    }
    if (committed) {
      // 后台刷新最近活动顺序，再回填标题，避免列表响应覆盖刚生成的标题。
      const refresh = selectedModelId.value === conversation.modelId ? loadConversations() : Promise.resolve()
      void refresh.then(() => token !== identity ? undefined : maybeGenerateTitle(conversation.id, content, conversation.title, (title) => {
        const item = conversationList.value.find(c => c.id === conversation.id)
        if (item) item.title = title
        if (currentConversation.value?.id === conversation.id) currentConversation.value.title = title
      }))
    }
  } catch {
    if (token === identity) ElMessage.error('读取会话失败，请重新打开会话')
  } finally {
    if (token === identity) finishStream()
  }
}

function finishStream() {
  streamingContent.value = ''
  streamingConversationId.value = undefined
  resetThinking()
  stopConnectingWatch()
  isStreaming.value = false
  scrollToBottom()
  nextTick(() => inputRef.value?.focus())
}

const scrollToBottom = () => {
  nextTick(() => {
    if (messageContainerRef.value) {
      messageContainerRef.value.scrollTop = messageContainerRef.value.scrollHeight
    }
  })
}

// keep-alive 缓存的页面切回本 tab 时，DOM 重新插入导致滚动位置被重置，需重新滚到底部
onActivated(() => {
  scrollToBottom()
})

watch(selectedModelId, () => {
  conversationList.value = []
  currentConversation.value = null
  messageList.value = []
  if (userStore.userInfo?.userId && hasPermission('ai:chat:query')) void loadConversations()
})
</script>

<style scoped lang="scss">
.chat-workspace {
  --chat-header-height: 60px;
  --chat-gutter: clamp(18px, 3%, 36px);
  // 用当前主题的背景色混合主色，让浅色和暗色模式下的正文都保持可读。
  --chat-accent-bg: color-mix(in srgb, var(--el-color-primary) 11%, var(--el-bg-color));
  --chat-accent-border: color-mix(in srgb, var(--el-color-primary) 23%, var(--el-bg-color));
  display: grid;
  grid-template-columns: clamp(210px, 24%, 272px) minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  height: 100%;
  min-height: 0;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 14px;
  background: var(--el-bg-color);
  color: var(--el-text-color-primary);
}

.chat-panel {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
}

.chat-header {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 20px;
  min-height: var(--chat-header-height);
  padding: 9px var(--chat-gutter);
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.chat-heading {
  display: flex;
  flex: 1 1 260px;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.memory-entry + .memory-entry {
  margin-inline-start: 0;
}

.memory-entry {
  flex: none;
  margin-inline-start: auto;
  padding-inline: 8px;
  color: var(--el-text-color-regular);
}

.selected-method {
  display: flex;
  align-items: start;
  justify-content: space-between;
  gap: 12px;
  padding: 8px 16px;
  margin: 0 auto;
  width: min(860px, 100%);
  box-sizing: border-box;
  font-size: 13px;
  background: var(--el-color-primary-light-9);
  border-radius: 8px;
  details { min-width: 0; overflow-wrap: anywhere; }
  summary { cursor: pointer; color: var(--el-color-primary); }
  details div { white-space: pre-wrap; max-height: 140px; overflow: auto; padding-top: 8px; }
}

// 按钮按权限独立显示，统一由操作行留出与回答的间距。
.answer-actions:not(:empty) {
  display: flex;
  align-items: center;
  margin-top: 10px;
}

.chat-title {
  overflow: hidden;
  font-size: 16px;
  font-weight: 650;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat-settings {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}

.chat-target {
  width: clamp(130px, 15vw, 210px);
  min-width: 0;

  :deep(.el-select__wrapper) {
    border-radius: 8px;
    background: var(--el-bg-color);
  }
}

.mode-control {
  display: flex;
  flex: none;
  align-items: center;
  gap: 7px;
  color: var(--el-text-color-regular);
  font-size: 12px;
}

.history-toggle {
  display: grid;
  flex: none;
  width: 36px;
  height: 36px;
  place-items: center;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-extra-light);
  color: var(--el-text-color-primary);
  font-size: 17px;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}

.message-container {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 22px var(--chat-gutter);
  scrollbar-width: thin;
}

.chat-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  min-height: 100%;
  padding: 16px 0;
  text-align: center;

  h2 {
    font-size: clamp(20px, 2vw, 26px);
    font-weight: 650;
    line-height: 1.3;
  }

  p {
    color: var(--el-text-color-secondary);
    font-size: 14px;
    line-height: 1.6;
  }

  .el-button {
    margin-top: 6px;
    border-radius: 8px;
  }
}

.empty-icon {
  display: grid;
  width: 58px;
  height: 58px;
  margin-bottom: 4px;
  place-items: center;
  border: 1px solid var(--chat-accent-border);
  border-radius: 16px;
  background: var(--chat-accent-bg);
  color: var(--el-color-primary);
  font-size: 28px;
}

.message-item,
.composer {
  max-width: 860px;
  margin-inline: auto;
}

.message-item {
  display: flex;
  gap: 10px;
  margin-bottom: 22px;

  &:last-child {
    margin-bottom: 0;
  }

  .message-avatar {
    flex: none;
  }

  .message-content {
    flex: 1;
    min-width: 0;
    overflow-wrap: anywhere;
  }

  &.user {
    flex-direction: row-reverse;

    .message-content {
      flex: 0 1 auto;
      max-width: min(80%, 680px);
    }

    .message-bubble {
      padding: 10px 14px;
      border-radius: 13px 4px 13px 13px;
      background: var(--chat-accent-bg);
    }

    .message-time {
      text-align: end;
    }
  }

  .ai-avatar {
    background: var(--chat-accent-border);
    color: var(--el-text-color-primary);
    font-weight: 650;
  }

  &.streaming .message-bubble {
    opacity: 0.85;
  }
}

.agent-image {
  margin-bottom: 6px;
}

.approval-notice {
  display: flex;
  align-items: center;
  margin-bottom: 8px;
  padding: 6px 10px;
  border-radius: 4px;
  background: var(--el-color-success-light-9);
  color: var(--el-color-success-dark-2);
  font-size: 13px;
}

.model-connecting {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
  padding: 6px 10px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.reasoning-block {
  margin-bottom: 8px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 6px;
  background: var(--el-fill-color-extra-light);
  overflow: hidden;

  .reasoning-header {
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 6px 10px;
    font-size: 13px;
    color: var(--el-text-color-secondary);
    cursor: pointer;
    user-select: none;

    .caret {
      font-size: 12px;
      transition: transform 0.2s;
    }

    &:hover {
      color: var(--el-text-color-primary);
    }
  }

  .reasoning-body {
    padding: 4px 12px 10px;
    font-size: 13px;
    line-height: 1.6;
    color: var(--el-text-color-secondary);
    word-break: break-word;
    max-height: 320px;
    overflow-y: auto;
  }

  &.collapsed .reasoning-header .caret {
    transform: rotate(0deg);
  }

  &:not(.collapsed) .reasoning-header .caret {
    transform: rotate(90deg);
  }

  &.active .reasoning-header span::after {
    content: ' …';
    animation: reasoning-blink 1s infinite;
  }
}

@keyframes reasoning-blink {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.2; }
}

.message-time {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-top: 4px;
}

.composer-area {
  flex: none;
  padding: 0 var(--chat-gutter) 16px;
  background: var(--el-bg-color);
}

.composer {
  display: grid;
  gap: 6px;
  padding: 7px;
  border: 1px solid var(--el-border-color);
  border-radius: 13px;
  background: var(--el-bg-color);

  &:focus-within {
    border-color: var(--el-color-primary);
  }

  :deep(.el-textarea__inner) {
    padding: 6px 7px;
    resize: none;
    box-shadow: none;
  }
}

.composer-actions {
  display: flex;
  align-items: center;
  gap: 8px;

  .el-button {
    margin: 0;
    border-radius: 7px;
  }
}

.composer-shortcut,
.composer-spacer {
  margin-inline-start: auto;
}

.composer-shortcut {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.agent-upload-preview {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  padding: 4px 6px 0;
}

.upload-image {
  width: 48px;
  height: 48px;
  border-radius: 6px;
}

.is-mobile {
  --chat-gutter: 12px;
  --chat-header-height: 54px;
  grid-template-columns: minmax(0, 1fr);
  border-radius: 10px;

  .chat-history {
    border-inline-end: 0;
  }

  .chat-heading {
    flex-basis: 100%;
  }

  .chat-settings {
    width: 100%;
  }

  .chat-target {
    flex: 1;
    width: auto;
  }

  .message-container {
    padding-block: 15px;
  }

  .composer-area {
    padding-bottom: 10px;
  }
}
</style>
