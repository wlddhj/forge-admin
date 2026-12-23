<template>
  <el-button
    v-if="row.processInstanceId && hasAllPermissions([permission, 'workflow:instance:query'])"
    link type="primary" @click.stop="emit('open', row)"
  >
    {{ row.processNo?.trim() || '查看审批' }}
  </el-button>
  <span v-else>{{ row.processNo?.trim() || '-' }}</span>
</template>

<script setup lang="ts">
import { hasAllPermissions } from '@/directives/permission'
import type { ApprovalBinding } from '@/types/workflow'

/** 表格行和详情共用的轻量编号链接。列表渲染不发请求，页面统一挂载审批抽屉。 */
defineProps<{ row: ApprovalBinding; permission: string }>()
const emit = defineEmits<{ open: [row: ApprovalBinding] }>()
</script>
