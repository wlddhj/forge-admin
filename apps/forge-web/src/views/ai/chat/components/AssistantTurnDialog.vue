<template>
  <el-dialog v-model="visible" title="本轮参考" width="min(520px, 94vw)" append-to-body destroy-on-close>
    <p class="hint">只显示本轮选中且当前仍可查看的内容。已关闭、修改、过期或删除的资料不会显示。</p>
    <div v-loading="loading" class="references">
      <el-alert v-if="failed" type="warning" title="无法查看本轮参考，请重新打开或检查权限。" :closable="false" />
      <template v-else-if="data">
        <article v-if="data.method">
          <strong>个人方法 · {{ data.method.title }}</strong>
          <p>{{ data.method.instructions }}</p>
        </article>
        <article v-for="(entry, index) in data.memories" :key="index">
          <DictValue :dict-type="DICT_TYPE.AI_MEMORY_SCOPE" :value="entry.scopeType" />
          <p>{{ entry.content }}</p>
        </article>
        <el-empty v-if="!data.method && !data.memories.length" description="本轮没有可查看的个性化内容" :image-size="66" />
      </template>
    </div>
    <template #footer><el-button @click="visible = false">关闭</el-button></template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { assistantApi, type AssistantTurn, type TurnKey } from '@/api/ai/assistant'
import DictValue from '@/components/DictValue.vue'
import { DICT_TYPE } from '@/constants/dict'

const visible = defineModel<boolean>({ required: true })
const props = defineProps<{ turn: TurnKey }>()
const data = ref<AssistantTurn>()
const loading = ref(false)
const failed = ref(false)

// 每次打开重新核对归属和有效期，关闭或切换回复后丢弃迟到的正文。
watch([visible, () => props.turn], async ([show, key], _, cleanup) => {
  data.value = undefined
  if (!show) return
  let active = true
  cleanup(() => { active = false })
  loading.value = true
  failed.value = false
  try {
    const result = await assistantApi.turn(key)
    if (active) data.value = result
  } catch {
    if (active) failed.value = true
  } finally {
    if (active) loading.value = false
  }
}, { immediate: true })
</script>

<style scoped>
.hint { color: var(--el-text-color-secondary); margin: 0 0 12px; }
.references { min-height: 72px; max-height: 52vh; overflow: auto; }
article p { white-space: pre-wrap; overflow-wrap: anywhere; line-height: 1.7; }
</style>
