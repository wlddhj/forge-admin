<template>
  <el-dialog v-model="visible" :title="title" width="500px" class="dialog-form-responsive">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="100px">
      <el-form-item label="上级部门">
        <el-tree-select
          v-model="formData.parentId"
          :data="deptTreeOptions"
          node-key="id"
          :props="{ label: 'deptName' }"
          placeholder="请选择上级部门（不选则为顶级部门）"
          clearable
          check-strictly
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="部门名称" prop="deptName">
        <el-input v-model="formData.deptName" placeholder="请输入部门名称" />
      </el-form-item>
      <el-form-item label="负责人">
        <el-select
          v-model="formData.leaderUserId"
          placeholder="请选择负责人账号"
          filterable
          clearable
          :loading="leadersLoading"
          style="width: 100%"
          @clear="formData.leaderUserId = null"
        >
          <el-option
            v-for="option in leaderOptions"
            :key="option.id"
            :label="formatLeaderOption(option)"
            :value="option.id"
          />
          <el-option
            v-if="unavailableLeader"
            :label="unavailableLeader.label"
            :value="unavailableLeader.id"
            disabled
          />
        </el-select>
        <el-text v-if="row?.leader && row.leaderUserId == null && formData.leaderUserId === undefined" size="small">
          历史负责人 {{ row.leader }}，可选择账号重新绑定。
          <el-button link type="primary" @click="formData.leaderUserId = null">清除</el-button>
        </el-text>
      </el-form-item>
      <el-form-item label="联系电话">
        <el-input v-model="formData.phone" placeholder="请输入联系电话" />
      </el-form-item>
      <el-form-item label="邮箱">
        <el-input v-model="formData.email" placeholder="请输入邮箱" />
      </el-form-item>
      <el-form-item label="排序" prop="sortOrder">
        <el-input-number v-model="formData.sortOrder" :min="0" controls-position="right" style="width: 100%" />
      </el-form-item>
      <el-form-item label="状态" prop="status">
        <el-radio-group v-model="formData.status">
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
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitLoading" @click="handleSubmit">确定</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { addDept, getDeptTree, updateDept } from '@/api/system'
import { listDeptLeaderOptions, type DeptLeaderOption } from '@/api/system/dept'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import type { DeptRequest, DeptTree } from '@/types/system'

/** row 用于编辑，parentId 用于新增子部门。成功保存后通知页面刷新。 */
const props = defineProps<{ modelValue: boolean; row?: DeptTree; parentId?: number }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})
const title = computed(() => props.row ? '编辑部门' : props.parentId ? '新增子部门' : '新增部门')

const { dictData: statusOptions } = useDict(DICT_TYPE.SYS_NORMAL_DISABLE)
const formRef = ref<FormInstance>()
const formData = reactive<DeptRequest>({ deptName: '' })
const submitLoading = ref(false)
const deptTreeOptions = ref<Pick<DeptTree, 'id' | 'deptName' | 'children'>[]>([])
const leaderOptions = ref<DeptLeaderOption[]>([])
const leadersLoading = ref(false)
const unavailableLeader = computed(() => {
  const row = props.row
  if (row?.leaderUserId == null || leaderOptions.value.some(option => option.id === row.leaderUserId)) return null
  const name = row.leaderName || row.leaderUsername || row.leader || String(row.leaderUserId)
  return { id: row.leaderUserId, label: leadersLoading.value ? name : `${name}（当前不可选）` }
})
const formRules: FormRules = {
  deptName: [{ required: true, message: '请输入部门名称', trigger: 'blur' }]
}

function formatLeaderOption(option: DeptLeaderOption) {
  return option.nickname && option.nickname !== option.username
    ? `${option.nickname}（${option.username}）`
    : option.username
}

// 每次打开时按当前租户重新拉树和负责人，关闭后丢弃未完成的请求结果。
watch(() => props.modelValue, async (open, _, onCleanup) => {
  if (!open) return
  let active = true
  onCleanup(() => { active = false })
  const row = props.row
  Object.assign(formData, row ? {
    id: row.id,
    deptName: row.deptName,
    parentId: row.parentId,
    leaderUserId: row.leaderUserId ?? undefined,
    phone: row.phone,
    email: row.email,
    sortOrder: row.sortOrder,
    status: row.status
  } : {
    id: undefined,
    deptName: '',
    parentId: props.parentId,
    leaderUserId: undefined,
    phone: '',
    email: '',
    sortOrder: 0,
    status: 1
  })
  deptTreeOptions.value = []
  leaderOptions.value = []
  leadersLoading.value = true
  await nextTick()
  formRef.value?.clearValidate()
  await Promise.allSettled([
    getDeptTree().then(tree => {
      if (active) deptTreeOptions.value = [{ id: 0, deptName: '顶级部门', children: tree }]
    }),
    listDeptLeaderOptions().then(options => {
      if (active) leaderOptions.value = options
    }).finally(() => {
      if (active) leadersLoading.value = false
    })
  ])
}, { immediate: true })

async function handleSubmit() {
  if (!formRef.value || submitLoading.value) return
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  submitLoading.value = true
  try {
    if (props.row) {
      await updateDept(formData)
      ElMessage.success('更新成功')
    } else {
      await addDept(formData)
      ElMessage.success('新增成功')
    }
    visible.value = false
    emit('success')
  } catch {
    // 请求层展示部门保存的错误，保留表单供修正。
  } finally {
    submitLoading.value = false
  }
}
</script>
