<template>
  <div>
    <el-tag v-if="diagnosis.diagnosisMode" class="diagnosis-mode"
      :type="diagnosis.diagnosisMode === 'AGENT' ? 'success' : 'info'" effect="plain">
      {{ diagnosis.diagnosisMode === 'AGENT' ? 'Agent 自主查证' : '规则诊断' }}
    </el-tag>
    <span v-if="diagnosis.runId" class="diagnosis-run-id">运行 ID {{ diagnosis.runId }}</span>
    <el-alert :title="diagnosis.title" type="info" :closable="false" show-icon />
    <ul class="diagnosis-list">
      <li v-for="finding in diagnosis.findings" :key="finding">{{ finding }}</li>
    </ul>

    <!-- 仅展示服务端实际执行的步骤，来源区分模型选择和系统核验。 -->
    <template v-if="diagnosis.steps?.length">
      <h3 class="diagnosis-heading">查证过程</h3>
      <ol class="diagnosis-list diagnosis-steps">
        <li v-for="step in diagnosis.steps" :key="step.title">
          <strong>{{ step.title }}</strong>
          <span class="diagnosis-step-source">{{ step.source === 'AGENT' ? 'Agent 调用' : '系统核验' }}</span>
          <div>{{ step.summary }}</div>
        </li>
      </ol>
    </template>

    <template v-if="diagnosis.deliveries.length">
      <h3 class="diagnosis-heading">投递证据</h3>
      <el-collapse>
        <el-collapse-item v-for="record in diagnosis.deliveries" :key="record.recordId" :name="record.recordId">
          <template #title>
            {{ record.callbackName || '业务回调' }} · {{ record.statusLabel }}
            <el-tag v-if="diagnosis.citedRecordIds?.includes(record.recordId)" class="diagnosis-citation"
              size="small" effect="plain">
              结论引用
            </el-tag>
          </template>
          <el-descriptions :column="isMobile ? 1 : 2" size="small" border>
            <el-descriptions-item label="记录 ID">{{ record.recordId }}</el-descriptions-item>
            <el-descriptions-item label="投递时间">{{ formatDateTime(record.createTime) }}</el-descriptions-item>
            <el-descriptions-item label="HTTP 状态">{{ record.httpStatus ?? '未收到响应' }}</el-descriptions-item>
            <el-descriptions-item label="重试次数">{{ record.retryCount ?? '—' }}</el-descriptions-item>
          </el-descriptions>
          <!-- 只有单实例人工排查入口提供回执操作，批量报告不加载外部证据。 -->
          <slot v-if="record.httpStatus && record.httpStatus >= 200 && record.httpStatus < 300"
            name="receipt" :record="record" />
        </el-collapse-item>
      </el-collapse>
    </template>

    <h3 class="diagnosis-heading">下一步</h3>
    <ul class="diagnosis-list">
      <li v-for="step in diagnosis.nextSteps" :key="step">{{ step }}</li>
    </ul>
    <div v-if="diagnosis.aiSuggestion" class="diagnosis-advice">
      <h3 class="diagnosis-heading">AI 排查建议</h3>
      <p>{{ diagnosis.aiSuggestion }}</p>
    </div>
  </div>
</template>

<script setup lang="ts">
import type { InstanceDiagnosis } from '@/api/workflow/process-instance'
import { useResponsive } from '@/composables/useResponsive'
import { formatDateTime } from '@/utils/dateFormat'

defineOptions({ name: 'InstanceDiagnosisDetails' })
defineProps<{
  /** 单实例和批量诊断使用同一种只读证据结构。 */
  diagnosis: InstanceDiagnosis
}>()
const { isMobile } = useResponsive()
</script>

<style scoped>
.diagnosis-heading {
  margin: 16px 0 8px;
  font-size: var(--el-font-size-base);
}

.diagnosis-list {
  padding-inline-start: 20px;
  line-height: 1.7;
}

.diagnosis-mode {
  margin-bottom: 10px;
}

.diagnosis-run-id {
  margin-inline-start: 8px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}

.diagnosis-steps li + li {
  margin-top: 8px;
}

.diagnosis-step-source {
  margin-inline-start: 8px;
  color: var(--el-text-color-secondary);
}

.diagnosis-citation {
  margin-inline-start: 8px;
}

.diagnosis-advice p {
  margin: 0;
  white-space: pre-wrap;
}
</style>
