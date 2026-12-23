<template>
  <ProcessStartDialog
    v-if="selected" :key="selected.id" v-model="visible" :row="selected" :initial-text="text"
    @reselect="reselect" @success="emit('success')"
  />
  <el-dialog
    v-else-if="businessAi.enabled" v-model="visible" title="AI 找流程" width="600px" class="dialog-form-responsive"
    :close-on-click-modal="false"
  >
    <div class="finder">
      <label for="process-request">想办理什么事？</label>
      <el-input
        id="process-request" v-model="text" type="textarea" maxlength="2000" show-word-limit
        placeholder="例如，我要给新员工培训领 12 支白板笔" :autosize="{ minRows: 3, maxRows: 6 }"
        :disabled="busy" @keydown.ctrl.enter.prevent="find"
      />
      <div class="search-line">
        <span>查找时可能将说明和可发起的流程名称发送给模型。请勿输入敏感信息。</span>
        <el-button type="primary" :icon="Search" :loading="searching" :disabled="busy || !text.trim()" @click="find">
          {{ searching ? '查找中' : '查找流程' }}
        </el-button>
      </div>
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <p v-else-if="checking && !choosing" role="status">正在复核可发起的流程…</p>
      <template v-else-if="result">
        <div class="summary" role="status">
          <strong v-if="result.candidates.length">可选流程 · {{ result.candidates.length }}</strong>
          <span>{{ result.message }}</span>
        </div>
        <p v-if="hasNamesakes" class="namesakes">有同名流程，请根据用途和流程标识选择。</p>
        <ul v-if="result.candidates.length" class="choices">
          <li v-for="item in result.candidates" :key="item.id">
            <div>
              <strong>{{ item.name }}</strong>
              <div v-if="item.description" class="description">{{ item.description }}</div>
              <div class="key">{{ item.key }} · V{{ item.version }}</div>
            </div>
            <el-button
              type="primary" plain size="small" :loading="choosing === item.id" :disabled="busy"
              :aria-label="'选择' + item.name + ' ' + item.key" @click="choose(item)"
            >
              去填写
            </el-button>
          </li>
        </ul>
      </template>
    </div>
    <template #footer>
      <div class="finder-footer">
        <span>{{ result?.runId ? '运行 #' + result.runId : '' }}</span>
        <el-button @click="visible = false">返回列表</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { Search } from '@element-plus/icons-vue'
import { processFinderApi, type ProcessCandidate, type ProcessMatches } from '@/api/workflow/process-finder'
import ProcessStartDialog from './ProcessStartDialog.vue'

const businessAi = useBusinessAiStore()
// 查找和发起共用一次弹窗会话。查找、选中只切换视图，正式发起成功才通知原列表。
const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const text = ref('')
const result = ref<ProcessMatches>()
const selected = ref<ProcessCandidate>()
const searching = ref(false)
const checking = ref(false)
const choosing = ref('')
const busy = computed(() => searching.value || checking.value)
const error = ref('')
const controller = new AbortController()
const hasNamesakes = computed(() => {
  const names = result.value?.candidates.map(item => item.name) ?? []
  return new Set(names).size !== names.length
})

// 每次打开由父页新建。关闭、切换租户或账号后，迟到的响应不能再次打开旧表单。
onBeforeUnmount(() => controller.abort())
// 已选流程切换为手工填写，保留整张表单。尚在查找时关闭会话并中止请求。
watch(() => businessAi.enabled, enabled => {
  if (!enabled && !selected.value) {
    controller.abort()
    visible.value = false
  }
}, { flush: 'sync' })
watch(text, clearResult, { flush: 'sync' })

function clearResult() {
  result.value = undefined
  error.value = ''
}

async function find() {
  if (!text.value.trim() || busy.value) return
  clearResult()
  searching.value = true
  try {
    const data = await processFinderApi.find(text.value, controller.signal)
    if (!controller.signal.aborted && visible.value) result.value = data
  } catch (reason) {
    const code = (reason as { code?: number })?.code
    error.value = code === 429 ? '查找过于频繁，请稍后重试或返回列表手动选择。'
      : code === 403 ? '请检查当前租户和流程发起权限。'
        : '暂时无法查找，已保留说明。请稍后重试或返回列表手动选择。'
  } finally {
    searching.value = false
  }
}

// 即使只有一项，也要本人选择。只接受原部署，避免把原说明传给同名或新版流程。
async function choose(item: ProcessCandidate) {
  if (busy.value) return
  choosing.value = item.id
  const current = await check([item])
  choosing.value = ''
  if (current.length === 1) selected.value = current[0]
}

async function reselect() {
  if (!businessAi.enabled || !result.value || busy.value) return
  const previous = result.value.candidates
  selected.value = undefined
  result.value.candidates = []
  const current = await check(previous)
  if (result.value) result.value.candidates = current
}

async function check(previous: ProcessCandidate[]): Promise<ProcessCandidate[]> {
  checking.value = true
  try {
    const data = await processFinderApi.check(previous.map(item => item.id), controller.signal)
    if (controller.signal.aborted || !visible.value) return []
    const current = data.filter(item => previous.some(old => old.id === item.id && old.key === item.key &&
      old.version === item.version && old.name === item.name && old.description === item.description))
    if (current.length) return current
    error.value = '流程或发起权限已变化，请重新查找。'
  } catch {
    error.value = '无法核实发起权限，请重新查找。'
  } finally {
    checking.value = false
  }
  result.value = undefined
  return []
}
</script>

<style scoped lang="scss">
.finder {
  max-height: 65vh;
  overflow: auto;
  padding: 1px 4px;
  line-height: 1.55;

  label, strong { color: var(--el-text-color-primary); font-weight: 600; }
  label { display: block; margin-bottom: 8px; }
  p { margin: 10px 0 0; }
}
.search-line, .summary, .finder-footer, .choices li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.search-line, .summary, .finder-footer, .key {
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.search-line { margin-top: 10px; }
.summary {
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
  justify-content: flex-start;
  flex-wrap: wrap;
  gap: 4px 12px;
  font-size: 13px;
  color: var(--el-text-color-regular);

  strong { font-size: 14px; }
}
.namesakes, .error { color: var(--el-color-warning-dark-2); font-size: 13px; }
.choices {
  list-style: none;
  padding: 0;
  margin: 4px 0 0;

  li { padding: 12px 0; overflow-wrap: anywhere; }
  li + li { border-top: 1px solid var(--el-border-color-lighter); }
  li > div { min-width: 0; }
}
.key { margin-top: 3px; }
.description { font-size: 13px; color: var(--el-text-color-regular); }
@media (max-width: 520px) {
  .finder { max-height: calc(100dvh - 132px); }
  .search-line { flex-direction: column; align-items: stretch; gap: 8px; }
}
</style>
