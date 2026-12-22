<template>
  <section class="team-result" aria-label="协作结果与证据">
    <header>
      <h4><el-icon><Connection /></el-icon>协作结果与证据</h4>
      <el-button link type="primary" size="small" :icon="Refresh" @click="emit('refresh')">重新核验</el-button>
    </header>
    <p v-if="result.findings.length" class="hint">展开结论查看成员分派、上游交付和可查的工具记录。</p>
    <div v-if="result.findings.length" class="findings">
      <details v-for="(item, index) in result.findings" :key="index" class="finding"
        :class="{ conflict: item.conflict }" :open="item.conflict">
        <summary>
          <el-icon class="chevron"><ArrowRight /></el-icon>
          <div>
            <span v-if="item.conflict" class="attention"><el-icon><Warning /></el-icon>分歧待核实</span>
            <strong>{{ item.text }}</strong>
            <small class="byline">{{ authors(item.contributions) }}</small>
          </div>
        </summary>
        <ol>
          <li v-for="member in item.contributions" :key="member.ref">
            <div class="member">
              <span class="position">{{ position(member.ref) }}</span>
              <span>{{ member.name }}</span>
              <small v-if="member.upstream">上游交付</small>
            </div>
            <div v-for="{ seq, tool } in evidence(member.toolSeqs)" :key="seq" class="evidence">
              <template v-if="tool">
                <span>步骤 #{{ seq }} · {{ tool.title }}</span>
                <AgentCitations v-if="tool.citations.length" :agent-id="tool.agentId"
                  :step-id="tool.stepId" :items="tool.citations" />
              </template>
              <span v-else>工具来源已不可用</span>
            </div>
            <small v-if="!member.toolSeqs.length">该分派未调用工具</small>
          </li>
        </ol>
      </details>
    </div>
    <div v-if="result.missing.length || result.omitted.length || result.unlinked || result.hidden" class="gaps">
      <div v-if="result.missing.length">缺少有效交付 · {{ result.missing.map(position).join('、') }}</div>
      <div v-if="result.omitted.length">超出总结输入预算 · {{ result.omitted.map(position).join('、') }}</div>
      <div v-if="result.unlinked">总结没有可核验的逐条引用，请对照本轮记录。</div>
      <div v-if="result.hidden">有 {{ result.hidden }} 条结论或分歧因来源失效或权限变化已隐藏。</div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { ArrowRight, Connection, Refresh, Warning } from '@element-plus/icons-vue'
import type { AgentTeamResult, ChatToolSource } from '@/api/ai/agent'
import AgentCitations from '../../agent/run/components/AgentCitations.vue'

/** 只展示同一次来源请求核验通过的结论和工具。refresh 通知抽屉重新读取，并丢弃原有片段。 */
const props = defineProps<{ result: AgentTeamResult; tools: ChatToolSource[] }>()
const emit = defineEmits<{ refresh: [] }>()
const lookup = computed(() => new Map(props.tools.filter(tool => tool.success).map(tool => [tool.seq, tool])))
const evidence = (seqs: number[]) => seqs.map(seq => ({ seq, tool: lookup.value.get(seq) }))
const position = (key: string) => '第 ' + key.replace('.', ' 轮 #')

// 只在摘要列出直接贡献者。不同分派即使成员同名，也保留各自的执行编号。
function authors(members: AgentTeamResult['findings'][number]['contributions']) {
  return members.filter(member => !member.upstream).map(member => member.name + ' · ' + position(member.ref)).join('、')
}
</script>

<style scoped lang="scss">
.team-result { min-width: 0; overflow-wrap: anywhere; }
header, h4, .member, .attention { display: flex; align-items: center; flex-wrap: wrap; gap: 4px 8px; }
header { justify-content: space-between; }
h4 { margin: 0; color: var(--el-text-color-primary); }
.hint, small, .evidence { color: var(--el-text-color-secondary); font-size: 12px; }
.hint { margin: 4px 0 12px; }
.findings { border: 1px solid var(--el-border-color-lighter); border-radius: 9px; overflow: hidden; }
.finding + .finding { border-top: 1px solid var(--el-border-color-lighter); }
summary { display: grid; grid-template-columns: 14px minmax(0, 1fr); gap: 8px; padding: 12px; cursor: pointer; }
summary::-webkit-details-marker { display: none; }
summary:hover { background: var(--el-fill-color-extra-light); }
.chevron { margin-top: 4px; color: var(--el-text-color-secondary); }
details[open] .chevron { transform: rotate(90deg); }
strong { font-weight: 550; color: var(--el-text-color-primary); }
.byline { display: block; margin-top: 3px; }
details[open] .byline { display: none; }
.attention { color: var(--el-color-warning-dark-2); font-size: 12px; margin-bottom: 2px; gap: 5px; }
.conflict { background: var(--el-color-warning-light-9); }
details[open] { padding-bottom: 12px; }
ol { margin: 0 12px 0 34px; list-style: none; padding: 0 0 0 12px; border-left: 2px solid var(--el-border-color); }
li + li { margin-top: 10px; }
.member { font-size: 13px; }
.position { color: var(--el-color-primary); font-size: 12px; font-variant-numeric: tabular-nums; }
.gaps { background: var(--el-fill-color-light); padding: 10px 12px; border-radius: 8px; font-size: 13px; margin-top: 10px; }
.gaps div + div { margin-top: 5px; }
</style>
