<template>
  <aside class="chat-history" aria-label="会话记录">
    <div class="history-header">
      <div class="history-heading">
        <el-icon aria-hidden="true"><ChatLineRound /></el-icon>
        <h2>会话记录</h2>
      </div>
      <button
        v-if="showBack"
        ref="backButton"
        type="button"
        class="history-back"
        aria-label="返回聊天"
        @click="emit('back')"
      >
        <el-icon><Close /></el-icon>
      </button>
    </div>

    <div class="history-controls">
      <el-button v-if="canCreate" class="new-conversation" type="primary" :icon="Plus" :loading="creating" @click="emit('create')">
        新建对话
      </el-button>
      <el-input
        v-model="keyword"
        aria-label="搜索会话标题"
        placeholder="搜索会话"
        :prefix-icon="Search"
        clearable
      />
    </div>

    <div class="history-scroll" :aria-busy="loading">
      <div v-if="loading && !conversations.length" class="history-empty" role="status">
        <el-icon class="is-loading"><Loading /></el-icon>
        <span>正在加载会话</span>
      </div>
      <div v-else-if="!groups.length" class="history-empty" role="status">
        <el-icon><component :is="keyword.trim() ? Search : ChatLineRound" /></el-icon>
        <span>{{ keyword.trim() ? '没有匹配的会话' : '暂无会话记录' }}</span>
      </div>
      <section v-for="group in groups" :key="group.label" class="history-group">
        <h3>{{ group.label }}</h3>
        <ul>
          <li
            v-for="item in group.items"
            :key="item.id"
            class="history-row"
            :class="{ 'is-current': activeId === item.id }"
          >
            <button
              type="button"
              class="history-select"
              :aria-current="activeId === item.id ? 'true' : undefined"
              :title="item.title"
              @click="emit('select', item.conversation)"
            >
              <span class="history-icon"><el-icon><ChatLineRound /></el-icon></span>
              <span class="history-text">
                <span class="history-title">{{ item.title }}</span>
                <span v-if="item.detail" class="history-detail" :title="item.detail">{{ item.detail }}</span>
              </span>
            </button>
            <!-- 操作权限与对应的会话接口一致；无权限时不展示空菜单。 -->
            <el-dropdown
              v-if="canRename || canDelete"
              class="history-menu"
              trigger="click"
              placement="bottom-end"
              @command="handleCommand($event, item.conversation)"
            >
              <button type="button" class="history-more" :aria-label="`会话操作：${item.title}`">
                <el-icon><MoreFilled /></el-icon>
              </button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="canRename" command="rename" :icon="Edit">重命名</el-dropdown-item>
                  <el-dropdown-item v-if="canDelete" command="delete" :icon="Delete" :divided="canRename">
                    删除对话
                  </el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </li>
        </ul>
      </section>
    </div>
  </aside>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ChatLineRound, Close, Delete, Edit, Loading, MoreFilled, Plus, Search } from '@element-plus/icons-vue'
import type { AgentConversation } from '@/api/ai/agent'
import type { ConversationResponse } from '@/api/ai/chat'
import { hasPermission } from '@/directives/permission'
import { formatDate } from '@/utils/dateFormat'

type Conversation = ConversationResponse | AgentConversation

const props = defineProps<{
  /** 只传当前模式已加载的会话，保留接口返回的最近活动顺序。 */
  conversations: Conversation[]
  activeId?: number
  agentMode: boolean
  loading: boolean
  creating: boolean
  showBack: boolean
}>()
const emit = defineEmits<{
  back: []
  create: []
  /** 操作事件带回原始会话，由页面调用对应模式的接口。 */
  select: [conversation: Conversation]
  rename: [conversation: Conversation]
  delete: [conversation: Conversation]
}>()

const keyword = ref('')
const backButton = ref<HTMLButtonElement>()
const canCreate = computed(() => hasPermission('ai:chat:create'))
const canRename = computed(() => hasPermission('ai:chat:edit'))
const canDelete = computed(() => hasPermission('ai:chat:delete'))

watch(() => props.agentMode, () => {
  keyword.value = ''
})

const groups = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  const now = new Date()
  const today = formatDate(now)
  now.setDate(now.getDate() - 6)
  const weekStart = formatDate(now)

  const items = props.conversations.map(conversation => {
    const isAgent = 'conversationId' in conversation
    return {
      conversation,
      id: isAgent ? conversation.conversationId : conversation.id,
      title: conversation.title || (isAgent ? 'Agent 对话' : '新对话'),
      detail: isAgent ? `${conversation.runCount} 次运行` : conversation.modelName,
      date: formatDate(isAgent ? conversation.lastTime : (conversation.updateTime || conversation.createTime))
    }
  }).filter(item => item.title.toLowerCase().includes(query))

  // 接口已按活动时间倒序返回，分组只改变展示层级，缺失时间的会话归入「更早」。
  return [
    { label: '今天', items: items.filter(item => item.date === today) },
    { label: '最近 7 天', items: items.filter(item => item.date >= weekStart && item.date < today) },
    { label: '更早', items: items.filter(item => item.date < weekStart || item.date > today) }
  ].filter(group => group.items.length)
})

const handleCommand = (command: string, conversation: Conversation) => {
  if (command === 'rename') emit('rename', conversation)
  if (command === 'delete') emit('delete', conversation)
}

defineExpose({
  /** 移动端切到记录页后，将焦点放在返回按钮上。 */
  focusBack: () => backButton.value?.focus(),
  /** 新建成功后清除搜索词，确保新会话可以出现在列表里。 */
  clearSearch: () => { keyword.value = '' }
})
</script>

<style scoped lang="scss">
.chat-history {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--el-fill-color-extra-light);
  border-inline-end: 1px solid var(--el-border-color-lighter);
}

.history-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: var(--chat-header-height);
  padding: 0 18px;
}

.history-heading {
  display: flex;
  align-items: center;
  gap: 9px;
  color: var(--el-text-color-primary);

  .el-icon {
    color: var(--el-color-primary);
    font-size: 19px;
  }

  h2 {
    font-size: 15px;
    font-weight: 650;
  }
}

.history-controls {
  display: grid;
  gap: 10px;
  padding: 0 14px 14px;

  .new-conversation {
    width: 100%;
    height: 38px;
    border-radius: 8px;
    font-weight: 600;
  }

  :deep(.el-input__wrapper) {
    min-height: 36px;
    border-radius: 8px;
    background: var(--el-bg-color);
    --el-input-border-color: var(--el-border-color-lighter);
  }
}

.history-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 10px 14px;
  scrollbar-width: thin;
}

.history-group {
  & + & {
    margin-top: 12px;
  }

  h3 {
    padding: 6px 8px;
    color: var(--el-text-color-secondary);
    font-size: 12px;
    font-weight: 600;
  }

  ul {
    display: grid;
    gap: 2px;
    list-style: none;
  }
}

.history-row {
  position: relative;
  display: flex;
  align-items: center;
  border-radius: 9px;

  &:hover,
  &:focus-within {
    background: var(--el-fill-color-light);
  }

  &.is-current {
    background: var(--chat-accent-bg);

    &::before {
      position: absolute;
      inset-inline-start: 0;
      width: 3px;
      height: 22px;
      border-radius: 3px;
      background: var(--el-color-primary);
      content: '';
      pointer-events: none;
    }

    .history-icon {
      color: var(--el-color-primary);
    }

    .history-title {
      font-weight: 650;
    }
  }
}

.history-select {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 9px;
  min-width: 0;
  min-height: 52px;
  padding: 7px 8px 7px 11px;
  border: 0;
  border-radius: inherit;
  background: transparent;
  color: var(--el-text-color-primary);
  font: inherit;
  text-align: start;
  cursor: pointer;
}

.history-icon {
  display: grid;
  flex: none;
  width: 29px;
  height: 29px;
  place-items: center;
  border-radius: 7px;
  background: var(--el-bg-color);
  color: var(--el-text-color-secondary);
  font-size: 15px;
}

.history-text {
  display: grid;
  gap: 3px;
  min-width: 0;
}

.history-title,
.history-detail {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.history-title {
  font-size: 13px;
  font-weight: 500;
}

.history-detail {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.history-menu {
  flex: none;
  margin-inline-end: 5px;

  @media (hover: hover) and (pointer: fine) {
    opacity: 0;

    .history-row:is(:hover, :focus-within, .is-current) &,
    &:has([aria-expanded='true']) {
      opacity: 1;
    }
  }
}

.history-more,
.history-back {
  display: grid;
  width: 34px;
  height: 34px;
  place-items: center;
  border: 0;
  border-radius: 7px;
  background: transparent;
  color: var(--el-text-color-secondary);
  font-size: 15px;
  cursor: pointer;

  &:hover,
  &[aria-expanded='true'] {
    background: var(--el-fill-color);
    color: var(--el-text-color-primary);
  }
}

.history-select:focus-visible,
.history-more:focus-visible,
.history-back:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: -2px;
}

.history-empty {
  display: grid;
  justify-items: center;
  gap: 9px;
  padding: 28px 8px;
  color: var(--el-text-color-secondary);
  font-size: 13px;

  .el-icon {
    font-size: 23px;
  }
}
</style>
