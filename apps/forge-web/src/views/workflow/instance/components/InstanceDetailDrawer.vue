<template>
  <!-- 审批详情与处理任务共用分栏边界，手机端打开预览时保留全屏详情。 -->
  <el-drawer
    class="workflow-approval-drawer instance-detail-drawer"
    :model-value="modelValue"
    :title="title"
    :size="isMobile ? '100%' : 'min(900px, 100%)'"
    destroy-on-close
    append-to-body
    @update:model-value="emit('update:modelValue', $event)"
  >
    <InstanceDetail v-if="modelValue && instanceId" :instance-id="instanceId" :read-only="readOnly" embedded />
  </el-drawer>
</template>

<script setup lang="ts">
import InstanceDetail from '../InstanceDetail.vue'
import { useResponsive } from '@/composables/useResponsive'

defineOptions({ name: 'InstanceDetailDrawer' })

withDefaults(defineProps<{
  modelValue: boolean
  instanceId?: string
  title?: string
  /** 业务查看入口禁用催办、抄送和唤醒等写操作。 */
  readOnly?: boolean
}>(), {
  instanceId: '',
  title: '流程详情'
})

const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()

const { isMobile } = useResponsive()
</script>

<!-- append-to-body 传送门元素，scoped 样式够不到，用全局类收窄作用范围 -->
<style lang="scss">
.instance-detail-drawer.el-drawer {
  // 详情卡片在灰底上呈现，与列表页内容区观感一致（暗色模式随主题变量自适应）
  --el-drawer-bg-color: var(--el-bg-color-page);
}
</style>
