<template>
  <el-drawer v-model="visible" title="权限诊断" :size="isMobile ? '100%' : 'min(880px, 94vw)'" destroy-on-close>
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
        <el-tabs v-model="tab" class="diagnosis-tabs">
          <el-tab-pane name="sources" label="权限来源">
            <div class="filters">
              <el-input v-model="keyword" placeholder="搜索权限码、菜单或角色" clearable />
              <el-checkbox v-model="restrictedOnly">只看未生效来源</el-checkbox>
            </div>
            <p class="note">同一权限可由多个角色授予。具体操作还须满足数据范围和业务条件。</p>
            <!-- 仅挂载当前页签，避免隐藏表格按零宽度计算列宽。手机上合并相关字段，保留权限码和失败原因。 -->
            <div v-if="tab === 'sources'" class="table-area">
              <vxe-table id="userPermissionSourceTable" ref="sourceTable" :data="pageRows" height="100%"
                :seq-config="{ seqMethod }" :empty-text="emptyText" :show-overflow="false"
                :scroll-y="{ enabled: false }" show-header-overflow="tooltip" stripe border="none">
                <vxe-column v-if="!isMobile" type="seq" title="序号" width="52" align="center" />
                <vxe-column field="menuName" :title="isMobile ? '菜单 / 权限码' : '菜单名称'" :min-width="isMobile ? 134 : 96">
                  <template #default="{ row: source }">
                    {{ source.menuName }}
                    <code v-if="isMobile">{{ source.permission }}</code>
                  </template>
                </vxe-column>
                <vxe-column v-if="!isMobile" field="permission" title="权限码" min-width="184">
                  <template #default="{ row: source }"><code>{{ source.permission }}</code></template>
                </vxe-column>
                <vxe-column field="roleName" title="授权角色" :min-width="isMobile ? 76 : 106">
                  <template #default="{ row: source }">
                    {{ source.roleName }} <span class="secondary">#{{ source.roleId }}</span>
                    <code v-if="isMobile">{{ source.roleCode }}</code>
                  </template>
                </vxe-column>
                <vxe-column v-if="!isMobile" field="roleCode" title="角色编码" min-width="104">
                  <template #default="{ row: source }"><code>{{ source.roleCode }}</code></template>
                </vxe-column>
                <vxe-column field="reason" title="生效情况" :width="isMobile ? 96 : 136">
                  <template #default="{ row: source }">
                    <span class="result" :class="{ restricted: source.reason }">{{ source.reason || '已生效' }}</span>
                  </template>
                </vxe-column>
              </vxe-table>
            </div>
            <TablePagination v-if="filtered.length > Math.min(size, 20)" v-model:page-num="page" v-model:page-size="size"
              :total="filtered.length" />
          </el-tab-pane>
          <el-tab-pane name="roles" label="角色与范围">
            <p class="note">{{ scopeHint }}</p>
            <p v-if="data.departmentIds.length" class="departments">生效部门 ID · {{ data.departmentIds.join('、') }}</p>
            <div v-if="tab === 'roles'" class="table-area">
              <vxe-table id="userPermissionRoleTable" :data="data.roles" height="100%" empty-text="没有绑定角色"
                :row-config="{ keyField: 'id' }" :show-overflow="false" :scroll-y="{ enabled: false }"
                show-header-overflow="tooltip" stripe border="none">
                <vxe-column v-if="!isMobile" type="seq" title="序号" width="52" align="center" />
                <vxe-column v-if="!isMobile" field="id" title="角色 ID" min-width="82" />
                <vxe-column field="name" title="角色名称" :min-width="isMobile ? 102 : 120">
                  <template #default="{ row: role }">
                    {{ role.name }}
                    <template v-if="isMobile">
                      <span class="secondary"> #{{ role.id }}</span>
                      <code>{{ role.code }}</code>
                    </template>
                  </template>
                </vxe-column>
                <vxe-column v-if="!isMobile" field="code" title="角色编码" min-width="152">
                  <template #default="{ row: role }"><code>{{ role.code }}</code></template>
                </vxe-column>
                <vxe-column field="active" title="角色状态" :width="isMobile ? 78 : 100" align="center">
                  <template #default="{ row: role }">
                    <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="role.active ? 1 : 0" />
                  </template>
                </vxe-column>
                <vxe-column field="scope" title="数据范围" :min-width="isMobile ? 120 : 168">
                  <template #default="{ row: role }">
                    <dict-value v-if="role.active" :dict-type="DICT_TYPE.SYS_DATA_SCOPE" :value="role.scope" />
                    <span v-else class="secondary">—</span>
                  </template>
                </vxe-column>
              </vxe-table>
            </div>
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
import type { VxeTableInstance } from 'vxe-table'
import { diagnoseUser, retireLegacyAdmin, type PermissionDiagnosis } from '@/api/system/permissionDiagnosis'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import { useResponsive } from '@/composables/useResponsive'
import { useTableSeq } from '@/composables/useTableSeq'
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
const sourceTable = ref<VxeTableInstance>()
const { seqMethod } = useTableSeq({ currentPage: page, pageSize: size })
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

// 同一菜单可能被多个角色授予，按绑定逐条展示。服务端长整型可能序列化为字符串。
const rolesById = computed(() => new Map(data.value?.roles.map(role => [String(role.id), role])))
const filtered = computed(() => {
  const search = keyword.value.trim().toLowerCase()
  return data.value?.sources.filter(row => {
    if (restrictedOnly.value && !row.reason) return false
    if (!search) return true
    const role = rolesById.value.get(String(row.roleId))
    return [row.permission, row.menuName, role?.name, role?.code].join(' ').toLowerCase().includes(search)
  }) ?? []
})
const pageRows = computed(() => filtered.value.slice((page.value - 1) * size.value, page.value * size.value).map(row => {
  const role = rolesById.value.get(String(row.roleId))
  return { ...row, roleName: role?.name || '—', roleCode: role?.code || '—' }
}))
const emptyText = computed(() => {
  if (!data.value?.sources.length) return '已绑定的角色没有关联菜单权限码'
  return restrictedOnly.value ? '未找到受限来源' : '没有匹配的来源，请核对角色是否已分配该菜单'
})

watch([keyword, restrictedOnly, size], () => { page.value = 1 })
watch(pageRows, () => sourceTable.value?.scrollTo(0, 0), { flush: 'post' })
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
.diagnosis { display: flex; flex-direction: column; height: 100%; font-size: 14px; overflow-wrap: anywhere; }
.heading, .filters { display: flex; align-items: center; gap: 12px; justify-content: space-between; }
.heading { margin-bottom: 16px; font-size: 16px; }
.note, .secondary { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.heading .note { display: block; margin-top: 4px; }
.secondary { display: inline-block; max-width: 100%; }
.filters { flex-wrap: wrap; row-gap: 4px; }
.filters .el-input { flex: 1 1 180px; }
.legacy, .el-alert { margin-top: 14px; }
.legacy { padding: 12px 14px; background: var(--el-color-warning-light-9); border-radius: 6px; }
.legacy p { margin: 6px 0; line-height: 1.6; }
/* 表格占用页签剩余空间，长列表滚动时仍能看到筛选条件、表头和分页。 */
.diagnosis-tabs { margin-top: 6px; flex: 1; min-height: 310px; }
.diagnosis-tabs :deep(.el-tabs__content) { flex: 1; min-height: 0; }
.diagnosis-tabs :deep(.el-tab-pane) { display: flex; flex-direction: column; gap: 10px; height: 100%; }
.diagnosis-tabs :deep(.table-area) { flex: 1; min-height: 144px; }
.diagnosis-tabs :deep(.el-pagination) { flex-shrink: 0; overflow-x: auto; }
.departments { max-height: 64px; overflow-y: auto; line-height: 1.5; }
code { font: 13px/1.5 ui-monospace, Menlo, Consolas, monospace; color: var(--el-text-color-regular); }
.result { display: inline-flex; align-items: center; gap: 6px; color: var(--el-color-success-dark-2); }
.result::before { content: ''; flex: none; width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.result.restricted { color: var(--el-color-warning-dark-2); }
@media (max-width: 767px) {
  code { display: block; font-size: 12px; color: var(--el-text-color-secondary); }
  .diagnosis-tabs { --vxe-ui-table-cell-padding-left: 6px; --vxe-ui-table-cell-padding-right: 6px; }
  .diagnosis-tabs :deep(.el-tag) { white-space: normal; height: auto; line-height: 1.5; padding-inline: 4px; text-wrap: balance; }
}
</style>
