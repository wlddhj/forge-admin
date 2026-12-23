<template>
  <el-tooltip :disabled="!showAiTip" content="这里显示手动开关，实际生效情况请查看模型配置。" placement="top">
    <span>
      <!-- 字典码只用于展示。缺失或异常的值不能误报成禁用。 -->
      <dict-value v-if="value === 'true' || value === 'false'"
        :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="value === 'true' ? '1' : '0'" />
      <el-text v-else type="warning" size="small">配置异常</el-text>
    </span>
  </el-tooltip>
</template>

<script setup lang="ts">
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'

defineProps<{
  /** 系统配置保存的布尔字符串，异常记录可能为空。 */
  value?: string | null
  /** 仅业务 AI 入口需要区分手动开关和实际生效状态。 */
  showAiTip?: boolean
}>()
</script>
