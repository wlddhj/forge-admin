<template>
  <section>
    <el-alert v-if="view.stale" type="warning" :closable="false"
      title="此报告对应的正文或评审规则已更新，请按当前草稿重新评审。" show-icon />
    <p class="review-version">
      模板版本 {{ view.report.templateVersionNo }} · {{ view.report.reviewProfile }}评审清单 · {{ view.report.rulesVersion }}
      · 评审范围为合同正文文本，图片和附件待人工核对
    </p>
    <div class="review-report-layout" :class="{ 'review-report-single': !view.paragraphs.length }">
      <div class="review-findings">
        <el-empty v-if="!view.report.findings.length" description="本次检查未发现问题" :image-size="64" />
        <article v-for="(finding, index) in view.report.findings" :key="index" class="review-finding">
          <header>
            <dict-value :dict-type="DICT_TYPE.CONTRACT_REVIEW_LEVEL" :value="finding.level" />
            <strong>{{ finding.topic }}</strong>
          </header>
          <p>{{ finding.issue }}</p>
          <p class="review-suggestion">{{ finding.suggestion }}</p>
          <blockquote v-for="evidence in finding.evidence" :key="`${evidence.paragraph}:${evidence.quote}`">
            <el-button v-if="view.paragraphs.length" link type="primary" @click="locate(evidence)">
              定位原文 · 第 {{ evidence.paragraph }} 段
            </el-button>
            <span v-else class="paragraph-number">第 {{ evidence.paragraph }} 段</span>
            <div>{{ evidence.quote }}</div>
          </blockquote>
        </article>
      </div>
      <div v-if="view.paragraphs.length" ref="body" class="review-body" aria-label="合同正文">
        <div v-for="paragraph in view.paragraphs" :key="paragraph.number" :data-paragraph="paragraph.number"
          :class="{ 'selected-paragraph': located?.number === paragraph.number }" class="review-paragraph">
          <span class="paragraph-number">第 {{ paragraph.number }} 段</span>
          <div v-if="located?.number === paragraph.number">{{ located.before }}<mark>{{ located.quote }}</mark>{{ located.after }}</div>
          <div v-else>{{ paragraph.text }}</div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
import { nextTick, ref } from 'vue'
import type { ContractReviewEvidence, ContractReviewReportView } from '@/api/contract/contract'
import { DICT_TYPE } from '@/constants/dict'

defineOptions({ name: 'ContractReviewReport' })
/** view.paragraphs 由服务端按当前正文指纹提供，历史报告只展示原文摘录。 */
const props = defineProps<{ view: ContractReviewReportView }>()
const body = ref<HTMLElement>()
const located = ref<{ number: number; before: string; quote: string; after: string }>()

/** 在当前正文的对应文本块内高亮被引用的片段，正文始终以纯文本显示。 */
const locate = async ({ paragraph, quote }: ContractReviewEvidence) => {
  const text = props.view.paragraphs.find(item => item.number === paragraph)?.text
  const offset = text?.indexOf(quote) ?? -1
  if (text === undefined || offset < 0) return
  located.value = { number: paragraph, before: text.slice(0, offset), quote, after: text.slice(offset + quote.length) }
  await nextTick()
  body.value?.querySelector(`[data-paragraph="${paragraph}"]`)?.scrollIntoView({ block: 'nearest' })
}
</script>

<style scoped>
.review-version,
.paragraph-number {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.review-report-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  gap: 16px;
}
.review-report-single {
  grid-template-columns: minmax(0, 1fr);
}
.review-body,
.review-findings {
  overflow: auto;
  max-height: 56vh;
  overflow-wrap: anywhere;
}
.review-finding,
.review-paragraph {
  padding: 12px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.review-finding header {
  display: flex;
  align-items: center;
  gap: 8px;
}
.review-finding p,
.review-finding blockquote {
  margin: 8px 0 0;
}
.review-suggestion {
  color: var(--el-text-color-regular);
}
.review-finding blockquote {
  border-left: 2px solid var(--el-border-color);
  padding-left: 10px;
}
.review-body {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--el-border-radius-base);
}
.selected-paragraph {
  background: var(--el-color-primary-light-9);
}
mark {
  background: var(--el-color-warning-light-7);
  color: var(--el-text-color-primary);
}
@media (max-width: 680px) {
  .review-report-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .review-body,
  .review-findings {
    max-height: 36vh;
  }
}
</style>
