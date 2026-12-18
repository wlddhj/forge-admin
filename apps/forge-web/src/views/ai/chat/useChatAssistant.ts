import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch, type Ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { assistantApi, type MethodSelection, type TurnKey } from '@/api/ai/assistant'
import { methodApi, type PersonalMethod } from '@/api/ai/experiencePlus'
import type { AgentConfig } from '@/api/ai/agent'
import type { AgentTeam } from '@/api/ai/agentTeam'
import type { ModelConfigResponse } from '@/api/ai/model'
import { takeStart } from '../assistant/start'

interface Conversation {
  model: Ref<number | undefined>
  models: Ref<ModelConfigResponse[]>
  agents: Ref<AgentConfig[]>
  teams: Ref<AgentTeam[]>
  agentMode: Ref<boolean>
  agentTarget: Ref<string>
  canUseMethods: Ref<boolean>
  busy: () => boolean
  hasDraft: () => boolean
  hasSession: () => boolean
  clearSession: () => void
  loadChoices: () => Promise<void>
}

/** 将稳定主键解析为对话接口需要的编码，避免用名称、列表位置或另一类型的同号目标代替。 */
export function agentCodeFor(key: string, agents: AgentConfig[], teams: AgentTeam[]) {
  const agent = agents.find(a => 'agent:' + a.id === key && a.status === 1 && a.executionMode !== 'BUSINESS')
  const team = teams.find(t => 'team:' + t.id === key && t.status === 1)
  return agent ? 'agent:' + agent.agentCode : team ? 'team:' + team.teamCode : ''
}

/** 只预选目标和本轮方法。没有用户操作时不建会话、不发送，也不替换已有输入。 */
export function useChatAssistant(chat: Conversation) {
  const store = useUserStore()
  const route = useRoute()
  const router = useRouter()
  const allowed = computed(() => hasPermission('ai:assistant:query'))
  const owner = computed(() => [store.tenantId, store.userInfo?.userId].join('/'))
  const turn = ref<TurnKey>()
  const showing = ref(false)
  const selected = ref<{ choice: MethodSelection; title: string; instructions: string }>()
  const checking = ref(false)
  const warning = ref('')
  let automatic = ''
  let version = 0
  let mounted = false
  let paused = false

  function inspect(key: TurnKey) {
    turn.value = key
    showing.value = true
  }

  function closeTurn() {
    showing.value = false
    turn.value = undefined
  }

  function manual() {
    version++
    automatic = ''
    checking.value = false
    warning.value = ''
  }

  function clear() {
    manual()
    closeTurn()
    selected.value = undefined
  }

  function choose(row: PersonalMethod, epoch: number) {
    selected.value = {
      choice: { methodId: row.id, methodEpoch: epoch },
      title: row.title, instructions: row.instructions
    }
  }

  async function pick(row: PersonalMethod) {
    if (chat.busy() || !allowed.value || !chat.canUseMethods.value) return
    const token = ++version
    checking.value = true
    try {
      const profile = await assistantApi.setting()
      if (token === version && !chat.busy()) choose(row, profile.methodEpoch)
    } catch {
      if (token === version) ElMessage.warning('方法选择失败，请重试')
    } finally {
      if (token === version) checking.value = false
    }
  }

  function unavailable(message = '默认对话目标已停用或无权访问，请重新选择') {
    automatic = ''
    chat.model.value = undefined
    chat.agentTarget.value = ''
    warning.value = message
  }

  // 应用中心显式选择优先。助手跳转只消费一次，缓存页面有草稿时不改动原会话。
  async function initialize() {
    if (route.path !== '/ai/chat' || route.query.aiApp !== undefined || !store.userInfo?.userId) return
    const ticket = route.query.aiAssistant
    const start = takeStart(ticket, owner.value)
    if (ticket !== undefined) {
      const query = { ...route.query }
      delete query.aiAssistant
      void router.replace({ path: route.path, query, hash: route.hash })
      if (chat.busy() || chat.hasDraft() || selected.value) {
        ElMessage.warning('请先处理当前对话或未发送的内容，再从个人助手切换')
        return
      }
    }
    clear()
    const token = version
    chat.clearSession()
    checking.value = true
    try {
      const [, profile] = await Promise.all([
        chat.loadChoices(), allowed.value ? assistantApi.setting() : undefined
      ])
      if (token !== version || chat.busy() || chat.hasDraft()) return
      if (profile?.unavailable) return unavailable()
      const key = profile?.targetKey
      const model = key?.startsWith('model:') ? chat.models.value.find(m => 'model:' + m.id === key)
        : chat.models.value.find(m => m.isDefault === 1) ?? chat.models.value[0]
      const first = chat.agents.value.find(a => a.executionMode !== 'BUSINESS')
      const team = chat.teams.value[0]
      const agent = key && !key.startsWith('model:') ? agentCodeFor(key, chat.agents.value, chat.teams.value)
        : first ? 'agent:' + first.agentCode : team ? 'team:' + team.teamCode : ''
      if (key && (!profile?.targets.some(item => item.key === key) ||
        (key.startsWith('model:') ? !model : !agent))) return unavailable()
      automatic = key || ''
      chat.model.value = model?.id
      chat.agentTarget.value = agent
      chat.agentMode.value = key ? !key.startsWith('model:') : !!profile && !model && !!agent && hasPermission('ai:agent:run')
      if (ticket !== undefined && !start) ElMessage.warning('助手入口已失效，请重新选择个人方法')
      const method = start?.method
      if (method) {
        if (profile?.methodEpoch !== method.methodEpoch || !chat.canUseMethods.value) {
          ElMessage.warning('个人设置已变化，请重新选择方法')
          return
        }
        const row = await methodApi.get(method.methodId).catch(() => null)
        if (token !== version) return
        if (row) choose(row, method.methodEpoch)
        else ElMessage.warning('个人方法已失效，请重新选择')
      }
    } catch {
      if (token === version) unavailable('暂时无法读取个人设置，请手动选择对话目标')
    } finally {
      if (token === version) checking.value = false
    }
  }

  // 真正使用预选目标前复查，防止缓存页面沿用失权目标。旧方法即使在其他标签页重置也不能继续使用。
  async function verify() {
    if (checking.value) return false
    const current = selected.value
    if (!automatic && !current) return true
    const token = version
    checking.value = true
    try {
      const profile = await assistantApi.setting()
      if (token !== version || current !== selected.value) return false
      const reset = current && current.choice.methodEpoch !== profile.methodEpoch
      if (reset) selected.value = undefined
      if (automatic && (automatic !== profile.targetKey || profile.unavailable)) {
        unavailable('默认对话目标已变化，请重新选择后发送')
        return false
      }
      if (current && (reset || !chat.canUseMethods.value
        || !await methodApi.get(current.choice.methodId).catch(() => null))) {
        if (token === version) {
          selected.value = undefined
          ElMessage.warning('个人方法已失效，本次未发送，请检查后重试')
        }
        return false
      }
      return token === version && current === selected.value
    } catch {
      if (token === version) ElMessage.warning('无法核对个人设置，请稍后重试')
      return false
    } finally {
      if (token === version) checking.value = false
    }
  }

  // 只有实际开始发送才消费方法。下一轮既不自动传参，也不把方法原文写进输入框。
  function consume() {
    const choice = selected.value?.choice
    selected.value = undefined
    automatic = ''
    return choice
  }

  // 同一页面内切换身份时，等父组件同步清空旧会话后再按新账号加载。
  watch(owner, () => {
    if (mounted && !paused) void initialize()
  })
  watch(() => route.path === '/ai/chat' ? route.query.aiAssistant : undefined, ticket => {
    if (mounted && ticket !== undefined) void initialize()
  })
  watch([allowed, chat.canUseMethods], () => {
    if (automatic && !allowed.value) unavailable()
    selected.value = undefined
    closeTurn()
    version++
    checking.value = false
  }, { flush: 'sync' })
  onMounted(() => {
    mounted = true
    void initialize()
  })
  onDeactivated(() => { paused = true })
  onActivated(() => {
    if (!paused) return
    paused = false
    if (checking.value || chat.busy() || route.query.aiApp !== undefined || route.query.aiAssistant !== undefined) return
    // 返回缓存的会话只复核尚未发送的选择，不能自动替换当前会话或草稿。
    if (selected.value || chat.hasDraft() || chat.hasSession()) {
      if (selected.value || automatic) void verify()
    } else void initialize()
  })
  onBeforeUnmount(clear)
  return { allowed, selected, turn, showing, checking, warning, pick, inspect, closeTurn, consume, verify, manual, clear }
}
