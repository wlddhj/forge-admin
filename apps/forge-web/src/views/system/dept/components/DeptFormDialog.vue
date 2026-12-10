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
        <el-input v-model="formData.leader" placeholder="请输入负责人姓名" />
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
const formRules: FormRules = {
  deptName: [{ required: true, message: '请输入部门名称', trigger: 'blur' }]
}

// 每次打开时按当前租户重新拉树，关闭后丢弃未完成的请求结果。
watch(() => props.modelValue, async (open, _, onCleanup) => {
  if (!open) return
  let active = true
  onCleanup(() => { active = false })
  const row = props.row
  Object.assign(formData, row ? {
    id: row.id,
    deptName: row.deptName,
    parentId: row.parentId,
    leader: row.leader,
    phone: row.phone,
    email: row.email,
    sortOrder: row.sortOrder,
    status: row.status
  } : {
    id: undefined,
    deptName: '',
    parentId: props.parentId,
    leader: '',
    phone: '',
    email: '',
    sortOrder: 0,
    status: 1
  })
  deptTreeOptions.value = []
  await nextTick()
  formRef.value?.clearValidate()
  try {
    const tree = await getDeptTree()
    if (active) deptTreeOptions.value = [{ id: 0, deptName: '顶级部门', children: tree }]
  } catch {
    // 请求层展示获取部门树的错误。
  }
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
