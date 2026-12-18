<template>
  <div class="overview">
    <section class="sheet" aria-label="运行预算与调用来源">
      <dl class="budget">
        <div v-for="item in limits" :key="item.key">
          <dt><el-icon aria-hidden="true"><component :is="item.icon" /></el-icon>{{ item.label }}</dt>
          <dd>
            <strong>{{ view.budget[item.key] ?? '—' }}</strong>
            <span v-if="view.budget[item.key] != null">{{ item.unit }}</span>
            <small v-if="view.ceiling[item.key]">代码上限 {{ view.ceiling[item.key] }}</small>
            <small v-else-if="view.budget[item.key] == null">无独立限制</small>
            <small v-else>{{ view.business ? '配置值' : '运行时限' }}</small>
          </dd>
        </div>
      </dl>
      <div class="sources">
        <span>调用来源</span>
        <template v-for="source in view.sources" :key="source">
          <code v-if="view.business">{{ source }}</code>
          <span v-else :class="{ current: view.scheduled === (source === 'SCHEDULED') }">
            {{ source === 'SCHEDULED' ? '定时任务' : '用户对话' }}
          </span>
        </template>
        <span v-if="view.resourceType">资源类型 <code>{{ view.resourceType }}</code></span>
        <el-tag v-if="view.approvalRequired" type="warning" size="small">写入需审批</el-tag>
      </div>
    </section>

    <section class="sheet">
      <h3><el-icon aria-hidden="true"><Connection /></el-icon>节点模型</h3>
      <div v-for="model in view.models" :key="model.node" class="model">
        <span class="node">{{ nodeNames[model.node] }}</span>
        <div>
          <div v-if="model.modelId" class="model-name">
            <strong>{{ model.modelName }}</strong>
            <small>#{{ model.modelId }}</small>
            <dict-value :dict-type="DICT_TYPE.AI_MODEL_TYPE" :value="model.modelType" />
          </div>
          <p>{{ bindings[model.binding] }}{{ model.fastResponse ? ' · 优先快速响应' : '' }}</p>
        </div>
        <span v-if="model.maxTokens" class="output">最多 {{ model.maxTokens }} token</span>
      </div>
      <div v-if="view.phases.length" class="phases">
        <h3><el-icon aria-hidden="true"><SetUp /></el-icon>业务阶段</h3>
        <p>业务入口选择阶段，实际限制取阶段、配置与代码上限中的最小值。</p>
        <div v-for="phase in view.phases" :key="phase.code" class="phase">
          <strong>{{ phase.name || phase.code }}</strong>
          <span>{{ phase.timeoutSeconds }} 秒</span>
          <span>{{ phase.maxTokens ?? '—' }} token</span>
          <span>{{ phase.protocol === 'JSON' ? 'JSON 决策' : '自动选择协议' }}</span>
        </div>
      </div>
    </section>

    <div class="resources">
      <section class="sheet">
        <h3><el-icon aria-hidden="true"><Tools /></el-icon>工具范围 <small>{{ view.tools.length }} 项</small></h3>
        <p v-if="view.business">仅列候选工具，调用时按业务资源授权。</p>
        <p v-else-if="view.globalOnly">选择具体租户后可查看工具。</p>
        <p v-else>{{ view.scheduled ? '按定时任务的无用户身份筛选。' : '按当前登录用户和部署开关筛选。' }}</p>
        <p v-if="!view.business && !view.globalOnly && !view.scheduled">
          个人知识库 · {{ view.documentCount }} 篇可用文档
        </p>
        <div v-if="!view.tools.length && !view.globalOnly" class="empty">当前入口暂无可用工具</div>
        <div v-for="tool in view.tools" :key="tool.code" class="resource">
          <div>
            <strong>{{ tool.title }}</strong>
            <code>{{ tool.code }}</code>
          </div>
          <dict-value :dict-type="DICT_TYPE.AI_TOOL_RISK" :value="tool.risk" />
          <dict-value v-if="tool.approvalMode" :dict-type="DICT_TYPE.AI_TOOL_APPROVAL" :value="tool.approvalMode" />
          <el-tag v-else-if="tool.requiresApproval" type="warning" size="small">需审批</el-tag>
        </div>
      </section>
      <section class="sheet">
        <h3><el-icon aria-hidden="true"><Collection /></el-icon>生效技能 <small>{{ view.skillCount }} 项</small></h3>
        <p>{{ view.inherited ? '沿用平台默认' : '租户独立配置' }}{{ view.skills.length ? '，按以下顺序加载。' : '' }}</p>
        <div v-if="!view.skillsVisible && view.skillCount" class="empty">已配置 {{ view.skillCount }} 项，无查看权限。</div>
        <div v-else-if="!view.skills.length" class="empty">{{ view.inherited ? '平台未绑定技能' : '当前没有可用技能' }}</div>
        <ol v-else>
          <li v-for="(skill, index) in view.skills" :key="skill.ref" class="resource">
            <span class="order">{{ index + 1 }}</span>
            <div>
              <strong>{{ skill.ref }}</strong>
              <code :title="skill.sha256">SHA-256 · {{ skill.sha256.slice(0, 12) }}</code>
            </div>
          </li>
        </ol>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import { Collection, Connection, Guide, SetUp, Timer, Tools } from '@element-plus/icons-vue'
import { DICT_TYPE } from '@/constants/dict'
import type { AgentCapability } from '@/api/ai/agentCapability'

/** 展示当前入口的只读能力投影。技能按实际注入顺序展示，不接收方法正文。 */
defineProps<{ view: AgentCapability }>()
const limits = [
  { key: 'maxSteps', label: '步数上限', unit: '步', icon: Guide },
  { key: 'toolsPerStep', label: '每轮工具数', unit: '项', icon: Tools },
  { key: 'timeoutSeconds', label: '总时限', unit: '秒', icon: Timer }
] as const
const nodeNames = { decision: '决策', summary: '总结', multimodal: '图片理解' }
const bindings = { ID: '指定模型', DEFAULT: '跟随类型默认值', DECISION: '沿用决策模型', UNAVAILABLE: '暂无可用模型' }
</script>

<style scoped>
.overview, .resources { display: grid; gap: var(--preview-gap); overflow-wrap: anywhere; }
.resources { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.budget { display: grid; grid-template-columns: repeat(3, 1fr); font-variant-numeric: tabular-nums; }
.budget > div + div { border-left: 1px solid var(--el-border-color-lighter); padding-left: 24px; }
dt, dd, .sources, .model-name, .resource { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
dt, .sources, .output { font-size: 13px; }
dt .el-icon { color: var(--el-color-primary); font-size: 16px; }
dd { align-items: baseline; margin-top: 6px; gap: 2px 5px; }
dd strong { font-size: 26px; line-height: 1.25; }
dd small { margin-left: 6px; }
strong, .node { color: var(--el-text-color-primary); font-weight: 600; }
small, p, code { font-size: 13px; color: var(--preview-muted); }
code { font-family: ui-monospace, SFMono-Regular, Consolas, monospace; }
.sources, .phases { margin-top: 14px; padding-top: 14px; border-top: 1px solid var(--el-border-color-lighter); }
.sources { gap: 6px 12px; }
.sources code, .sources .current { padding: 2px 7px; background: var(--el-fill-color-light); border-radius: 5px; }
.sources .current { color: var(--el-color-primary); background: color-mix(in srgb, currentColor 10%, transparent); }
.model { display: grid; grid-template-columns: 85px 1fr auto; align-items: center; gap: 4px 10px; padding-top: 12px; }
.model + .model, .resource + .resource { margin-top: 12px; border-top: 1px solid var(--el-border-color-lighter); }
.model-name { margin-bottom: 2px; }
h3 + p { margin-top: 5px; }
.phase {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto auto;
  gap: 14px;
  padding: 9px 12px;
  margin-top: 10px;
  background: var(--el-fill-color-lighter);
  border-radius: 6px;
  font-size: 13px;
}
.resource { flex-wrap: nowrap; gap: 10px; padding-top: 12px; }
.resource .el-tag { margin-left: auto; flex: none; }
.resource code { display: block; margin-top: 2px; font-size: 12px; }
.order { flex: none; text-align: center; width: 22px; border-radius: 6px; background: var(--el-fill-color); }
.empty { font-size: 13px; padding: 16px 0 6px; color: var(--preview-muted); }
@media (max-width: 660px) {
  .resources { grid-template-columns: minmax(0, 1fr); }
  .budget > div { text-align: center; }
  .budget > div + div { padding-left: 0; }
  dt, dd { justify-content: center; }
  dt .el-icon { display: none; }
  dd strong { font-size: 22px; }
  dd small { flex-basis: 100%; font-size: 12px; margin-left: 0; }
  .model { grid-template-columns: 68px 1fr; align-items: start; }
  .output { grid-column: 2; }
  .phase { grid-template-columns: auto auto 1fr; gap: 4px 12px; }
  .phase strong { grid-column: 1 / -1; }
}
</style>
