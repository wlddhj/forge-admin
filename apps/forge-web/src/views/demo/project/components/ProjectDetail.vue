<template>
  <div ref="container" v-loading="loading" class="project-detail">
    <el-empty v-if="failed" description="立项详情暂时无法加载，请确认单据仍然有效">
      <el-button size="small" @click="retry++">重试</el-button>
    </el-empty>
    <template v-else-if="project">
      <el-descriptions title="立项信息" :column="columns" :direction="direction" border size="small">
        <el-descriptions-item label="项目名称" :span="columns">{{ project.projectName }}</el-descriptions-item>
        <el-descriptions-item label="项目金额">{{ formatCny(project.totalAmount) }}</el-descriptions-item>
        <el-descriptions-item label="立项日期">{{ formatDate(project.projectDate) }}</el-descriptions-item>
        <el-descriptions-item label="开标时间">{{ formatDateTime(project.bidOpeningTime, true) }}</el-descriptions-item>
        <el-descriptions-item label="参标单位数">{{ project.bidderCount ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="责任人">{{ project.bizUser || '-' }}</el-descriptions-item>
        <el-descriptions-item label="责任部门">{{ project.deptName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="备注" :span="columns">
          <span class="remark">{{ project.remark || '-' }}</span>
        </el-descriptions-item>
      </el-descriptions>

      <el-descriptions title="审批信息" :column="columns" :direction="direction" border size="small">
        <el-descriptions-item label="审批编号">{{ project.processNo || '-' }}</el-descriptions-item>
        <el-descriptions-item label="审批状态">
          <dict-value :dict-type="DICT_TYPE.DEMO_PROJECT_STATUS" :value="project.approveStatus" />
        </el-descriptions-item>
        <el-descriptions-item label="提交时间">{{ formatDateTime(project.createTime, true) }}</el-descriptions-item>
        <el-descriptions-item label="审批完成时间">{{ formatDateTime(project.approveTime, true) }}</el-descriptions-item>
      </el-descriptions>
    </template>
  </div>
</template>

<script setup lang="ts">
import { computed, ref, shallowRef, watch } from 'vue'
import { useElementSize } from '@vueuse/core'
import { projectApi } from '@/api/demo/project'
import { DICT_TYPE } from '@/constants/dict'
import type { ProjectItem } from '@/types/project'
import { formatCny } from '@/utils/amountFormat'
import { formatDate, formatDateTime } from '@/utils/dateFormat'

/**
 * 立项列表、独立预览链接及工作流抽屉共用同一个只读详情正文，操作入口由业务页外壳管理。
 * preview 模式必须提供绑定实例 ID，仅允许使用审批预览接口，加载失败时不得切换到业务查询接口。
 */
const props = defineProps<{ bizId: string; preview?: boolean; instanceId?: string }>()
const project = shallowRef<ProjectItem>()
const container = ref<HTMLElement>()
const { width } = useElementSize(container)
const columns = computed(() => width.value >= 580 ? 2 : 1)
const direction = computed(() => width.value < 320 ? 'vertical' : 'horizontal')
const loading = ref(false)
const failed = ref(false)
const retry = ref(0)

// 路由复用组件或快速换单时立即清空旧内容，忽略取消之前已进入响应队列的请求。
watch([() => props.bizId, () => props.instanceId, () => props.preview, retry],
  async ([id, instanceId, preview], _, onCleanup) => {
    const controller = new AbortController()
    const { signal } = controller
    onCleanup(() => controller.abort())
    project.value = undefined
    failed.value = false
    loading.value = true
    try {
      if (preview && !instanceId) {
        failed.value = true
        return
      }
      const detail = preview
        ? await projectApi.preview(id, instanceId!, signal)
        : await projectApi.detail(id, signal)
      if (signal.aborted) return
      if (detail?.id === id && (!preview || detail.processInstanceId === instanceId)) project.value = detail
      else failed.value = true
    } catch {
      if (!signal.aborted) failed.value = true
    } finally {
      if (!signal.aborted) loading.value = false
    }
  }, { immediate: true })
</script>

<style scoped>
.project-detail {
  min-height: 160px;
  box-sizing: border-box;
  padding: 16px;
  overflow-wrap: anywhere;
}

.el-descriptions + .el-descriptions {
  margin-top: 24px;
}

.remark {
  white-space: pre-wrap;
}
</style>
