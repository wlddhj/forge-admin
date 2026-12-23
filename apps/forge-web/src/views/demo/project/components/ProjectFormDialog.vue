<template>
  <el-dialog v-model="dialogVisible" title="提交立项" width="min(560px, 94vw)" append-to-body
    :close-on-click-modal="false" @closed="resetForm">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="100px">
      <el-form-item label="项目名称" prop="projectName">
        <el-input v-model="formData.projectName" placeholder="请输入项目名称" maxlength="128" />
      </el-form-item>
      <el-form-item label="项目金额" prop="totalAmount">
        <el-input-number v-model="formData.totalAmount" :min="0" :precision="2" :step="1000"
          placeholder="元" style="width: 200px" controls-position="right" />
      </el-form-item>
      <el-form-item label="责任人" prop="bizUser">
        <el-input v-model="formData.bizUser" placeholder="请输入责任人" maxlength="64" />
      </el-form-item>
      <el-form-item label="责任部门" prop="deptName">
        <el-input v-model="formData.deptName" placeholder="请输入责任部门" maxlength="64" />
      </el-form-item>
      <el-form-item label="备注" prop="remark">
        <el-input v-model="formData.remark" type="textarea" :rows="3" placeholder="选填" maxlength="500" show-word-limit />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="submitLoading" @click="confirmSubmit">提交并发起审批</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { projectApi } from '@/api/demo/project'
import type { ProjectSubmitRequest } from '@/types/project'

/** 提交立项并发起审批，成功后由列表刷新。 */
const dialogVisible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ success: [] }>()
const submitLoading = ref(false)
const formRef = ref<FormInstance | null>(null)
const formData = reactive<ProjectSubmitRequest>({
  projectName: '',
  totalAmount: undefined,
  bizUser: '',
  deptName: '',
  remark: ''
})

const formRules: FormRules = {
  projectName: [{ required: true, message: '请输入项目名称', trigger: 'blur' }]
}

const resetForm = () => {
  formData.projectName = ''
  formData.totalAmount = undefined
  formData.bizUser = ''
  formData.deptName = ''
  formData.remark = ''
  formRef.value?.clearValidate()
}

const confirmSubmit = async () => {
  if (submitLoading.value || !formRef.value) return
  submitLoading.value = true
  try {
    if (!await formRef.value.validate().catch(() => false)) return
    await projectApi.submit(formData)
    ElMessage.success('立项已提交，审批流程已发起')
    dialogVisible.value = false
    emit('success')
  } finally {
    submitLoading.value = false
  }
}
</script>
