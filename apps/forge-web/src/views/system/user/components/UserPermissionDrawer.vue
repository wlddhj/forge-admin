<template>
  <el-drawer v-model="visible" title="权限诊断" :size="isMobile ? '100%' : 'min(740px, 94vw)'" destroy-on-close>
    <div v-loading="loading" class="diagnosis">
      <template v-if="data">
        <div class="heading">
          <div>
            <strong>{{ data.username }}</strong>
            <span class="note">用户 #{{ data.userId }} · 租户 #{{ data.tenantId }}</span>
          </div>
          <el-button :disabled="submitting" @click="load">刷新诊断</el-button>
        </div>
        <el-descriptions :column="isMobile ? 1 : 2" border>
          <el-descriptions-item label="当前身份">{{ identity }}</el-descriptions-item>
          <el-descriptions-item label="数据范围">
            <dict-value v-if="data.dataScope" :dict-type="DICT_TYPE.SYS_DATA_SCOPE" :value="data.dataScope" />
            <span v-else>未生效</span>
          </el-descriptions-item>
          <el-descriptions-item label="有效角色">{{ data.enabled ? activeRoles : 0 }} / {{ data.roles.length }}</el-descriptions-item>
          <el-descriptions-item label="有效权限">{{ data.permissions.length }} 项</el-descriptions-item>
        </el-descriptions>
        <el-alert v-if="!data.enabled" title="账号已停用。下方保留角色绑定信息，当前没有有效授权。" type="warning" :closable="false" />
        <section v-if="data.accountType === 1" class="legacy">
          <strong>历史管理员 · 类型 1</strong>
          <p>转换后保留已有角色，取消历史账号的个人资源和流程办理豁免。{{ conversionHint }}</p>
          <el-button v-if="canRetire" type="warning" plain size="small" :loading="submitting" @click="retire">
            转为角色授权账号
          </el-button>
        </section>
        <el-tabs v-model="tab">
          <el-tab-pane name="sources" label="权限来源">
            <div class="filters">
              <el-input v-model="keyword" placeholder="搜索权限码、菜单或角色" clearable />
              <el-checkbox v-model="restrictedOnly">只看未生效来源</el-checkbox>
            </div>
            <p class="note">同一权限可由多个角色授予。权限码生效后，具体操作还须满足数据范围和业务条件。</p>
            <el-empty v-if="!filtered.length" :image-size="70" :description="emptyText" />
            <article v-for="source in pageRows" :key="source.roleId + '-' + source.menuId" class="item">
              <div>
                <strong>{{ source.menuName }}</strong>
                <code>{{ source.permission }}</code>
                <div class="note">{{ roleNames.get(String(source.roleId)) }} · 角色 #{{ source.roleId }}</div>
              </div>
              <span :class="source.reason ? 'restricted' : 'granted'">{{ source.reason || '已生效' }}</span>
            </article>
            <TablePagination v-if="filtered.length > 20" v-model:page-num="page" v-model:page-size="size" :total="filtered.length" />
          </el-tab-pane>
          <el-tab-pane name="roles" label="角色与范围">
            <p class="note">{{ scopeHint }}</p>
            <p v-if="data.departmentIds.length" class="departments">生效部门 ID · {{ data.departmentIds.join('、') }}</p>
            <el-empty v-if="!data.roles.length" description="没有绑定角色" :image-size="70" />
            <article v-for="role in data.roles" :key="role.id" class="item">
              <div>
                <strong>{{ role.name }} · #{{ role.id }}</strong>
                <code>{{ role.code }}</code>
              </div>
              <dict-value v-if="role.active" :dict-type="DICT_TYPE.SYS_DATA_SCOPE" :value="role.scope" />
              <span v-else class="restricted">角色已停用</span>
            </article>
          </el-tab-pane>
          <el-tab-pane v-if="canReadHistory" name="history" label="变更记录">
            <UserPermissionHistory v-if="tab === 'history'" :user-id="data.userId" />
          </el-tab-pane>
        </el-tabs>
      </template>
      <el-empty v-else-if="!loading" description="无法读取当前用户的授权，请检查权限后重试">
        <el-button @click="load">重新加载</el-button>
      </el-empty>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { diagnoseUser, retireLegacyAdmin, type PermissionDiagnosis } from '@/api/system/permissionDiagnosis'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import { useResponsive } from '@/composables/useResponsive'
import { DICT_TYPE } from '@/constants/dict'
import { hasAllPermissions, hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import type { User } from '@/types/system'
import { isAdmin, isPlatformAdmin } from '@/utils/adminIdentity'
import UserPermissionHistory from './UserPermissionHistory.vue'

// row 仅提供主键。所有身份和授权从服务端重新读取，转换成功后通知父页面刷新。
const props = defineProps<{ modelValue: boolean; row: User | null }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const { isMobile } = useResponsive()
const store = useUserStore()
const data = ref<PermissionDiagnosis>()
const tab = ref('sources')
const keyword = ref('')
const restrictedOnly = ref(false)
const page = ref(1)
const size = ref(20)
const loading = ref(false)
const submitting = ref(false)
let sequence = 0

const allowed = computed(() => isAdmin(store.userInfo) && hasAllPermissions(['system:user:query', 'system:user:diagnose']))
const canRetire = computed(() => allowed.value && isPlatformAdmin(store.userInfo) && hasPermission('system:user:edit'))
const canReadHistory = computed(() => hasAllPermissions(['system:log:list', 'system:log:query']))
const identity = computed(() => {
  if (!data.value?.enabled) return '账号已停用'
  if (data.value.platformAdmin) return '平台超级管理员'
  if (data.value.tenantAdmin) return '租户管理员'
  return '普通用户'
})
const activeRoles = computed(() => data.value?.roles.filter(role => role.active).length ?? 0)
const conversionHint = computed(() => data.value?.tenantAdminRole
  ? '已绑定有效的 TENANT_ADMIN，账号启用时仍是租户管理员。'
  : '未绑定有效的 TENANT_ADMIN，转换后将失去租户管理身份。')
const scopeHint = computed(() => {
  const target = data.value
  if (!target?.enabled) return '下列为已绑定的角色配置，账号启用后才可生效。'
  if (target.dataScope === '1') return '查看当前租户的全部用户和岗位。个人资源与审批办理资格单独校验。'
  if (target.dataScope === '5') return '仅可见本人和自己绑定的岗位。没有有效角色时默认使用本人范围。'
  if (!target.departmentIds.length) return '当前部门范围为空，用户和岗位列表不会返回记录。'
  return '按有效角色的数据范围码值取最小值。自定义范围合并所有启用的自定义角色所选部门。'
})

const roleNames = computed(() => new Map(data.value?.roles.map(role => [String(role.id), role.name + ' · ' + role.code])))
const filtered = computed(() => {
  const search = keyword.value.trim().toLowerCase()
  return data.value?.sources.filter(row =>
    (!restrictedOnly.value || row.reason) &&
    [row.permission, row.menuName, roleNames.value.get(String(row.roleId))].join(' ').toLowerCase().includes(search)
  ) ?? []
})
const pageRows = computed(() => filtered.value.slice((page.value - 1) * size.value, page.value * size.value))
const emptyText = computed(() => {
  if (!data.value?.sources.length) return '已绑定的角色没有关联菜单权限码'
  return restrictedOnly.value ? '未找到受限来源' : '没有匹配的来源，请核对角色是否已分配该菜单'
})

watch([keyword, restrictedOnly, size], () => { page.value = 1 })
watch(canReadHistory, allowed => {
  if (!allowed && tab.value === 'history') tab.value = 'sources'
})

// 切换租户、用户或撤销权限后，清掉旧结果并丢弃晚到响应。刷新失败不保留旧的有效授权。
async function load() {
  const current = ++sequence
  data.value = undefined
  loading.value = false
  if (!visible.value || !props.row || !allowed.value) return
  const id = props.row.id
  loading.value = true
  page.value = 1
  try {
    const result = await diagnoseUser(id)
    if (current === sequence && String(result.userId) === String(id)) data.value = result
  } catch {
    // 请求层已提示失败，抽屉保留重新加载入口。
  } finally {
    if (current === sequence) loading.value = false
  }
}

watch([visible, () => props.row?.id], () => {
  tab.value = 'sources'
  keyword.value = ''
  restrictedOnly.value = false
  load()
}, { immediate: true })

watch([() => store.tenantId, () => store.userInfo?.userId, allowed, () => isPlatformAdmin(store.userInfo)], () => {
  sequence++
  data.value = undefined
  if (visible.value) visible.value = false
})

async function retire() {
  const snapshot = data.value
  if (!canRetire.value || snapshot?.accountType !== 1 || submitting.value) return
  const confirmed = await ElMessageBox.confirm(
    `确认转换 ${snapshot.username}（#${snapshot.userId}）？${conversionHint.value}历史豁免将被取消，不能通过用户管理恢复类型 1。`,
    '确认退出历史管理员模式', { type: 'warning', confirmButtonText: '确认转换' }
  ).then(() => true, () => false)
  if (!confirmed || snapshot !== data.value || !canRetire.value || submitting.value) return
  submitting.value = true
  try {
    await retireLegacyAdmin(snapshot.userId, snapshot.tenantAdminRole)
    ElMessage.success('已转为角色授权账号')
    emit('success')
  } catch {
    // 预览与实际角色不一致时刷新诊断，禁止沿用过期确认。
  } finally {
    submitting.value = false
    if (data.value === snapshot) await load()
  }
}
</script>

<style scoped lang="scss">
.diagnosis { min-height: 200px; font-size: 14px; overflow-wrap: anywhere; }
.heading, .filters, .item { display: flex; align-items: center; gap: 12px; justify-content: space-between; }
.heading { margin-bottom: 16px; font-size: 16px; }
.note, code { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.heading .note { display: block; margin-top: 4px; }
.filters { flex-wrap: wrap; }
.filters .el-input { flex: 1 1 200px; }
.legacy, .el-alert { margin-top: 14px; }
.legacy { padding: 12px 14px; background: var(--el-color-warning-light-9); border-radius: 6px; }
.legacy p { margin: 6px 0; line-height: 1.6; }
.item { border-bottom: 1px solid var(--el-border-color-lighter); padding: 12px 0; flex-wrap: wrap; }
code { display: block; color: var(--el-text-color-regular); }
.restricted { color: var(--el-color-warning-dark-2); }
.granted { color: var(--el-color-success-dark-2); }
.el-pagination { margin-top: 16px; overflow-x: auto; }
</style>
