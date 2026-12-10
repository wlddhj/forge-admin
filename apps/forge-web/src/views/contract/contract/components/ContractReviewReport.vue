<template>
  <section class="review-report" aria-label="评审结果">
    <div class="review-overview">
      <el-alert v-if="view.stale" type="warning" :closable="false" class="review-stale"
        title="此报告对应的正文或评审规则已更新，请按当前草稿重新评审。" show-icon />
      <dl class="review-summary">
        <div v-for="level in levels" :key="level" class="review-summary-item" :data-level="level">
          <dt><dict-value :dict-type="DICT_TYPE.CONTRACT_REVIEW_LEVEL" :value="level" /></dt>
          <dd>{{ counts[level] }}</dd>
        </div>
      </dl>
      <p class="review-version">
        模板版本 {{ view.report.templateVersionNo }} · {{ view.report.reviewProfile }}评审清单 · {{ view.report.rulesVersion }}
      </p>
      <p class="review-scope">评审范围为合同正文文本，图片和附件待人工核对。</p>
    </div>

    <div v-if="view.paragraphs.length" class="review-mobile-actions" aria-label="切换评审报告和原文">
      <el-button :type="showSource ? 'default' : 'primary'" :aria-pressed="!showSource" @click="showSource = false">
        风险项
      </el-button>
      <el-button :type="showSource ? 'primary' : 'default'" :aria-pressed="showSource" @click="showSource = true">
        合同原文
      </el-button>
    </div>

    <div class="review-report-layout" :class="{ 'review-report-single': !view.paragraphs.length }">
      <section class="review-pane" :class="{ 'review-pane-hidden': showSource }" aria-label="风险项">
        <header class="review-pane-header">
          <h3>风险项</h3>
          <span>{{ view.report.findings.length }} 条</span>
        </header>
        <div class="review-findings">
          <el-empty v-if="!view.report.findings.length" description="本次检查未发现问题" :image-size="64" />
          <article v-for="(finding, index) in view.report.findings" :key="index" class="review-finding">
            <header>
              <dict-value :dict-type="DICT_TYPE.CONTRACT_REVIEW_LEVEL" :value="finding.level" />
              <h4>{{ finding.topic }}</h4>
            </header>
            <p>{{ finding.issue }}</p>
            <div class="review-suggestion">
              <strong>修改建议</strong>
              <p>{{ finding.suggestion }}</p>
            </div>
            <blockquote v-for="evidence in finding.evidence" :key="`${evidence.paragraph}:${evidence.quote}`">
              <el-button v-if="view.paragraphs.length" link type="primary" @click="locate(evidence)">
                定位原文 · 第 {{ evidence.paragraph }} 段
              </el-button>
              <span v-else class="paragraph-number">原文摘录 · 第 {{ evidence.paragraph }} 段</span>
              <div>{{ evidence.quote }}</div>
            </blockquote>
          </article>
        </div>
      </section>

      <section v-if="view.paragraphs.length" class="review-pane" :class="{ 'review-pane-hidden': !showSource }"
        aria-label="合同原文">
        <header class="review-pane-header">
          <h3>合同原文</h3>
          <span>{{ view.paragraphs.length }} 段</span>
        </header>
        <div ref="body" class="review-body">
          <div v-for="paragraph in view.paragraphs" :key="paragraph.number" :data-paragraph="paragraph.number"
            :class="{ 'selected-paragraph': located?.number === paragraph.number }" class="review-paragraph">
            <span class="paragraph-number">第 {{ paragraph.number }} 段</span>
            <div v-if="located?.number === paragraph.number">{{ located.before }}<mark>{{ located.quote }}</mark>{{ located.after }}</div>
            <div v-else>{{ paragraph.text }}</div>
          </div>
        </div>
      </section>
    </div>
  </section>
</template>

<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import type { ContractReviewEvidence, ContractReviewReportView } from '@/api/contract/contract'
import { DICT_TYPE } from '@/constants/dict'

defineOptions({ name: 'ContractReviewReport' })
/** view.paragraphs 由服务端按当前正文指纹提供，历史报告只展示原文摘录。 */
const props = defineProps<{ view: ContractReviewReportView }>()
const levels = ['HIGH', 'MEDIUM', 'LOW'] as const
const counts = computed(() => {
  const result = { HIGH: 0, MEDIUM: 0, LOW: 0 }
  for (const finding of props.view.report.findings) result[finding.level]++
  return result
})
const body = ref<HTMLElement>()
const showSource = ref(false)
const located = ref<{ number: number; before: string; quote: string; after: string }>()

/** 展示并滚动到引用段落。窄屏会同时切换到原文面板。 */
const locate = async ({ paragraph, quote }: ContractReviewEvidence) => {
  const text = props.view.paragraphs.find(item => item.number === paragraph)?.text
  const offset = text?.indexOf(quote) ?? -1
  if (text === undefined || offset < 0) return
  located.value = { number: paragraph, before: text.slice(0, offset), quote, after: text.slice(offset + quote.length) }
  showSource.value = true
  await nextTick()
  body.value?.querySelector(`[data-paragraph="${paragraph}"]`)?.scrollIntoView({ block: 'nearest' })
}
</script>

<style scoped>
.review-report {
  box-sizing: border-box;
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 14px;
  width: 100%;
  min-height: 0;
  max-width: 1760px;
  margin: 0 auto;
  padding: 16px clamp(14px, 3vw, 42px);
}
.review-overview {
  flex: none;
}
.review-stale {
  margin-bottom: 10px;
}
.review-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  max-width: 660px;
  margin: 0 0 10px;
}
.review-summary-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 4px;
  padding: 8px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 9px;
  background: var(--el-bg-color);
}
.review-summary-item dd {
  margin: 0;
  font-size: 20px;
  font-weight: 650;
  font-variant-numeric: tabular-nums;
  color: var(--el-text-color-primary);
}
.review-version,
.review-scope,
.paragraph-number {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.review-version,
.review-scope {
  margin: 3px 0 0;
  line-height: 1.45;
}
.review-mobile-actions {
  display: none;
}
.review-report-layout {
  display: grid;
  flex: 1;
  min-height: 0;
  grid-template-columns: minmax(0, 5fr) minmax(0, 6fr);
  gap: 16px;
}
.review-report-single {
  grid-template-columns: minmax(0, 1fr);
}
.review-pane {
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  background: var(--el-bg-color);
}
.review-pane-header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  flex: none;
  padding: 12px 16px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.review-pane-header h3 {
  margin: 0;
  font-size: 15px;
  color: var(--el-text-color-primary);
}
.review-pane-header span {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.review-body,
.review-findings {
  overflow: auto;
  min-height: 0;
  padding: 14px;
  overscroll-behavior: contain;
  overflow-wrap: anywhere;
  line-height: 1.65;
}
.review-findings {
  background: var(--el-fill-color-extra-light);
}
.review-finding {
  margin: 0 0 12px;
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
}
.review-finding:last-child {
  margin-bottom: 0;
}
.review-finding header {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px 9px;
}
.review-finding h4 {
  margin: 0;
  font-size: 16px;
  color: var(--el-text-color-primary);
}
.review-finding p,
.review-finding blockquote {
  margin: 8px 0 0;
}
.review-suggestion {
  margin-top: 10px;
  padding: 8px 10px;
  border-radius: 6px;
  background: var(--el-color-primary-light-9);
  color: var(--el-text-color-primary);
}
.review-suggestion p {
  margin-top: 2px;
}
.review-finding blockquote {
  border-left: 2px solid var(--el-border-color-darker);
  padding: 4px 9px;
  color: var(--el-text-color-regular);
}
.review-finding blockquote :deep(.el-button) {
  height: auto;
  min-height: 25px;
  padding: 0;
}
.review-body {
  padding: 8px 16px;
}
.review-paragraph {
  padding: 9px 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.review-paragraph:last-child {
  border-bottom: 0;
}
.selected-paragraph {
  background: var(--el-color-primary-light-9);
  border-radius: 6px;
}
mark {
  background: var(--el-color-warning-light-7);
  color: var(--el-text-color-primary);
}
@media (max-width: 760px) {
  .review-report {
    gap: 8px;
    padding-top: 10px;
  }
  .review-mobile-actions {
    display: flex;
  }
  .review-report-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .review-pane-hidden {
    display: none;
  }
  .review-summary {
    gap: 6px;
    margin-bottom: 6px;
  }
  .review-summary-item {
    padding: 6px;
  }
  .review-summary-item dd {
    font-size: 16px;
  }
  .review-findings,
  .review-body {
    padding: 8px;
  }
  .review-finding {
    padding: 10px;
  }
}
@media (max-height: 500px) {
  .review-report {
    overflow: auto;
  }
  .review-report-layout {
    min-height: 240px;
  }
}
</style>
