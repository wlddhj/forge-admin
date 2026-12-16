<template>
  <div class="overview">
    <div class="budget">
      <div v-for="item in limits" :key="item.key">
        <small>{{ item.label }}</small>
        <strong>{{ view.budget[item.key] ?? '—' }}</strong>
        <span v-if="view.ceiling[item.key]">代码上限 {{ view.ceiling[item.key] }}</span>
        <span v-else-if="!view.budget[item.key]">无独立限制</span>
        <span v-else>{{ view.business ? '配置值' : '运行时限' }}</span>
      </div>
    </div>
    <section>
      <h4>调用来源</h4>
      <div class="tokens">
        <el-tag v-for="source in view.sources" :key="source" effect="plain">
          {{ view.business ? source : source === 'SCHEDULED' ? '定时任务' : '用户对话' }}
        </el-tag>
        <span v-if="view.resourceType">资源类型 {{ view.resourceType }}</span>
        <el-tag v-if="view.approvalRequired" type="warning">写入需审批</el-tag>
      </div>
    </section>
    <section>
      <h4>节点模型</h4>
      <div v-for="model in view.models" :key="model.node" class="line">
        <strong>{{ nodeNames[model.node] }}</strong>
        <div>
          <div v-if="model.modelId" class="tokens">
            <span>{{ model.modelName }} · #{{ model.modelId }}</span>
            <dict-value :dict-type="DICT_TYPE.AI_MODEL_TYPE" :value="model.modelType" />
          </div>
          <small>{{ bindings[model.binding] }}{{ model.fastResponse ? ' · 优先快速响应' : '' }}
            {{ model.maxTokens ? ' · 最多 ' + model.maxTokens + ' token' : '' }}</small>
        </div>
      </div>
    </section>
    <section v-if="view.phases.length">
      <h4>业务阶段</h4>
      <p>已按阶段、配置与代码上限取较小值。实际调用由业务入口选择阶段。</p>
      <div v-for="phase in view.phases" :key="phase.code" class="line">
        <strong>{{ phase.code }}</strong>
        <span>{{ phase.timeoutSeconds }} 秒 · {{ phase.maxTokens ?? '—' }} token ·
          {{ phase.protocol === 'JSON' ? 'JSON 决策' : '自动选择协议' }}</span>
      </div>
    </section>
    <section>
      <h4>工具范围 <small>{{ view.tools.length }} 项</small></h4>
      <p v-if="view.business">以下为候选工具，正式调用时仍需按具体业务资源授权。</p>
      <p v-else-if="view.globalOnly">选择具体租户后可查看工具。</p>
      <p v-else>{{ view.scheduled ? '按定时任务的无用户身份筛选。' : '按当前登录用户和部署开关筛选。' }}</p>
      <p v-if="!view.business && !view.globalOnly && !view.scheduled">
        个人知识库 · {{ view.documentCount }} 篇可用文档
      </p>
      <div v-for="tool in view.tools" :key="tool.code" class="line">
        <strong>{{ tool.title }}</strong>
        <div class="tokens">
          <code>{{ tool.code }}</code>
          <dict-value :dict-type="DICT_TYPE.AI_TOOL_RISK" :value="tool.risk" />
          <el-tag v-if="tool.requiresApproval" type="warning" size="small">需审批</el-tag>
        </div>
      </div>
    </section>
    <section>
      <h4>生效技能 <small>{{ view.inherited ? '沿用平台默认' : '租户独立配置' }}</small></h4>
      <p v-if="!view.skillsVisible && view.skillCount">已配置 {{ view.skillCount }} 项，无查看权限。</p>
      <p v-else-if="!view.skills.length">{{ view.inherited ? '平台未绑定技能' : '当前没有可用技能' }}</p>
      <div v-for="(skill, index) in view.skills" :key="skill.ref" class="line version">
        <strong>{{ index + 1 }}. {{ skill.ref }}</strong>
        <code :title="skill.sha256">SHA-256 · {{ skill.sha256.slice(0, 12) }}</code>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import { DICT_TYPE } from '@/constants/dict'
import type { AgentCapability } from '@/api/ai/agentCapability'

/** 展示当前入口的只读能力投影。技能按实际注入顺序展示，不接收方法正文。 */
defineProps<{ view: AgentCapability }>()
const limits = [
  { key: 'maxSteps', label: '步数上限' },
  { key: 'toolsPerStep', label: '每轮工具数' },
  { key: 'timeoutSeconds', label: '总时限（秒）' }
] as const
const nodeNames = { decision: '决策', summary: '总结', multimodal: '图片理解' }
const bindings = { ID: '指定模型', DEFAULT: '跟随类型默认值', DECISION: '沿用决策模型', UNAVAILABLE: '暂无可用模型' }
</script>

<style scoped>
.overview { display: grid; gap: 22px; overflow-wrap: anywhere; }
.budget { display: grid; grid-template-columns: repeat(3, 1fr); background: var(--el-fill-color-light); border-radius: 8px; padding: 16px 0; }
.budget > div { text-align: center; padding: 0 4px; }
.budget > div + div { border-left: 1px solid var(--el-border-color); }
.budget strong { display: block; font-size: 24px; font-weight: 600; line-height: 1.6; color: var(--el-text-color-primary); }
.budget span, small, p { font-weight: normal; font-size: 13px; color: var(--el-text-color-secondary); }
h4 { color: var(--el-text-color-primary); margin: 0 0 8px; font-size: 15px; }
h4 small { margin-left: 6px; }
p { margin: 4px 0; line-height: 1.6; }
.line { display: grid; grid-template-columns: minmax(96px, 26%) minmax(0, 1fr); gap: 10px; padding: 10px 0; line-height: 1.6; }
.line + .line { border-top: 1px solid var(--el-border-color-lighter); }
.version { grid-template-columns: 1fr auto; }
.tokens { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.tokens :deep(.el-tag) { max-width: 100%; height: auto; min-height: 24px; white-space: normal; }
@media (max-width: 520px) {
  .version { display: flex; flex-direction: column; gap: 2px; }
  .budget span, small { font-size: 12px; }
}
</style>
