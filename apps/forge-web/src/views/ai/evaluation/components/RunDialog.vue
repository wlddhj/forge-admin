<template>
  <el-dialog v-model="visible" title="发起对照评测" width="540px" :fullscreen="isMobile" append-to-body
    :close-on-click-modal="false">
    <el-alert :closable="false" type="info" :title="row.name + ' v' + row.revision + ' · ' + row.sampleCount * 2 + ' 次模型调用'"
      description="两组使用相同样本，只发送输入和模拟返回。不会执行真实工具或投递消息，模型调用会产生用量。" />
    <el-form v-loading="loading" label-position="top" @submit.prevent="submit">
      <el-form-item label="目标 Agent" required>
        <el-select v-model="agentId" placeholder="选择对应场景的已启用 Agent" no-data-text="该场景暂无启用的业务 Agent">
          <el-option v-for="a in agents" :key="a.id" :value="a.id" :label="a.name" />
        </el-select>
      </el-form-item>
      <el-form-item label="对照因素" required>
        <el-radio-group v-model="factor">
          <el-radio-button v-for="f in available" :key="f.dictValue" :value="f.dictValue">{{ f.dictLabel }}</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="factor === 'CONFIG'" label="候选附加指导" required>
        <el-input v-model="guidance" type="textarea" :rows="4" maxlength="1000" show-word-limit
          placeholder="基准沿用当前指导，请填写希望对比的补充要求" />
      </el-form-item>
      <template v-else>
        <el-form-item v-for="item in sides" :key="item.dictValue" :label="item.dictLabel" :required="factor === 'MODEL'">
          <el-select v-if="factor === 'MODEL'" v-model="models[item.dictValue === 'BASE' ? 0 : 1]" filterable placeholder="选择已启用的文本模型">
            <el-option v-for="m in options.models" :key="m.id" :value="m.id" :label="m.name + ' #' + m.id" />
          </el-select>
          <el-select v-else v-model="skills[item.dictValue === 'BASE' ? 0 : 1]" clearable filterable placeholder="不绑定技能">
            <el-option v-for="s in options.skills" :key="s.ref" :value="s.ref" :label="s.name + ' · ' + s.ref" />
          </el-select>
        </el-form-item>
      </template>
      <div class="tip">
        {{ factor === 'SKILL' ? '可留空一侧，或选择同一技能的两个版本。' : '' }}
        仅当基准与当前配置一致，评测通过后才能试点。
      </div>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!agentId || loading" @click="submit">开始评测</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { evaluationApi, type Choice, type Factor, type Options, type SetRow, type Ticket } from '@/api/ai/evaluation'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { useResponsive } from '@/composables/useResponsive'
import { useDict } from '@/composables/useDict'

defineOptions({ name: 'RunDialog' })
const props = defineProps<{ row: SetRow }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [ticket: Ticket] }>()
const { isMobile } = useResponsive()
const { dictData: factors } = useDict(DICT_TYPE.AI_EVALUATION_FACTOR)
const { dictData: sides } = useDict(DICT_TYPE.AI_EVALUATION_SIDE)
const available = computed(() => factors.value.filter(f => f.dictValue === 'MODEL'
  || f.dictValue === 'CONFIG' && hasPermission('ai:agent:config')
  || f.dictValue === 'SKILL' && hasPermission('ai:tenant-skill:query') && hasPermission('ai:tenant-skill:bind')))
const options = ref<Options>({ agents: [], skills: [], models: [] })
const agents = computed(() => options.value.agents.filter(a => a.scenario === props.row.scenario))
const factor = ref<Factor>('MODEL')
const guidance = ref('')
const models = ref(['', ''])
const skills = ref(['', ''])
const agentId = ref('')
const loading = ref(true)
const saving = ref(false)
const request = new AbortController()
onBeforeUnmount(() => request.abort())
onMounted(async () => {
  try {
    options.value = await evaluationApi.options(request.signal)
    if (agents.value.length === 1) agentId.value = agents.value[0]!.id
  } finally {
    loading.value = false
  }
})

/** 只从当前面板构建一个差异项，避免切换选项后夹带旧草稿。 */
async function submit() {
  if (!agentId.value || saving.value) return
  let choice: Choice
  if (factor.value === 'MODEL') {
    const [baseModel, candidateModel] = models.value
    if (!baseModel || !candidateModel || baseModel === candidateModel) return ElMessage.warning('请选择两个不同的文本模型')
    choice = { factor: 'MODEL', baseModel, candidateModel }
  } else if (factor.value === 'CONFIG') {
    if (!guidance.value.trim()) return ElMessage.warning('请填写附加指导')
    choice = { factor: 'CONFIG', guidance: guidance.value.trim() }
  } else {
    const baseSkill = skills.value[0] || undefined
    const candidateSkill = skills.value[1] || undefined
    if (baseSkill === candidateSkill || (baseSkill && candidateSkill && baseSkill.split('@')[0] !== candidateSkill.split('@')[0])) {
      return ElMessage.warning('请留空一侧或选择同一技能的不同版本')
    }
    choice = { factor: 'SKILL', baseSkill, candidateSkill }
  }
  saving.value = true
  try {
    const ticket = await evaluationApi.start(props.row.id, agentId.value, choice)
    if (request.signal.aborted) return
    ElMessage.success('已提交，可在任务中心查看进度')
    visible.value = false
    emit('success', ticket)
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.el-form { margin-top: 16px; }
.tip { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
</style>
