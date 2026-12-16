<template>
  <el-dialog v-model="visible" :title="'租户授权 · ' + version?.ref" width="570px" class="dialog-form-responsive"
    append-to-body destroy-on-close :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
    <el-alert type="info" show-icon :closable="false"
      title="授权后，该租户可预览和绑定此版本。后续新版需重新分发。撤销会阻止使用该授权的新运行和审批恢复。" />
    <div v-if="version?.state === 'ACTIVE'" class="grant-row">
      <el-select v-if="canSearch" v-model="target" filterable remote clearable placeholder="输入租户名称搜索"
        :remote-method="search" :loading="searching" :disabled="saving" @visible-change="(open: boolean) => open && search('')">
        <el-option v-for="option in options" :key="option.tenantId" :value="String(option.tenantId)"
          :label="option.name + ' · #' + option.tenantId" :disabled="exists(option.tenantId)" />
      </el-select>
      <el-input v-else v-model.trim="target" maxlength="19" inputmode="numeric" placeholder="输入目标租户编号" :disabled="saving" />
      <el-button type="primary" :disabled="!valid || !rows || saving" @click="change(target, true)">授权</el-button>
    </div>
    <div v-loading="loading" class="grant-list">
      <el-button v-if="failed" @click="load">读取失败，重新加载</el-button>
      <el-empty v-else-if="rows?.length === 0" :image-size="70" description="此版本尚未授权给任何租户" />
      <div v-for="row in rows" :key="row.tenantId" class="grant-row">
        <span>{{ row.name || '租户' }} · #{{ row.tenantId }}</span>
        <el-button link type="danger" :disabled="saving" @click="change(row.tenantId, false)">撤销授权</el-button>
      </div>
    </div>
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { skillGrantApi, type SkillGrantee, type SkillId, type SkillVersion } from '@/api/ai/skill'
import { hasPermission } from '@/directives/permission'

/** 分发指定的固定版本。仅有平台分发权限时按编号授权，租户名称检索另需租户列表权限。 */
const props = defineProps<{ modelValue: boolean; skillId: SkillId; version?: SkillVersion }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const canSearch = computed(() => hasPermission('system:tenant:list'))
const rows = ref<SkillGrantee[]>()
const options = ref<SkillGrantee[]>([])
const target = ref('')
const saving = ref(false)
const searching = ref(false)
const loading = ref(false)
const failed = ref(false)
const exists = (id: SkillId) => rows.value?.some(row => String(row.tenantId) === String(id))
const valid = computed(() => /^[1-9]\d{0,18}$/.test(target.value) && !exists(target.value))
let generation = 0
let searchId = 0

async function load() {
  const current = ++generation
  target.value = ''
  failed.value = false
  rows.value = undefined
  if (!props.modelValue || !props.version) return
  loading.value = true
  try {
    const result = await skillGrantApi.list(props.skillId, props.version.ref)
    if (current === generation) rows.value = result
  } catch {
    if (current === generation) failed.value = true
  } finally {
    if (current === generation) loading.value = false
  }
}

watch(() => [props.modelValue, props.version?.ref, props.skillId], () => {
  options.value = []
  searchId++
  void load()
}, { immediate: true })

async function search(name: string) {
  const id = ++searchId
  searching.value = true
  try {
    const { tenantApi } = await import('@/api/system/tenant')
    const result = await tenantApi.page({ name, status: 1, pageNum: 1, pageSize: 30 })
    if (id === searchId) options.value = result.data.list.map(item => ({ tenantId: item.id, name: item.name }))
  } catch {
    if (id === searchId) options.value = []
  } finally {
    if (id === searchId) searching.value = false
  }
}

async function change(id: SkillId, grant: boolean) {
  const version = props.version
  if (saving.value || !version || !rows.value) return
  const current = generation
  const name = [...rows.value, ...options.value].find(row => String(row.tenantId) === String(id))?.name
  const label = (name || '租户') + ' #' + id
  saving.value = true
  try {
    const accepted = await ElMessageBox.confirm(grant
      ? '确认允许 ' + label + ' 查看和绑定 ' + version.ref + '？'
      : '确认撤销 ' + label + ' 对 ' + version.ref + ' 的授权？该租户需要调整现有绑定，审批恢复也会重新校验授权。',
    grant ? '分发版本' : '撤销授权', { type: 'warning', confirmButtonText: '确认', cancelButtonText: '取消' })
      .then(() => true).catch(() => false)
    if (!accepted || current !== generation) return
    await skillGrantApi.change(props.skillId, version.ref, id, grant)
    ElMessage.success(grant ? '版本已授权' : '授权已撤销')
    await load()
  } catch {
    if (current === generation) await load()
  } finally {
    saving.value = false
  }
}
</script>

<style scoped>
.grant-list { min-height: 80px; max-height: 38vh; overflow: auto; }
.grant-row { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 0; }
.grant-row span { overflow-wrap: anywhere; }
</style>
