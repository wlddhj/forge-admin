<template>
  <el-drawer v-model="visible" :title="`技能绑定 · ${row?.agentName || ''}`"
    :size="isMobile ? '100%' : '560px'" :close-on-click-modal="false" :close-on-press-escape="!saving"
    :show-close="!saving" append-to-body destroy-on-close>
    <div v-loading="loading" class="skills">
      <el-alert title="这是所有租户共用的配置" type="warning" :closable="false" show-icon
        description="保存后，该 Agent 下次独立运行时生效，包括定时调用。团队运行和待审批的运行保持原样。技能不会授予工具或数据权限。" />
      <div v-if="failed" class="load-error">
        <span>无法读取技能绑定</span>
        <el-button link type="primary" @click="load">重试</el-button>
      </div>
      <template v-if="data">
        <h3>使用顺序 <small>{{ selected.length }} / {{ data.limit }}</small></h3>
        <p v-if="!selected.length">尚未绑定技能，沿用原有提示词和业务规则。</p>
        <ol v-else class="selected">
          <li v-for="(refId, index) in selected" :key="refId">
            <div class="skill-line">
              <span>{{ index + 1 }}. {{ byRef.get(refId)?.name || '版本不可用' }} <small>{{ refId }}</small></span>
              <div class="controls">
                <el-button link type="primary" :disabled="index === 0 || saving" @click="move(index, -1)">上移</el-button>
                <el-button link type="primary" :disabled="index === selected.length - 1 || saving" @click="move(index, 1)">下移</el-button>
                <el-button link type="danger" :disabled="saving" @click="selected.splice(index, 1)">移除</el-button>
              </div>
            </div>
          </li>
        </ol>
        <el-alert v-if="missing" title="存在不可用版本，请移除或改绑后再保存。" type="error" :closable="false" />
        <h3>可用技能</h3>
        <article v-for="skill in data.catalog" :key="skill.ref">
          <div class="skill-line">
            <strong>{{ skill.name }} <small>{{ skill.ref }}</small></strong>
            <el-button type="primary" plain size="small"
              :disabled="saving || hasVersion(skill.ref) || selected.length >= data.limit"
              @click="selected.push(skill.ref)">
              {{ selected.includes(skill.ref) ? '已添加' : hasVersion(skill.ref) ? '请先移除已选版本' : '添加' }}
            </el-button>
          </div>
          <p>{{ skill.description }}</p>
          <details v-if="skill.instructions">
            <summary>预览方法说明</summary>
            <p>{{ skill.instructions }}</p>
          </details>
          <small v-else>查看平台技能正文需要技能中心查询权限。</small>
        </article>
      </template>
    </div>
    <template #footer>
      <el-button v-if="saveFailed" link type="primary" :disabled="saving" @click="load">放弃修改并刷新</el-button>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" :disabled="!changed || missing" @click="save">保存绑定</el-button>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { agentApi, type AgentSkills } from '@/api/ai/agent'
import { useResponsive } from '@/composables/useResponsive'

/** 由配置页传入当前行。打开时加载最新绑定，关闭即丢弃未提交的修改。 */
const props = defineProps<{ modelValue: boolean; row?: { id: string | number; agentName: string } }>()
/** 仅在有序引用保存成功后通知配置页刷新。 */
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})
const { isMobile } = useResponsive()
const data = ref<AgentSkills>()
const selected = ref<string[]>([])
const loading = ref(false)
const saving = ref(false)
const failed = ref(false)
const saveFailed = ref(false)
const byRef = computed(() => new Map(data.value?.catalog.map(skill => [skill.ref, skill])))
const missing = computed(() => selected.value.some(id => !byRef.value.has(id)))
// 已发布的旧版会留在目录中，替换版本时仍须显式选定目标版本。
const selectedCodes = computed(() => new Set(selected.value.map(id => id.split('@')[0])))
const hasVersion = (id: string) => selectedCodes.value.has(id.split('@')[0])
const changed = computed(() => {
  const original = data.value?.bindings
  return original && (original.length !== selected.value.length || original.some((id, i) => selected.value[i] !== id))
})
let generation = 0

// 关闭、切换行或重试后忽略旧请求，防止把另一个 Agent 的绑定保存到当前行。
async function load() {
  const current = ++generation
  data.value = undefined
  selected.value = []
  failed.value = false
  saveFailed.value = false
  saving.value = false
  loading.value = false
  if (!props.modelValue || !props.row) return
  loading.value = true
  try {
    const result = await agentApi.getSkills(props.row.id)
    if (current !== generation) return
    data.value = result.data
    selected.value = [...result.data.bindings]
  } catch {
    if (current === generation) failed.value = true
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(() => [props.modelValue, props.row?.id], load, { immediate: true })

function move(index: number, offset: number) {
  const [item] = selected.value.splice(index, 1)
  selected.value.splice(index + offset, 0, item)
}

async function save() {
  if (!data.value || !props.row || !changed.value || missing.value || saving.value) return
  const current = generation
  saving.value = true
  try {
    await agentApi.updateSkills(props.row.id, data.value.bindings, [...selected.value])
    if (current !== generation) return
    ElMessage.success('技能绑定已更新')
    visible.value = false
    emit('success')
  } catch {
    // 请求拦截器显示冲突等错误，保留当前编辑并提供显式刷新入口。
    if (current === generation) saveFailed.value = true
  } finally {
    if (current === generation) saving.value = false
  }
}
</script>

<style scoped lang="scss">
.skills {
  color: var(--el-text-color-primary);
  font-size: 14px;
  line-height: 1.6;

  h3 { margin: 22px 0 10px; font-size: 15px; }
  p { margin: 6px 0; color: var(--el-text-color-regular); }
  small { font-weight: normal; color: var(--el-text-color-secondary); }
  summary { cursor: pointer; color: var(--el-color-primary); }
  details p { white-space: pre-wrap; }
  article { padding: 14px 0; border-top: 1px solid var(--el-border-color-lighter); }
}

.selected {
  padding: 8px 12px;
  margin: 0;
  list-style: none;
  border-radius: 6px;
  background: var(--el-fill-color-light);
  li { padding: 5px 0; }
}

.skill-line,
.load-error {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  justify-content: space-between;
  align-items: center;
  overflow-wrap: anywhere;
}

.load-error { margin-top: 20px; }
.controls { margin-left: auto; }
</style>
