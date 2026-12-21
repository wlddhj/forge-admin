<template>
  <article class="app-tile">
    <div class="entry-heading">
      <span class="entry-icon" :class="style.tone"><el-icon><component :is="style.icon" /></el-icon></span>
      <h3 :title="entry.name">{{ entry.name }}</h3>
      <button type="button" class="star" :class="{ saved: favorite }" :disabled="busy"
        :aria-label="(favorite ? '取消收藏' : '收藏') + entry.name" :aria-pressed="favorite"
        :title="favorite ? '取消收藏' : '添加到我的常用'" @click="emit('favorite')">
        <el-icon v-if="busy" class="is-loading"><Loading /></el-icon>
        <el-icon v-else><StarFilled v-if="favorite" /><Star v-else /></el-icon>
      </button>
    </div>
    <p :title="entry.description || undefined">{{ entry.description || style.hint }}</p>
    <footer>
      <DictValue :dict-type="DICT_TYPE.AI_APPLICATION_CATEGORY" :value="entry.category" />
      <button type="button" class="launch" :aria-label="style.action + '，' + entry.name" @click="emit('open')">
        {{ style.action }}<el-icon><Right /></el-icon>
      </button>
    </footer>
  </article>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { AlarmClock, Calendar, ChatLineRound, Connection, DocumentChecked, EditPen, Loading, Right, Star, StarFilled, User } from '@element-plus/icons-vue'
import type { ApplicationEntry } from '@/api/ai/application'
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'

// 卡片只通知父页用户意图。收藏按钮在整卡导航之上，可独立聚焦，点击不触发导航。
const props = defineProps<{ entry: ApplicationEntry; favorite: boolean; busy: boolean }>()
const emit = defineEmits<{ favorite: []; open: [] }>()

const style = computed(() => {
  const key = props.entry.key
  if (key.startsWith('team:')) {
    return { icon: User, tone: 'violet', action: '团队对话', hint: '由团队主管协调多位智能体，共同处理问题。' }
  }
  if (key.startsWith('agent:')) {
    return { icon: ChatLineRound, tone: 'blue', action: '开始对话', hint: '通过智能对话向这个智能体提问。' }
  }
  switch (key) {
    case 'bot:mine': return { icon: Calendar, tone: 'teal', action: '查看岗位' }
    case 'template:github-project-inspection':
    case 'template:workflow-backlog-inspection': return { icon: AlarmClock, tone: 'green', action: '新建岗位' }
    case 'business:contract-review': return { icon: DocumentChecked, tone: 'orange', action: '选择合同' }
    case 'business:contract-template-draft': return { icon: EditPen, tone: 'violet', action: '起草模板' }
    default: return { icon: Connection, tone: 'blue', action: '选择流程' }
  }
})
</script>

<style scoped lang="scss">
.app-tile {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 15px 16px;
  min-width: 0;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
  background: var(--el-bg-color);
  transition: border-color .15s, box-shadow .15s;

  &:hover, &:focus-within {
    border-color: var(--el-color-primary-light-5);
    box-shadow: 0 5px 16px rgb(29 51 90 / 6%);
  }
}

.entry-heading, footer, .launch, .star, .entry-icon { display: flex; align-items: center; }
.entry-heading { gap: 10px; }
.entry-icon {
  flex: none;
  justify-content: center;
  width: 36px;
  height: 36px;
  font-size: 20px;
  border-radius: 9px;
  color: var(--accent);
  background: color-mix(in srgb, var(--accent) 11%, var(--el-bg-color));
}
.blue { --accent: #4385f5; }
.violet { --accent: #8862e8; }
.teal { --accent: #10a695; }
.green { --accent: #38a36d; }
.orange { --accent: #e88927; }
h3 {
  margin: 0;
  color: var(--el-text-color-primary);
  font-size: 15px;
  font-weight: 600;
  line-height: 1.45;
  overflow-wrap: anywhere;
}
p {
  flex: 1;
  margin: 0;
  min-height: 40px;
  color: var(--el-text-color-regular);
  line-height: 20px;
  font-size: 13px;
  overflow-wrap: anywhere;
}
footer { justify-content: space-between; }
button { background: none; border: 0; padding: 0; cursor: pointer; font: inherit; }
.star {
  flex: none;
  position: relative;
  z-index: 1;
  margin: -6px -7px -6px auto;
  width: 34px;
  height: 34px;
  justify-content: center;
  border-radius: 8px;
  color: var(--el-text-color-secondary);
  font-size: 21px;
  &:hover, &.saved { color: #f3a213; }
  &:hover { background: var(--el-fill-color-light); }
  &.saved { font-size: 25px; }
}
.launch {
  color: var(--el-color-primary);
  gap: 5px;
  font-size: 13px;
  font-weight: 500;
  &::after { position: absolute; inset: 0; content: ''; border-radius: 9px; }
}
</style>
