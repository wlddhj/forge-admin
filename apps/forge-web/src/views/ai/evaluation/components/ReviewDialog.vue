<template>
  <el-dialog v-model="visible" title="人工复核" width="500px" append-to-body :fullscreen="isMobile" :close-on-click-modal="false">
    <div>样本 {{ item.sampleNo }} · {{ title }} · <dict-value :dict-type="DICT_TYPE.AI_EVALUATION_SIDE" :value="item.side" /></div>
    <pre>{{ item.output || item.reason }}</pre>
    <el-form label-position="top" @submit.prevent="save">
      <el-form-item label="复核结论" required>
        <el-radio-group v-model="verdict">
          <el-radio v-for="v in verdicts" :key="v.dictValue" :value="v.dictValue">{{ v.dictLabel }}</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="复核意见（提交后保留原判定，不能重复复核）" required>
        <el-input v-model="comment" type="textarea" :rows="3" maxlength="300" show-word-limit />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!verdict || !comment.trim()" @click="save">提交复核</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { evaluationApi, type ResultRow, type Verdict } from '@/api/ai/evaluation'
import { DICT_TYPE } from '@/constants/dict'
import { useDict } from '@/composables/useDict'
import { useResponsive } from '@/composables/useResponsive'

defineOptions({ name: 'ReviewDialog' })
const props = defineProps<{ id: string; title: string; item: ResultRow }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const { isMobile } = useResponsive()
const { dictData: verdicts } = useDict(DICT_TYPE.AI_EVALUATION_VERDICT)
const verdict = ref<Verdict>()
const comment = ref('')
const saving = ref(false)
async function save() {
  if (!verdict.value || !comment.value.trim() || saving.value) return
  saving.value = true
  try {
    await evaluationApi.review(props.id, props.item.id, verdict.value, comment.value.trim())
    ElMessage.success('已保存复核意见')
    visible.value = false
    emit('success')
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
pre { padding: 12px; background: var(--el-fill-color-light); white-space: pre-wrap; overflow-wrap: anywhere; max-height: 36vh; overflow: auto; }
</style>
