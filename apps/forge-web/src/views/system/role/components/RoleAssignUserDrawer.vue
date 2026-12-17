<template>
  <el-drawer
    :model-value="modelValue"
    :title="drawerTitle"
    :size="isMobile ? '85%' : '700px'"
    @update:model-value="(val: boolean) => emit('update:modelValue', val)"
    @closed="emit('closed')"
  >
    <div ref="containerRef" style="height: 100%; display: flex; flex-direction: column;">
      <el-alert class="assign-user-alert" title="仅调整当前数据范围内的成员。其他成员的授权保持不变。" type="info" :closable="false" />
      <el-form inline class="assign-user-search" @submit.prevent>
        <el-form-item label="用户名">
          <el-input v-model="queryParams.username" placeholder="请输入用户名" clearable style="width: 130px" @keyup.enter="handleSearch" />
        </el-form-item>
        <el-form-item label="昵称">
          <el-input v-model="queryParams.nickname" placeholder="请输入昵称" clearable style="width: 130px" @keyup.enter="handleSearch" />
        </el-form-item>
        <el-form-item label="部门">
          <el-tree-select
            v-model="queryParams.deptId"
            :data="deptTree"
            :props="({ label: 'deptName', value: 'id' } as any)"
            placeholder="请选择部门"
            check-strictly
            clearable
            style="width: 160px"
          />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleSearch">查询</el-button>
        </el-form-item>
        <el-form-item>
          <span style="color: #909399; font-size: 12px;">已选 {{ memberIds.size }} 个用户</span>
        </el-form-item>
      </el-form>
      <vxe-table
        id="roleAssignUserTable"
        ref="tableRef"
        :data="userList"
        :height="tableHeight"
        :loading="loading"
        :row-config="{ keyField: 'id', isCurrent: true, isHover: true }"
        :checkbox-config="{ highlight: false, range: true }"
        :column-config="{ resizable: true }"
        border="none"
        stripe
        show-overflow="tooltip"
        @checkbox-change="handleCheckboxChange"
        @checkbox-all="handleCheckboxChange"
        @checkbox-range-end="handleCheckboxChange"
      >
        <vxe-column type="checkbox" width="44" align="center" />
        <vxe-column type="seq" title="序号" width="50" align="center" />
        <vxe-column field="username" title="用户名" min-width="100" />
        <vxe-column field="nickname" title="昵称" min-width="100" />
        <vxe-column field="deptName" title="部门" min-width="110" />
      </vxe-table>
      <TablePagination
        v-model:page-num="queryParams.pageNum"
        v-model:page-size="queryParams.pageSize"
        :total="total"
        @change="getUserData"
      />
    </div>
    <template #footer>
      <div style="display: flex; gap: 12px">
        <el-button @click="emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" :loading="submitLoading" :disabled="!canSubmit" @click="handleConfirm">确定</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, computed, nextTick, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import type { VxeTableInstance } from 'vxe-table'
import { getUserList, getDeptTree, getRoleUserIds, assignRoleUsers } from '@/api/system'
import type { User, Role, DeptTree } from '@/types/system'
import { useResponsive } from '@/composables/useResponsive'
import { useDrawerTableHeight } from '@/composables/useDrawerTableHeight'

const props = defineProps<{
  modelValue: boolean
  role: Role | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  success: []
  closed: []
}>()

const { isMobile } = useResponsive()

const containerRef = ref<HTMLElement>()
const { tableHeight, updateHeight } = useDrawerTableHeight({
  containerRef,
  excludeSelectors: ['.assign-user-alert', '.assign-user-search'],
  extraOffset: 25,
})

const tableRef = ref<VxeTableInstance<User> | null>(null)
const loading = ref(false)
const submitLoading = ref(false)
const userList = ref<User[]>([])
const total = ref(0)
const deptTree = ref<DeptTree[]>([])
// 保留未访问页面的既有成员。用字符串键比对 Long 类型 ID，提交时保留接口返回的原值。
const memberIds = ref(new Map<string, User['id']>())
// 读取既有成员失败时禁止提交，避免把初始化失败当成用户主动取消全部勾选。
const membersLoaded = ref(false)
const canSubmit = computed(() => !!props.role && membersLoaded.value && !loading.value)

const queryParams = ref({
  pageNum: 1,
  pageSize: 10,
  username: '',
  nickname: '',
  deptId: undefined as number | undefined
})

const drawerTitle = computed(() =>
  props.role ? `分配用户 - ${props.role.roleName}` : '分配用户'
)

// 组件由父级 v-if 控制在打开时才挂载，modelValue 初始即 true，
// el-drawer 的 @open 不会触发（无 false→true 变化），故在 onMounted 加载
onMounted(() => {
  handleOpen()
})

const handleOpen = async () => {
  queryParams.value = { pageNum: 1, pageSize: 10, username: '', nickname: '', deptId: undefined }
  membersLoaded.value = false
  memberIds.value.clear()
  loading.value = true
  try {
    const [tree, roleUserIds] = await Promise.all([
      deptTree.value.length ? Promise.resolve(deptTree.value) : getDeptTree(),
      props.role ? getRoleUserIds(props.role.id) : Promise.resolve<number[]>([])
    ])
    deptTree.value = (tree as DeptTree[]) || []
    for (const id of roleUserIds ?? []) memberIds.value.set(String(id), id)
    membersLoaded.value = true
    await getUserData()
    updateHeight()
  } finally {
    loading.value = false
  }
}

const getUserData = async () => {
  loading.value = true
  tableRef.value?.clearCurrentRow()
  try {
    const res = await getUserList(queryParams.value)
    userList.value = res.list
    total.value = res.total
    // 成员集合包含筛选结果之外的用户，表格只回显本页。
    await nextTick()
    await tableRef.value?.clearCheckboxRow()
    const checkedRows = userList.value.filter(user => memberIds.value.has(String(user.id)))
    if (checkedRows.length) {
      await tableRef.value?.setCheckboxRow(checkedRows, true)
    }
  } finally {
    loading.value = false
  }
}

const handleSearch = () => {
  queryParams.value.pageNum = 1
  getUserData()
}

// 单行勾选、全选和拖选都用当前页的最终勾选结果替换本页成员，保留其他页的分配。
const handleCheckboxChange = () => {
  if (!tableRef.value || loading.value) return
  for (const user of userList.value) memberIds.value.delete(String(user.id))
  for (const user of tableRef.value.getCheckboxRecords()) memberIds.value.set(String(user.id), user.id)
}

const handleConfirm = async () => {
  if (!props.role || !canSubmit.value) return
  submitLoading.value = true
  try {
    await assignRoleUsers(props.role.id, [...memberIds.value.values()])
    ElMessage.success('分配成功')
    emit('update:modelValue', false)
    emit('success')
  } finally {
    submitLoading.value = false
  }
}
</script>
