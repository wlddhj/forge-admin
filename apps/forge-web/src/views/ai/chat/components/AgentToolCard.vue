<template>
  <article class="tool-card" :class="{ active, failed: step.state === 'FAILED' }" :aria-label="step.title">
    <div class="tool-main">
      <span class="tool-icon" aria-hidden="true"><el-icon><component :is="step.service ? Connection : Tools" /></el-icon></span>
      <div class="tool-info">
        <div class="tool-line">
          <strong class="step-title">{{ step.title }}</strong>
          <DictValue v-if="badge" :dict-type="DICT_TYPE.AI_TASK_STATE" :value="badge" />
        </div>
        <div class="tool-source">
          <span v-if="step.expert && !grouped">{{ step.expert }} · </span>
          <span v-if="step.service">MCP · {{ step.service }}</span>
          <span v-else-if="step.title !== '工具调用'">内置工具</span>
          <span v-else>工具步骤 #{{ step.seq }}</span>
        </div>
      </div>
    </div>
    <span v-if="step.durationMs != null" class="elapsed">{{ stepDuration(step.durationMs) }}</span>
    <span v-else-if="active && seconds > 0" class="elapsed">已等待 {{ seconds }} 秒</span>
    <p class="tool-note">{{ note }}</p>
  </article>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { Connection, Tools } from '@element-plus/icons-vue'
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'
import { stepDuration, type AgentStep } from '../agentProgress'

/** 单次调用的只读摘要。seconds 是实时等待秒数，grouped 表示所属成员已在分派标题显示。 */
const props = defineProps<{ step: AgentStep; active: boolean; seconds: number; grouped?: boolean }>()
const badge = computed(() => {
  const state = props.step.state
  if (state === 'RUNNING') return props.active ? state : undefined
  return state === 'UNKNOWN' || state === 'INTERRUPTED' ? undefined : state
})
const note = computed(() => {
  const item = props.step
  if (item.denied) return '权限不足或工具已关闭'
  if (item.timeout) return item.phase ? item.phase + '超时，未取得可用结果' : '查询超时，未取得可用结果'
  if (item.state === 'FAILED') return item.phase ? '未取得结果，最后显示的阶段为' + item.phase : '未取得工具结果'
  if (item.state === 'SKIPPED') return '本次未执行'
  if (item.state === 'SUCCEEDED') {
    if (item.matchCount != null) return item.matchCount ? '命中 ' + item.matchCount + ' 篇文档' : '没有匹配的文档'
    if (item.rowCount != null) return '返回 ' + item.rowCount + ' 行数据'
    if (item.textLength != null) return '读取 ' + item.textLength + ' 个字符'
    return item.service ? '已获取并过滤查询结果' : '已返回工具结果'
  }
  if (!props.active) return '尚未收到工具结果'
  return item.phase || '正在执行工具'
})
</script>

<style scoped lang="scss">
.tool-card {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 6px 12px;
  padding: 11px 13px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-bg-color);
  font-size: 13px;
  line-height: 1.5;

  &.active { border-color: var(--el-color-primary-light-7); }
  &.active .tool-note { color: var(--el-color-primary); }
  &.failed .tool-note { color: var(--el-color-danger); }
}
.tool-main, .tool-line { display: flex; align-items: center; gap: 8px; }
.tool-icon {
  display: grid;
  flex: 0 0 32px;
  height: 32px;
  place-items: center;
  border-radius: 8px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-size: 17px;
}
.tool-info { min-width: 0; }
.tool-line { flex-wrap: wrap; gap: 4px 8px; }
.step-title { font-size: 14px; font-weight: 600; color: var(--el-text-color-primary); }
.elapsed, .tool-source { font-size: 12px; color: var(--el-text-color-secondary); }
.elapsed { font-variant-numeric: tabular-nums; white-space: nowrap; }
.tool-note { grid-column: 1 / -1; margin: 0 0 0 40px; color: var(--el-text-color-regular); }
@container process (max-width: 380px) {
  .tool-card { padding: 9px; grid-template-columns: 1fr; gap: 4px; }
  .elapsed { grid-row: 3; margin-left: 40px; }
}
</style>
