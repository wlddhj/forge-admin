<template>
  <section class="recovery" aria-label="恢复范围">
    <header>
      <h4>{{ summaryOnly ? '仅重新总结' : '选择要恢复的分派' }}</h4>
      <span v-if="!summaryOnly">已选 {{ selected.length }} / {{ plan.failed.length }}</span>
    </header>
    <el-checkbox-group v-if="!summaryOnly" v-model="selected" aria-label="失败分派">
      <el-checkbox v-for="item in plan.failed" :key="item.ref" :value="item.ref">
        <span class="ref">{{ position(item) }}</span>{{ item.name }}
      </el-checkbox>
    </el-checkbox-group>
    <details v-if="plan.waiting.length">
      <summary>等待上游交付 · {{ plan.waiting.length }} 项</summary>
      <p>所有依赖补齐且仍有权限时，这些分派才会继续执行。</p>
      <div v-for="item in plan.waiting" :key="item.ref"><span class="ref">{{ position(item) }}</span>{{ item.name }}</div>
    </details>
    <details v-if="plan.reused.length">
      <summary>沿用已有交付 · {{ plan.reused.length }} 项</summary>
      <div v-for="item in plan.reused" :key="item.ref"><span class="ref">{{ position(item) }}</span>{{ item.name }}</div>
    </details>
    <p class="notice">
      只可恢复一次。{{ summaryOnly ? '已交付的成员不会再次执行。' : '未勾选的分派将保留缺失。' }}
      在原会话新建运行，重新核对权限和审批，可能产生新的模型用量。
    </p>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import type { RecoveryAssignment, TeamRecovery } from '@/api/ai/agent'

/** 只允许选择后端确认失败的位置。上游与下游关系由原始分派决定，界面不拼接任务和参数。 */
const props = defineProps<{ plan: TeamRecovery }>()
const selected = defineModel<string[]>({ required: true })
const summaryOnly = computed(() => props.plan.failed.length === 0)
const position = (item: RecoveryAssignment) => '第 ' + item.ref.replace('.', ' 轮 #')
</script>

<style scoped lang="scss">
.recovery { overflow-wrap: anywhere; }
header { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 8px; }
h4 { margin: 0; color: var(--el-text-color-primary); }
header span, .ref, p { font-size: 13px; color: var(--el-text-color-secondary); }
.ref { display: inline-block; min-width: 82px; font-variant-numeric: tabular-nums; }
.el-checkbox-group { border: 1px solid var(--el-border-color); border-radius: 8px; margin-bottom: 6px; }
.el-checkbox { display: flex; height: auto; margin: 0; padding: 9px 12px; white-space: normal; }
.el-checkbox + .el-checkbox { border-top: 1px solid var(--el-border-color-lighter); }
.el-checkbox :deep(.el-checkbox__label) { line-height: 1.5; min-width: 0; }
details { border-bottom: 1px solid var(--el-border-color-lighter); padding: 8px 0; }
summary { cursor: pointer; }
details div { padding: 4px 0 0 16px; }
p { margin: 5px 0 0; }
.notice { color: var(--el-text-color-regular); margin-top: 10px; }
</style>
