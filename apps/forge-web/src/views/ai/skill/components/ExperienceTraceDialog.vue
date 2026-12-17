<template>
  <el-dialog v-model="visible" title="版本与效果" append-to-body width="min(600px, 94%)" align-center destroy-on-close>
    <ExperienceTracePanel :id="id" :platform="platform" />
  </el-dialog>
</template>

<script setup lang="ts">
import type { ExperienceId } from '@/api/ai/experience'
import ExperienceTracePanel from './ExperienceTracePanel.vue'

// 编号解释由所在技能中心固定，平台页仅传独立副本编号。
defineProps<{ id: ExperienceId; platform?: boolean }>()
const visible = defineModel<boolean>({ required: true })
</script>
