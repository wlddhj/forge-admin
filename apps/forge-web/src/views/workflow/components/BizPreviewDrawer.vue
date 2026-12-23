<template>
  <!-- 左侧预览与右侧审批可同时操作。 -->
  <el-drawer
    v-model="visible"
    :title="preview.title ? `单据预览：${preview.title}` : '单据预览'"
    direction="ltr"
    size="50%"
    :modal="false"
    modal-penetrable
    :lock-scroll="false"
    append-to-body
    destroy-on-close
    class="bizview-preview-drawer"
  >
    <div v-if="tabs.length > 1 || attachment" class="preview-tools" role="group" aria-label="预览内容">
      <template v-for="tab in tabs" :key="tab.value">
        <!-- 保持文件选择器可用，首个附件失败后仍可直接选择其他附件。 -->
        <el-select
          v-if="tab.value === 'attachment' && preview.attachments.length > 1"
          :model-value="attachment ? attachmentIndex : undefined"
          class="attachment-picker" size="small" aria-label="选择预览附件"
          :placeholder="`选择附件（${preview.attachments.length}）`"
          @change="selectAttachment"
        >
          <el-option v-for="(item, index) in preview.attachments" :key="item.id" :label="item.name" :value="index" />
        </el-select>
        <el-button v-else-if="tabs.length > 1" size="small"
          :type="active === tab.value ? 'primary' : 'default'"
          :aria-pressed="active === tab.value"
          @click="active = tab.value"
        >
          {{ tab.label }}
        </el-button>
      </template>
      <span v-if="attachment && preview.attachments.length === 1" class="preview-name" :title="attachment.name">
        {{ attachment.name }}
      </span>
    </div>

    <div v-if="active === 'detail'" class="preview-detail">
      <el-alert v-if="failed" type="warning" show-icon :closable="false" title="文件暂时无法预览，已显示业务详情。" />
      <section v-for="(section, index) in preview.sections" :key="index">
        <h3>{{ section.title }}</h3>
        <dl>
          <div v-for="(field, fieldIndex) in section.fields" :key="fieldIndex" class="detail-row">
            <dt>{{ field.label }}</dt>
            <dd>{{ formatBizViewField(field) || '-' }}</dd>
          </div>
        </dl>
      </section>
    </div>
    <div v-else v-loading="loading" class="preview-content">
      <el-empty v-if="failed" description="文件暂时无法预览">
        <el-button type="primary" size="small" @click="retry++">重试</el-button>
      </el-empty>
      <iframe v-else-if="fileKind === 'pdf' && fileUrl" :src="`${fileUrl}#navpanes=0&view=FitH`"
        :title="fileTitle" class="preview-frame" />
      <img v-else-if="fileKind === 'image' && fileUrl" :src="fileUrl" :alt="fileTitle"
        class="preview-image" @error="handleFileError" />
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useObjectUrl } from '@vueuse/core'
import { processInstanceApi } from '@/api/workflow/process-instance'
import { previewFileKind, type BizPreview } from './bizPreview'
import { formatBizViewField } from './bizViewFormat'

/** 工作流单据左侧预览。使用已授权的实例视图，只有切到文件时才请求对应字节流。 */
const props = defineProps<{ instanceId: string; preview: BizPreview }>()
const visible = defineModel<boolean>({ default: false })

type PreviewTab = 'attachment' | 'detail' | 'document'
const active = ref<PreviewTab>('detail')
const attachmentIndex = ref(0)
const tabs = computed(() => {
  const items: { value: PreviewTab; label: string }[] = []
  if (props.preview.attachments.length) items.push({ value: 'attachment', label: '附件' })
  if (props.preview.sections.length) items.push({ value: 'detail', label: '业务详情' })
  if (props.preview.hasDocument) items.push({ value: 'document', label: '单据正文' })
  return items
})
const attachment = computed(() => active.value === 'attachment' ? props.preview.attachments[attachmentIndex.value] : undefined)
const fileTitle = computed(() => attachment.value?.name || props.preview.title || '单据正文')
const loading = ref(false)
const failed = ref(false)
const retry = ref(0)
const file = shallowRef<Blob>()
const fileKind = computed(() => file.value && previewFileKind(file.value))
const fileUrl = useObjectUrl(file)

// 每次打开先选可预览附件，其次为业务详情。只有正文的旧模块仍可直接预览。
watch(visible, open => {
  if (!open) return
  active.value = tabs.value[0].value
  attachmentIndex.value = 0
  failed.value = false
}, { immediate: true })

function selectAttachment(index: number) {
  attachmentIndex.value = index
  active.value = 'attachment'
}

function handleFileError() {
  file.value = undefined
  failed.value = true
  if (props.preview.sections.length) active.value = 'detail'
}

// 切换附件、查看详情或关闭时立即取消旧请求并释放旧 URL，避免慢响应覆盖当前单据。
watch([visible, active, attachment, retry], async ([open, tab, item], _, onCleanup) => {
  file.value = undefined
  loading.value = false
  if (!open || tab === 'detail' || (tab === 'attachment' && !item)) return

  const controller = new AbortController()
  onCleanup(() => controller.abort())
  failed.value = false
  loading.value = true
  try {
    const blob = item
      ? await processInstanceApi.downloadBizAttachment(props.instanceId, item.id, controller.signal)
      : await processInstanceApi.getBizPreview(props.instanceId, controller.signal)
    if (controller.signal.aborted) return
    if (previewFileKind(blob)) file.value = blob
    else handleFileError()
  } catch {
    if (!controller.signal.aborted) handleFileError()
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })
</script>

<style scoped>
/* 移动端全局样式会强制抽屉全宽，预览仍需保留右半屏。 */
:global(.bizview-preview-drawer) {
  max-width: 50%;
}

:global(.bizview-preview-drawer .el-drawer__title) {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

:global(.bizview-preview-drawer .el-drawer__body) {
  display: flex;
  flex-direction: column;
  padding: 0;
}

.preview-tools {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  padding: 4px 12px 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.preview-tools .el-button {
  margin: 0;
}

.attachment-picker,
.preview-name {
  flex: 1 1 160px;
  min-width: 0;
}

.preview-name {
  font-size: 13px;
  color: var(--el-text-color-secondary);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.preview-content,
.preview-detail {
  flex: 1;
  overflow: auto;
}

.preview-detail {
  padding: 0 16px 16px;
  overflow-wrap: anywhere;
  container-type: inline-size;
}

.preview-detail h3 {
  margin: 16px 0 10px;
  font-size: 15px;
  font-weight: 600;
}

.preview-detail dl {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--el-border-radius-base);
}

.detail-row {
  display: grid;
  grid-template-columns: minmax(108px, 25%) 1fr;
  color: var(--el-text-color-regular);
  font-size: 14px;
  line-height: 1.6;
}

.detail-row + .detail-row {
  border-top: 1px solid var(--el-border-color-lighter);
}

.detail-row dt,
.detail-row dd {
  padding: 8px 12px;
}

.detail-row dt {
  background: var(--el-fill-color-light);
  font-weight: 500;
}

.detail-row dd {
  white-space: pre-wrap;
}

@container (max-width: 320px) {
  .detail-row {
    grid-template-columns: 1fr;
  }
}

.preview-frame,
.preview-image {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: contain;
  border: 0;
}
</style>
