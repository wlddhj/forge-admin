<template>
  <div class="app-container">
    <div :class="{ 'aside-tree-layout': !isMobile }">
      <!-- 部门树（桌面端左侧，点击节点过滤） -->
      <el-card v-if="!isMobile" shadow="never" class="aside-tree-card">
        <el-tree
          ref="deptTreeRef"
          :data="deptTreeData"
          :props="{ label: 'deptName', children: 'children' }"
          node-key="id"
          highlight-current
          default-expand-all
          :expand-on-click-node="false"
          @node-click="handleDeptNodeClick"
        />
      </el-card>

      <div :class="{ 'aside-main': !isMobile }">
    <!-- 搜索栏 -->
    <el-card shadow="never" class="search-card">
      <!-- 桌面端搜索表单 -->
      <el-form v-if="!isMobile" :model="queryParams" inline>
        <el-form-item label="用户名">
          <el-input v-model="queryParams.username" placeholder="请输入用户名" clearable />
        </el-form-item>
        <el-form-item label="昵称">
          <el-input v-model="queryParams.nickname" placeholder="请输入昵称" clearable />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="queryParams.phone" placeholder="请输入手机号后4位" clearable />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.status" placeholder="请选择状态" clearable style="width: 120px">
            <el-option
              v-for="item in statusOptions"
              :key="item.dictValue"
              :label="item.dictLabel"
              :value="Number(item.dictValue)"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="canDiagnose">
          <el-checkbox v-model="queryParams.legacyOnly">仅历史管理员</el-checkbox>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery">
            <el-icon><Search /></el-icon>
            搜索
          </el-button>
          <el-button @click="handleReset">
            <el-icon><Refresh /></el-icon>
            重置
          </el-button>
        </el-form-item>
      </el-form>

      <!-- 移动端搜索按钮 -->
      <div v-else class="mobile-search-actions">
        <span class="title">用户列表</span>
        <div class="actions">
          <MobileSearchButton :badge-count="activeConditionsCount" @click="searchDrawerVisible = true" />
          <el-button type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
          </el-button>
        </div>
      </div>
    </el-card>

    <!-- 移动端搜索抽屉 -->
    <MobileSearchDrawer v-model="searchDrawerVisible" :form-data="queryParams" @search="handleSearchFromDrawer" @reset="handleResetFromDrawer">
      <template #form-items>
        <el-form-item label="用户名">
          <el-input v-model="queryParams.username" placeholder="请输入用户名" clearable />
        </el-form-item>
        <el-form-item label="昵称">
          <el-input v-model="queryParams.nickname" placeholder="请输入昵称" clearable />
        </el-form-item>
        <el-form-item label="手机号">
          <el-input v-model="queryParams.phone" placeholder="请输入手机号后4位" clearable />
        </el-form-item>
        <el-form-item label="部门">
          <el-tree-select
            v-model="queryParams.deptId"
            :data="deptTree"
            :props="({ label: 'deptName', value: 'id' } as any)"
            placeholder="请选择部门"
            check-strictly
            clearable
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.status" placeholder="请选择状态" clearable style="width: 100%">
            <el-option
              v-for="item in statusOptions"
              :key="item.dictValue"
              :label="item.dictLabel"
              :value="Number(item.dictValue)"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="canDiagnose">
          <el-checkbox v-model="queryParams.legacyOnly">仅历史管理员</el-checkbox>
        </el-form-item>
      </template>
    </MobileSearchDrawer>

    <!-- 数据表格 -->
    <el-card shadow="never" class="table-card">
      <!-- vxe-toolbar 工具栏（桌面端） -->
      <vxe-toolbar v-if="!isMobile" ref="toolbarRef" class="user-toolbar" custom>
        <template #buttons>
          <el-button v-permission="'system:user:import'" type="warning" @click="handleImport">
            <el-icon><Upload /></el-icon>
            导入
          </el-button>
          <el-button v-permission="'system:user:export'" type="success" @click="handleExport">
            <el-icon><Download /></el-icon>
            导出
          </el-button>
          <el-button v-permission="'system:user:add'" type="primary" @click="handleAdd">
            <el-icon><Plus /></el-icon>
            新增
          </el-button>
          <el-button v-permission="'system:user:edit'" type="info" :disabled="selectedUserIds.length === 0" @click="handleBatchAssignRoles">
            分配角色
          </el-button>
          <el-button v-permission="'system:user:delete'" type="danger" :disabled="selectedUserIds.length === 0" @click="handleBatchDelete">
            <el-icon><Delete /></el-icon>
            批量删除
          </el-button>
          <div class="single-user-actions" role="group" aria-label="单用户操作">
            <el-button v-permission="'system:user:edit'" type="primary" plain
              :disabled="!selectedUser" @click="selectedUser && handleEdit(selectedUser)">
              编辑
            </el-button>
            <el-button v-if="canDiagnose" type="primary" plain
              :disabled="!canDiagnoseUser(selectedUser)" @click="selectedUser && handleDiagnose(selectedUser)">
              权限诊断
            </el-button>
            <el-button v-permission="'system:user:edit'" type="primary" plain
              :disabled="!selectedUser" @click="selectedUser && handleImBinding(selectedUser)">
              IM绑定
            </el-button>
            <el-button v-permission="'system:user:resetPwd'" type="warning" plain
              :disabled="!selectedUser" @click="selectedUser && handleResetPwd(selectedUser)">
              重置密码
            </el-button>
          </div>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-repeat" style="margin-right: 10px" @click="handleReset"></vxe-button>
        </template>
      </vxe-toolbar>

      <!-- 桌面端点击行和复选框共用勾选状态，移动端仍由当前行驱动底部操作栏。 -->
      <vxe-table
        id="sysUserTable"
        ref="tableRef"
        :data="tableData"
        :custom-config="{mode: 'modal'}"
        :height="tableHeight"
        :loading="loading"
        :seq-config="{seqMethod}"
        :row-config="{ isCurrent: isMobile, isHover: true }"
        :checkbox-config="{ highlight: true, range: true, trigger: isMobile ? 'default' : 'row' }"
        :column-config="{ resizable: true }"
        border="none"
        stripe
        show-overflow="tooltip"
        show-header-overflow="tooltip"
        @current-change="handleCurrentChange"
        @checkbox-change="handleCheckboxChange"
        @checkbox-all="handleCheckboxChange"
        @checkbox-range-end="handleCheckboxChange"
      >
        <!-- 勾选列（桌面端） -->
        <vxe-column v-if="!isMobile" type="checkbox" width="40" />

        <!-- 序号列（桌面端） -->
        <vxe-column v-if="!isMobile" type="seq" title="序号" width="50" />

        <!-- 用户名 -->
        <vxe-column field="username" title="用户名" width="80" />

        <!-- 昵称 -->
        <vxe-column field="nickname" title="昵称" width="100" />

        <!-- 手机号 -->
        <vxe-column field="phone" title="手机号" width="110" />

        <!-- 部门 -->
        <vxe-column field="deptName" title="部门" width="100" />

        <!-- 邮箱（桌面端） -->
        <vxe-column v-if="!isMobile" field="email" title="邮箱" width="170" />

        <!-- 岗位 -->
        <vxe-column title="岗位" width="100">
          <template #default="{ row }">
            <template v-if="row.positionNames && row.positionNames.length > 0">
              <el-tag v-for="(name, index) in row.positionNames.slice(0, 2)" :key="index" size="small" style="margin-right: 4px;">
                {{ name }}
              </el-tag>
              <span v-if="row.positionNames.length > 2" style="color: #909399;">+{{ row.positionNames.length - 2 }}</span>
            </template>
            <span v-else style="color: #909399;">-</span>
          </template>
        </vxe-column>

        <!-- 角色 -->
        <vxe-column title="角色" min-width="120">
          <template #default="{ row }">
            <template v-if="row.roleNames && row.roleNames.length > 0">
              <el-tag v-for="(name, index) in row.roleNames.slice(0, 2)" :key="index" size="small" style="margin-right: 4px;">
                {{ name }}
              </el-tag>
              <span v-if="row.roleNames.length > 2" style="color: #909399;">+{{ row.roleNames.length - 2 }}</span>
            </template>
            <span v-else style="color: #909399;">-</span>
          </template>
        </vxe-column>

        <!-- 状态 -->
        <vxe-column title="状态" width="70" align="center">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="row.status" />
          </template>
        </vxe-column>

        <!-- 锁定状态列（桌面端） -->
        <vxe-column v-if="!isMobile" title="锁定" width="80" align="center">
          <template #default="{ row }">
            <el-tooltip v-if="row.locked" :content="lockTip(row)" placement="top">
              <el-tag type="danger" size="small">已锁定</el-tag>
            </el-tooltip>
            <el-tag v-else type="success" size="small">正常</el-tag>
          </template>
        </vxe-column>

        <!-- 创建时间（桌面端） -->
        <vxe-column v-if="!isMobile" field="createTime" title="创建时间" width="140">
          <template #default="{ row }">
            {{ formatDateTime(row.createTime) }}
          </template>
        </vxe-column>

        <!-- 桌面端操作列 -->
        <vxe-column v-if="!isMobile" title="操作" width="124" fixed="right" align="center">
          <template #default="{ row }">
            <el-button v-permission="'system:user:edit'" type="primary" link size="small" @click.stop="handleAssignRoles(row)">分配角色</el-button>
            <el-button v-if="row.locked" v-permission="'system:user:unlock'" type="warning" link size="small" @click.stop="handleUnlock(row)">解锁</el-button>
          </template>
        </vxe-column>
      </vxe-table>

      <TablePagination
        v-model:page-num="queryParams.pageNum"
        v-model:page-size="queryParams.pageSize"
        :total="total"
        @change="getList"
      />
    </el-card>
      </div>
    </div>

    <!-- 移动端底部操作栏 -->
    <MobileBottomActions
      class="user-actions"
      :show="!!selectedRow"
      :item="selectedRow"
      :item-title="selectedRow?.nickname || selectedRow?.username"
      @cancel="cancelSelection"
    >
      <template #actions="{ item }">
        <el-button v-permission="'system:user:edit'" size="small" type="primary" @click.stop="handleEdit(item)">编辑</el-button>
        <el-button v-permission="'system:user:edit'" size="small" type="primary" @click.stop="handleAssignRoles(item)">分配角色</el-button>
        <el-button v-if="canDiagnoseUser(item)" type="primary" size="small" @click.stop="handleDiagnose(item)">权限诊断</el-button>
        <el-button v-permission="'system:user:edit'" size="small" type="primary" @click.stop="handleImBinding(item)">IM绑定</el-button>
        <el-button v-permission="'system:user:resetPwd'" size="small" @click.stop="handleResetPwd(item)">重置密码</el-button>
        <el-button v-if="item.locked" v-permission="'system:user:unlock'" size="small" type="warning" @click.stop="handleUnlock(item)">解锁</el-button>
        <el-button v-permission="'system:user:delete'" size="small" type="danger" @click.stop="handleDelete(item)">删除</el-button>
      </template>
    </MobileBottomActions>

    <!-- 新增/编辑对话框 -->
    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="600px" class="dialog-form-responsive" @close="handleDialogClose">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="请输入用户名" :disabled="!!form.id" />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname">
          <el-input v-model="form.nickname" placeholder="请输入昵称" />
        </el-form-item>
        <el-form-item v-if="!form.id" label="密码" prop="password">
          <el-input v-model="form.password" type="password" placeholder="请输入密码" show-password />
        </el-form-item>
        <el-form-item label="手机号" prop="phone">
          <el-input v-model="form.phone" placeholder="请输入手机号" />
        </el-form-item>
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" placeholder="请输入邮箱" />
        </el-form-item>
        <el-form-item label="部门" prop="deptId">
          <el-tree-select
            v-model="form.deptId"
            :data="deptTree"
            :props="({ label: 'deptName', value: 'id' } as any)"
            placeholder="请选择部门"
            check-strictly
            clearable
          />
        </el-form-item>
        <el-form-item label="岗位" prop="positionIds">
          <el-select v-model="form.positionIds" multiple placeholder="请选择岗位">
            <el-option v-for="pos in positionList" :key="pos.id" :label="pos.positionName" :value="pos.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="角色" prop="roleIds">
          <el-select v-model="form.roleIds" multiple placeholder="请选择角色">
            <el-option v-for="role in roleList" :key="role.id" :label="role.roleName" :value="role.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态" prop="status">
          <el-radio-group v-model="form.status">
            <el-radio
              v-for="item in statusOptions"
              :key="item.dictValue"
              :value="Number(item.dictValue)"
            >
              {{ item.dictLabel }}
            </el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitLoading" @click="handleSubmit">确定</el-button>
      </template>
    </el-dialog>

    <!-- 分配角色抽屉（v-if 挂载使表格高度自适应生效，@closed 动画结束后卸载） -->
    <UserAssignRoleDrawer
      v-if="assignDrawerAlive"
      v-model="assignDrawerVisible"
      :mode="assignMode"
      :user="assignTargetUser"
      :user-ids="selectedUserIds"
      @success="getList"
      @closed="assignDrawerAlive = false"
    />

    <UserPermissionDrawer v-model="diagnosisVisible" :row="diagnosisTarget" @success="getList" />

    <!-- 企业IM绑定弹窗（审批消息推送企微/钉钉的用户映射） -->
    <UserImBindingDialog
      v-model="imBindingVisible"
      :user="imBindingUser"
      @saved="getList"
    />

    <!-- 导入对话框 -->
    <UserImportDialog ref="importDialogRef" @success="getList" />
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, computed, onMounted, nextTick, h } from 'vue'
import { ElMessage, ElMessageBox, ElInput, ElButton } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import {
  getUserList, getUser, addUser, updateUser, deleteUser, resetPassword, unlockUser, exportUsers
} from '@/api/system'
import { getAllRoles } from '@/api/system'
import { getAllPositions } from '@/api/system'
import { getDeptTree } from '@/api/system'
import { formatDateTime } from '@/utils/dateFormat'
import { useResponsive } from '@/composables/useResponsive'
import { useUserStore } from '@/stores/user'
import { canAssignRole, isAdmin, isPlatformAdmin } from '@/utils/adminIdentity'
import { hasAllPermissions } from '@/directives/permission'
import UserPermissionDrawer from './components/UserPermissionDrawer.vue'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
const { tableHeight } = useTableHeight()
import MobileSearchDrawer from '@/components/MobileSearchDrawer.vue'
import MobileSearchButton from '@/components/MobileSearchButton.vue'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import UserImportDialog from './UserImportDialog.vue'
import UserAssignRoleDrawer from './components/UserAssignRoleDrawer.vue'
import UserImBindingDialog from './components/UserImBindingDialog.vue'
import type { User, UserQuery, UserRequest, Role, DeptTree, Position } from '@/types/system'
import { DICT_TYPE } from '@/constants/dict'
import DictValue from '@/components/DictValue.vue'
import { useDict } from '@/composables/useDict'

const userStore = useUserStore()
const { isMobile } = useResponsive()
const { dictData: statusOptions } = useDict(DICT_TYPE.SYS_NORMAL_DISABLE)


// 表格实例
const tableRef = ref<VxeTableInstance<User> | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)

// 查询参数
const queryParams = reactive<UserQuery>({
  pageNum: 1,
  pageSize: 20,
  username: '',
  nickname: '',
  phone: '',
  status: undefined,
  deptId: undefined
})

// 序号计算
const pageNumRef = computed(() => queryParams.pageNum)
const pageSizeRef = computed(() => queryParams.pageSize)
const { seqMethod } = useTableSeq({ currentPage: pageNumRef, pageSize: pageSizeRef })

// 表格数据
const loading = ref(false)
const tableData = ref<User[]>([])
const total = ref(0)

// 移动端状态
const searchDrawerVisible = ref(false)
const selectedRow = ref<User | null>(null)

// 计算激活的搜索条件数量
const activeConditionsCount = computed(() => {
  let count = 0
  if (queryParams.username) count++
  if (queryParams.nickname) count++
  if (queryParams.phone) count++
  if (queryParams.status !== undefined) count++
  if (queryParams.deptId !== undefined) count++
  if (queryParams.legacyOnly) count++
  return count
})

// 对话框
const dialogVisible = ref(false)
const dialogTitle = computed(() => (form.id ? '编辑用户' : '新增用户'))
const formRef = ref<FormInstance>()
const submitLoading = ref(false)

// 导入对话框
const importDialogRef = ref<InstanceType<typeof UserImportDialog>>()

// 表单数据
const form = reactive<UserRequest>({
  id: undefined,
  username: '',
  nickname: '',
  password: '',
  phone: '',
  email: '',
  deptId: undefined,
  positionIds: [],
  roleIds: [],
  status: 1
})

// 表单验证规则
const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  nickname: [{ required: true, message: '请输入昵称', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

// 部门树和角色列表
const deptTree = ref<DeptTree[]>([])

// 左侧部门树（「全部」与真实顶级部门同级平铺）
const deptTreeRef = ref()
const deptTreeData = computed(() => [
  { id: 0, deptName: '全部', children: [] },
  ...deptTree.value
])

/** 点击部门树节点过滤：全部(0)清空条件，否则按部门精确过滤 */
const handleDeptNodeClick = (data: { id: number }) => {
  queryParams.deptId = data.id === 0 ? undefined : data.id
  queryParams.pageNum = 1
  getList()
}

const roleList = ref<Role[]>([])
const positionList = ref<Position[]>([])

// 分配角色抽屉
const assignDrawerAlive = ref(false)
const assignDrawerVisible = ref(false)
const assignMode = ref<'single' | 'batch'>('single')
const assignTargetUser = ref<User | null>(null)

// 批量操作和单用户操作共用当前页勾选结果。列表刷新期间禁止对旧数据发起操作。
const checkedUsers = ref<User[]>([])
const selectedUserIds = computed(() => checkedUsers.value.map(user => user.id))
const selectedUser = computed(() => !loading.value && checkedUsers.value.length === 1 ? checkedUsers.value[0] : null)

const handleCheckboxChange = () => {
  checkedUsers.value = tableRef.value?.getCheckboxRecords() ?? []
}

const handleAssignRoles = (row: User) => {
  cancelSelection()
  assignMode.value = 'single'
  assignTargetUser.value = row
  assignDrawerAlive.value = true
  assignDrawerVisible.value = true
}

// 诊断要求管理身份和两个权限码同时生效，不能使用数组形式的“任一权限”指令。
const canDiagnose = computed(() => isAdmin(userStore.userInfo) && hasAllPermissions(['system:user:query', 'system:user:diagnose']))
// 桌面工具栏与移动端共用目标身份限制，只有平台管理员可以诊断平台管理员。
const canDiagnoseUser = (row: User | null) => !!row && canDiagnose.value && (!isPlatformAdmin(row) || isPlatformAdmin(userStore.userInfo))
const diagnosisVisible = ref(false)
const diagnosisTarget = ref<User | null>(null)
const handleDiagnose = (row: User) => {
  if (!canDiagnoseUser(row)) return
  cancelSelection()
  diagnosisTarget.value = row
  diagnosisVisible.value = true
}

const imBindingVisible = ref(false)
const imBindingUser = ref<User | null>(null)

const handleImBinding = (row: User) => {
  cancelSelection()
  imBindingUser.value = row
  imBindingVisible.value = true
}

const handleBatchAssignRoles = () => {
  assignMode.value = 'batch'
  assignTargetUser.value = null
  assignDrawerAlive.value = true
  assignDrawerVisible.value = true
}

// 关联工具栏与表格
onMounted(() => {
  if (tableRef.value && toolbarRef.value) {
    tableRef.value.connect(toolbarRef.value)
  }
})

// 获取列表
const getList = async () => {
  loading.value = true
  // 翻页、筛选和保存后重新查询时，同步清除勾选标记和工具栏操作对象。
  tableRef.value?.clearCheckboxRow()
  checkedUsers.value = []
  try {
    const res = await getUserList(queryParams)
    tableData.value = res.list
    total.value = res.total
  } finally {
    loading.value = false
  }
}

// 查询
const handleQuery = () => {
  queryParams.pageNum = 1
  getList()
}

// 重置
const handleReset = () => {
  queryParams.username = ''
  queryParams.nickname = ''
  queryParams.phone = ''
  queryParams.status = undefined
  queryParams.legacyOnly = false
  queryParams.deptId = undefined
  // 桌面端部门树高亮还原到「全部」
  deptTreeRef.value?.setCurrentKey(0)
  handleQuery()
}

// 移动端抽屉搜索
const handleSearchFromDrawer = () => {
  queryParams.pageNum = 1
  getList()
}

// 移动端抽屉重置
const handleResetFromDrawer = () => {
  handleReset()
}

// 新增
const handleAdd = () => {
  resetForm()
  dialogVisible.value = true
}

// 编辑
const handleEdit = async (row: User) => {
  cancelSelection()
  resetForm()
  // 获取用户详情（包含角色ID）
  const userDetail = await getUser(row.id)
  // 账户类型由服务端维护，禁止把上一次编辑的身份带入新增表单。
  Object.assign(form, userDetail, { accountType: undefined })
  dialogVisible.value = true
}

// 删除
const handleDelete = (row: User) => {
  ElMessageBox.confirm('确定要删除该用户吗？', '提示', {
    type: 'warning'
  }).then(async () => {
    await deleteUser([row.id])
    ElMessage.success('删除成功')
    cancelSelection()
    getList()
  })
}

// 批量删除（桌面端勾选）；移动端无勾选列，仍走底部操作栏的单行删除
const handleBatchDelete = () => {
  ElMessageBox.confirm(`确定要删除选中的 ${selectedUserIds.value.length} 个用户吗？删除后将无法恢复。`, '提示', {
    type: 'warning'
  }).then(async () => {
    await deleteUser(selectedUserIds.value)
    ElMessage.success('批量删除成功')
    getList()
  })
}

// 重置密码
const handleResetPwd = (row: User) => {
  ElMessageBox.confirm(`确定要重置用户【${row.username}】的密码吗？`, '提示', {
    type: 'warning'
  }).then(async () => {
    const res = await resetPassword(row.id)
    const newPwd = res.data
    // 用 alert 弹窗展示新密码（可复制），不使用 ElMessage 避免自动关闭
    await ElMessageBox.alert(
      h('div', null, [
        h('p', { style: 'margin: 0 0 8px 0; color: #e6a23c;' }, '请复制并妥善保管新密码，关闭后将无法再次查看：'),
        h(ElInput, {
          modelValue: newPwd,
          readonly: true,
          style: 'margin-top: 8px;'
        }),
        h('div', { style: 'margin-top: 12px; text-align: right;' }, [
          h(ElButton, {
            type: 'primary',
            size: 'small',
            onClick: () => copyToClipboard(newPwd)
          }, '复制密码')
        ])
      ]),
      `用户【${row.username}】密码已重置`,
      { dangerouslyUseHTMLString: false }
    ).catch(() => { /* 用户主动关闭 */ })
  }, () => { /* 用户取消重置或关闭确认框 */ })
}

// 锁定标签悬浮提示：失败次数 + 预计自动解锁时间
const lockTip = (row: User) => {
  const failCount = row.passwordErrorCount ?? '-'
  const until = row.lockTime ? formatDateTime(row.lockTime) : ''
  if (row.lockRemainSeconds) {
    const remainMin = Math.ceil(row.lockRemainSeconds / 60)
    return `连续登录失败 ${failCount} 次被锁定，约 ${remainMin} 分钟后（${until}）自动解锁`
  }
  return until
    ? `连续登录失败 ${failCount} 次被锁定，截止 ${until} 自动解锁`
    : `连续登录失败 ${failCount} 次被锁定`
}

const handleUnlock = (row: User) => {
  ElMessageBox.confirm(`确定要解锁用户【${row.username}】吗？解锁后该账号可立即登录。`, '提示', {
    type: 'warning'
  }).then(async () => {
    await unlockUser(row.id)
    ElMessage.success('解锁成功')
    cancelSelection()
    getList()
  })
}

const copyToClipboard = async (text: string) => {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制到剪贴板')
  } catch {
    // 降级：选中文本提示用户手动复制
    ElMessage.warning('复制失败，请手动选中复制')
  }
}

// 导出
const handleExport = async () => {
  try {
    await exportUsers(queryParams)
    ElMessage.success('导出成功')
  } catch (e) {
    console.error('导出失败', e)
  }
}

// 导入
const handleImport = () => {
  importDialogRef.value?.open()
}

// 提交表单
const handleSubmit = async () => {
  if (!formRef.value) return
  await formRef.value.validate(async (valid) => {
    if (valid) {
      submitLoading.value = true
      try {
        if (form.id) {
          await updateUser(form)
          ElMessage.success('修改成功')
        } else {
          await addUser(form)
          ElMessage.success('新增成功')
        }
        dialogVisible.value = false
        getList()
      } finally {
        submitLoading.value = false
      }
    }
  })
}

// 对话框关闭
const handleDialogClose = () => {
  formRef.value?.resetFields()
}

// 重置表单
const resetForm = () => {
  form.id = undefined
  form.username = ''
  form.nickname = ''
  form.password = ''
  form.phone = ''
  form.email = ''
  form.deptId = undefined
  form.positionIds = []
  form.roleIds = []
  form.status = 1
}

// 当前行变化（移动端选中）
const handleCurrentChange = ({ row }: { row: User | null }) => {
  if (isMobile.value) {
    selectedRow.value = row
  }
}

// 取消选择
const cancelSelection = () => {
  selectedRow.value = null
  if (tableRef.value) {
    tableRef.value.clearCurrentRow()
  }
}

// 初始化
onMounted(async () => {
  getList()
  // 获取部门树（左侧树初始高亮「全部」）
  deptTree.value = await getDeptTree()
  nextTick(() => deptTreeRef.value?.setCurrentKey(0))
  // 获取角色列表
  roleList.value = (await getAllRoles()).filter(role => canAssignRole(userStore.userInfo, role.roleCode))
  // 获取岗位列表
  positionList.value = await getAllPositions()
})
</script>

<style scoped lang="scss">
// 可用宽度不足时让单用户操作整组换行，保留右侧刷新和列设置。
.user-toolbar {
  gap: 6px;
  :deep(.vxe-buttons--wrapper), .single-user-actions {
    display: flex;
    flex-wrap: wrap;
    min-width: 0;
    gap: 8px 6px;
  }
  .el-button { margin-left: 0; padding-inline: 10px; }
  :deep(.vxe-tools--wrapper) { flex-shrink: 0; }
}

// 小屏的管理操作可超过一行，保持每个按钮和名称完整可点。
.user-actions :deep(.actions) {
  flex-wrap: wrap;
  .el-button { flex: 1 0 76px; margin-left: 0; }
}

// 左树右表布局（本页覆盖全局 .aside-tree-* 样式）：树卡片绝对定位拉伸至布局高度，
// 布局高度完全由右侧主列（表格）决定，树不参与容器高度计算——
// 否则左树高于主列时 useTableHeight 的实测校正被树钉住（delta 恒定），表格高度失准。
// 树底部随主列（表格卡）底部对齐，节点超出时树体内滚动（全局样式已配 height:100% + overflow:auto）
.aside-tree-layout {
  position: relative;

  .aside-tree-card {
    position: absolute;
    top: 0;
    bottom: 0;
    left: 0;
  }

  .aside-main {
    margin-left: 232px; // 树宽 220 + 间距 12
  }
}
</style>
