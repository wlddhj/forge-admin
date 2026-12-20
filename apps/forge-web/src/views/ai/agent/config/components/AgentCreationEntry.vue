<template>
  <template v-if="allowed">
    <el-button type="primary" :icon="Plus" :disabled="!scoped" :title="scoped ? undefined : '请先切换到具体租户'"
      @click="visible = true">
      创建 Agent
    </el-button>
    <AgentCreationDialog v-if="visible && scoped" v-model="visible" @success="agent => emit('success', agent)" />
  </template>
</template>

<script setup lang="ts">
import { computed, onDeactivated, ref, watch } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { isPlatformAdmin } from '@/utils/adminIdentity'
import type { CreatedAgent } from '@/api/ai/agentCreation'
import AgentCreationDialog from './AgentCreationDialog.vue'

/** 应用中心与智能体管理共享。父页面加载完租户模式再挂载，创建成功后自行刷新目录。 */
const props = defineProps<{ tenantEnabled: boolean }>()
const emit = defineEmits<{ success: [agent: CreatedAgent] }>()
const user = useUserStore()
const visible = ref(false)
const allowed = computed(() => hasPermission('ai:agent:query') && hasPermission('ai:agent:config')
  && (!props.tenantEnabled || isPlatformAdmin(user.userInfo)))
const scoped = computed(() => !!user.userInfo?.userId && (!props.tenantEnabled || !!user.tenantId))

// 不能把草稿、模型回答或待确认的凭证带入另一个身份或后台标签。
watch([() => user.tenantId, () => user.userInfo?.userId, allowed], () => { visible.value = false }, { flush: 'sync' })
onDeactivated(() => { visible.value = false })
</script>
