<template>
  <el-dialog v-model="visible" :title="title" width="500px" class="dialog-form-responsive" @closed="handleClosed">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="100px">
      <el-form-item label="岗位名称" prop="positionName">
        <el-input v-model="formData.positionName" placeholder="请输入岗位名称" />
      </el-form-item>
      <el-form-item label="岗位编码" prop="positionCode">
        <el-input v-model="formData.positionCode" placeholder="请输入岗位编码" />
      </el-form-item>
      <el-form-item label="所属部门" prop="deptId">
        <el-tree-select
          v-model="formData.deptId"
          :data="deptTree"
          :props="({ label: 'deptName', value: 'id' } as any)"
          placeholder="请选择所属部门（选填）"
          check-strictly
          clearable
          filterable
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="排序">
        <el-input-number v-model="formData.sortOrder" :min="0" style="width: 100%" />
      </el-form-item>
      <el-form-item label="状态">
        <el-radio-group v-model="formData.status">
          <el-radio :value="1">启用</el-radio>
          <el-radio :value="0">禁用</el-radio>
        </el-radio-group>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, reactive, computed, watch, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { addPosition, updatePosition, getDeptTree } from '@/api/system'
import type { DeptTree, Position, PositionRequest } from '@/types/system'

const props = defineProps<{
  modelValue: boolean
  /** 编辑时传入行数据；新增时传 null */
  row?: Position | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'success'): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val) => emit('update:modelValue', val)
})

const title = computed(() => (props.row?.id ? '编辑岗位' : '新增岗位'))

const formRef = ref<FormInstance>()
const submitting = ref(false)
const deptTree = ref<DeptTree[]>([])
const formData = reactive<PositionRequest>({ positionName: '', positionCode: '', deptId: undefined, sortOrder: 0, status: 1 })
const formRules: FormRules = {
  positionName: [{ required: true, message: '请输入岗位名称', trigger: 'blur' }],
  positionCode: [{ required: true, message: '请输入岗位编码', trigger: 'blur' }]
}

/** 表单初始化的唯一出口：新增时整体清空（含 id / deptId，不沿用上一次编辑的值），编辑时回显 */
const initForm = (row: Position | null | undefined) => {
  Object.assign(formData, {
    id: row?.id,
    positionName: row?.positionName ?? '',
    positionCode: row?.positionCode ?? '',
    deptId: row?.deptId ?? undefined,
    sortOrder: row?.sortOrder ?? 0,
    status: row?.status ?? 1
  })
}

const loadDeptTree = async () => {
  try {
    deptTree.value = await getDeptTree()
  } catch {
    // 请求层已统一提示；部门树为空时所属部门只能留空，不影响其余字段保存
    deptTree.value = []
  }
}

// 打开时整体初始化，并重拉部门树（避免平台超管切换租户后看到旧租户数据）。
// 同时监听 row：弹窗已打开时切换目标（如编辑态下再触发新增），标题与表单才能保持一致；
// immediate 兼容父级用 v-if 控制、挂载即处于打开状态的用法
watch(
  [() => props.modelValue, () => props.row],
  async ([open]) => {
    if (!open) return
    initForm(props.row)
    nextTick(() => formRef.value?.clearValidate())
    await loadDeptTree()
  },
  { immediate: true }
)

const handleSubmit = async () => {
  if (!formRef.value) return
  await formRef.value.validate()
  submitting.value = true
  try {
    // 只提交接口字段，不带列表行上的 deptName / createTime
    const data: PositionRequest = {
      id: formData.id,
      positionName: formData.positionName,
      positionCode: formData.positionCode,
      deptId: formData.deptId,
      sortOrder: formData.sortOrder,
      status: formData.status
    }
    if (formData.id) {
      await updatePosition(data)
      ElMessage.success('更新成功')
    } else {
      await addPosition(data)
      ElMessage.success('新增成功')
    }
    visible.value = false
    emit('success')
  } finally {
    submitting.value = false
  }
}

/** 关闭动画结束后再清空，避免淡出过程中字段闪成空白；下一次打开时还会再初始化 */
const handleClosed = () => {
  initForm(null)
  formRef.value?.clearValidate()
}
</script>
