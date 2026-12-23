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
      <el-form-item label="立项日期" prop="projectDate">
        <el-date-picker v-model="formData.projectDate" type="date" value-format="YYYY-MM-DD"
          placeholder="请选择立项日期" style="width: 200px" />
      </el-form-item>
      <el-form-item label="开标时间" prop="bidOpeningTime">
        <el-date-picker v-model="formData.bidOpeningTime" type="datetime" format="YYYY-MM-DD HH:mm:ss"
          placeholder="请选择开标日期和时间" style="width: 220px" />
      </el-form-item>
      <el-form-item label="参标单位数" prop="bidderCount">
        <el-input-number v-model="formData.bidderCount" :min="0" :max="2147483647" :precision="0"
          :step="1" step-strictly placeholder="请输入参标单位数" style="width: 200px" controls-position="right" />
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
// 日期时间选择器保留本地 Date，提交时统一转换为接口使用的秒级时间戳。
type ProjectForm = Omit<ProjectSubmitRequest, 'bidOpeningTime'> & { bidOpeningTime?: Date }
const emptyForm = (): ProjectForm => ({
  projectName: '',
  totalAmount: undefined,
  projectDate: undefined,
  bidOpeningTime: undefined,
  bidderCount: undefined,
  bizUser: '',
  deptName: '',
  remark: ''
})
const formData = reactive(emptyForm())

const formRules: FormRules = {
  projectName: [{ required: true, message: '请输入项目名称', trigger: 'blur' }]
}

const resetForm = () => {
  // 显式清空所有选填项，避免再次发起时沿用上次的开标时间或参标单位数。
  Object.assign(formData, emptyForm())
  formRef.value?.clearValidate()
}

const confirmSubmit = async () => {
  if (submitLoading.value || !formRef.value) return
  submitLoading.value = true
  try {
    if (!await formRef.value.validate().catch(() => false)) return
    const { bidOpeningTime, ...fields } = formData
    await projectApi.submit({
      ...fields,
      bidOpeningTime: bidOpeningTime ? Math.floor(bidOpeningTime.getTime() / 1000) : undefined
    })
    ElMessage.success('立项已提交，审批流程已发起')
    dialogVisible.value = false
    emit('success')
  } finally {
    submitLoading.value = false
  }
}
</script>
