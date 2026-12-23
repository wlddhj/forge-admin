<template>
  <div class="business-entry">
    <el-switch
      :model-value="setting?.manualEnabled === true"
      :disabled="!setting?.canEdit || saving"
      :loading="saving"
      aria-label="业务 AI 入口"
      @change="change"
    />
    <span>业务 AI 入口</span>
    <el-tooltip content="仅检查配置完整性。请另行核对默认模型、Agent 绑定和连接状态。" placement="top">
      <span class="reason" :class="{ active: setting?.businessAiEnabled }">{{ reason }}</span>
    </el-tooltip>
  </div>
</template>

<script setup lang="ts">
import { computed, onActivated, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { getBusinessAiSetting, saveBusinessAiSetting, type BusinessAiSetting } from '@/api/ai/businessEntry'
import { useBusinessAiStore } from '@/stores/businessAi'

const entry = useBusinessAiStore()
const setting = ref<BusinessAiSetting>()
const saving = ref(false)
const failed = ref(false)
let version = 0
let active = true

const reason = computed(() => {
  const state = setting.value
  if (!state) return failed.value ? '设置读取失败' : '读取中'
  if (state.manualEnabled == null) return '请检查业务 AI 参数或升级脚本'
  if (!state.manualEnabled) return '已手动关闭'
  if (!state.deploymentEnabled) return '未生效，部署环境已停用 AI'
  if (!state.hasConfiguredTextModel) return '未生效，请配置并启用文本模型'
  return '已生效，按各业务权限显示'
})

async function load() {
  const id = ++version
  try {
    const result = await getBusinessAiSetting()
    if (id === version) setting.value = result
  } catch {
    if (id === version) {
      failed.value = true
      setting.value = undefined
    }
  }
}

// 开关显示手动意愿，模型变化只改变实际生效状态。保存前保留快照用于并发校验。
async function change(value: boolean | string | number) {
  const before = setting.value
  if (!before?.canEdit || before.manualEnabled == null || saving.value) return
  const id = ++version
  saving.value = true
  try {
    const confirmed = await ElMessageBox.confirm(
      '此设置影响全部租户。开启后仍需部署允许且已配置文本模型。关闭后，已有自动流程和在途任务仍按原配置运行。',
      value ? '开启业务 AI 入口？' : '关闭业务 AI 入口？',
      { type: 'warning', confirmButtonText: value ? '确认开启' : '确认关闭' }
    ).catch(() => false)
    if (!confirmed || id !== version) return
    const saved = await saveBusinessAiSetting(before.manualEnabled, value === true)
    if (id === version) setting.value = saved
    entry.invalidate()
  } catch {
    // 包含旧值冲突和响应丢失，均重读已提交值，禁止客户端自行翻转。
    if (id === version) {
      entry.invalidate(false)
      await load()
    }
  } finally {
    saving.value = false
  }
}

// 切换账号或租户时同步丢弃原设置和未确认操作，等新身份状态返回后再读取。
watch(() => entry.sessionVersion, () => {
  ++version
  setting.value = undefined
  saving.value = false
}, { flush: 'sync' })
// 缓存页不持续读取管理快照，返回时重新核对，以免沿用其他管理员保存前的状态。
onDeactivated(() => {
  active = false
  ++version
})
onActivated(() => {
  if (!active) {
    active = true
    void load()
  }
})
watch(() => entry.revision, () => { if (active && !saving.value) void load() }, { immediate: true })
onBeforeUnmount(() => { ++version })
</script>

<style scoped>
.business-entry {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 0 8px;
  margin-inline-start: 12px;
  font-size: 14px;
}
.reason { font-size: 12px; color: var(--el-text-color-secondary); }
.active { color: var(--el-color-success); }
@media (max-width: 768px) {
  .business-entry { display: flex; margin: 4px 0 0; }
}
</style>
