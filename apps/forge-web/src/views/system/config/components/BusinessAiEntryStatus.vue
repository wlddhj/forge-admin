<template>
  <el-tooltip content="这里显示手动开关，实际生效情况请查看模型配置。" placement="top">
    <span>
      <dict-value v-if="value === 'true' || value === 'false'"
        :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="value === 'true' ? 1 : 0" />
      <el-text v-else type="warning" size="small">配置异常</el-text>
    </span>
  </el-tooltip>
</template>

<script setup lang="ts">
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'

// 仅展示服务端校验后的手动值。缺失或不合法时不能将其误报为管理员主动关闭。
defineProps<{ value?: string | null }>()
</script>
