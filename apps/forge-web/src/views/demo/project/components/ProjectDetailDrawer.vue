<template>
  <el-drawer v-model="visible" title="立项详情" size="min(760px, 100%)" append-to-body destroy-on-close>
    <ProjectDetail v-if="visible" :biz-id="projectId" />
  </el-drawer>
</template>

<script setup lang="ts">
import ProjectDetail from './ProjectDetail.vue'

/** 立项列表的详情外壳，仅有业务查询权限时打开。工作流直接复用内部详情，避免嵌套抽屉。 */
defineProps<{ projectId: string }>()
const visible = defineModel<boolean>({ required: true })
</script>
