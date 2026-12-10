<template>
  <el-dialog
    v-model="visible"
    title="导入部门"
    width="min(680px, 94vw)"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    :show-close="!busy"
  >
    <div class="import-template">
      <p>顶级部门的上级路径留空。子部门填写完整上级路径，如「总部/华东区」。</p>
      <el-button link type="primary" @click="downloadTemplate">下载模板</el-button>
    </div>
    <el-upload
      v-model:file-list="fileList"
      :disabled="busy"
      :auto-upload="false"
      :limit="1"
      :on-exceed="handleExceed"
      accept=".xlsx"
      drag
    >
      <el-icon class="el-icon--upload"><UploadFilled /></el-icon>
      <div class="el-upload__text">拖入文件，或<em>点击选择</em></div>
      <template #tip>
        <div class="el-upload__tip">
          在模板的「部门列表」页填写数据，负责人请填登录账号。支持 .xlsx，最多 1,000 行、5 MiB。
        </div>
      </template>
    </el-upload>

    <section v-if="result" class="import-result" aria-live="polite">
      <el-alert
        v-if="result.errors.length"
        type="error"
        :closable="false"
        show-icon
        :title="`共 ${result.totalRows} 行，${result.totalRows - result.validRows} 行需修正。请修改文件后重新校验。`"
      />
      <el-alert
        v-else
        type="success"
        :closable="false"
        show-icon
        :title="`${result.validRows} 行校验通过，可以确认导入。`"
      />

      <template v-if="result.errors.length">
        <div class="import-errors">
          <table aria-label="部门导入错误">
            <thead>
              <tr><th scope="col">Excel 行号</th><th scope="col">字段</th><th scope="col">修正原因</th></tr>
            </thead>
            <tbody>
              <tr v-for="(error, index) in pageErrors" :key="index">
                <td>{{ error.rowNumber }}</td><td>{{ error.field }}</td><td>{{ error.message }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <TablePagination
          v-if="result.errors.length > 20"
          v-model:page-num="errorPage"
          v-model:page-size="errorPageSize"
          :total="result.errors.length"
          @update:page-size="errorPage = 1"
        />
      </template>
    </section>

    <template #footer>
      <el-button :disabled="busy" @click="visible = false">取消</el-button>
      <el-button :disabled="!selectedFile || busy" :loading="action === 'validate'" @click="validate">
        上传校验
      </el-button>
      <el-button type="primary" :disabled="!canImport || busy" :loading="action === 'import'" @click="submit">
        确认导入
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { UploadFilled } from '@element-plus/icons-vue'
import { ElMessage, type UploadUserFile } from 'element-plus'
import { downloadDeptImportTemplate, importDepartments, validateDeptImport } from '@/api/system/dept'
import type { DeptImportResult } from '@/api/system/dept'
import TablePagination from '@/components/TablePagination.vue'
import { useUserStore } from '@/stores/user'

/** 父页面控制显隐。只有实际写入成功才触发 success 并刷新部门树。 */
const props = defineProps<{ modelValue: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; success: [] }>()
const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})

const userStore = useUserStore()
const fileList = ref<UploadUserFile[]>([])
const result = ref<DeptImportResult | null>(null)
const action = ref<'validate' | 'import' | null>(null)
const busy = computed(() => action.value !== null)
const selectedFile = computed(() => fileList.value[0]?.raw)
const canImport = computed(() => result.value !== null && result.value.errors.length === 0
  && result.value.validRows === result.value.totalRows && result.value.validRows > 0)

const errorPage = ref(1)
const errorPageSize = ref(20)
const pageErrors = computed(() => {
  const start = (errorPage.value - 1) * errorPageSize.value
  return result.value?.errors.slice(start, start + errorPageSize.value) ?? []
})

// 换文件、切换租户或关闭弹窗都会作废校验，迟到的响应不得恢复旧结果。
let revision = 0
function resetValidation() {
  revision++
  result.value = null
  errorPage.value = 1
  errorPageSize.value = 20
}

watch([selectedFile, () => userStore.tenantId], resetValidation, { flush: 'sync' })
watch(() => props.modelValue, () => {
  fileList.value = []
  resetValidation()
})

function handleExceed() {
  ElMessage.warning('请先移除已选文件')
}

async function downloadTemplate() {
  try {
    const blob = await downloadDeptImportTemplate()
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = '部门导入模板.xlsx'
    link.click()
    URL.revokeObjectURL(url)
  } catch {
    // 公共请求层负责展示下载错误。
  }
}

async function validate() {
  const file = selectedFile.value
  if (!file || busy.value) return
  if (!file.name.toLowerCase().endsWith('.xlsx') || file.size === 0 || file.size > 5 * 1024 * 1024) {
    ElMessage.warning('请选择非空的 .xlsx 文件，大小不能超过 5 MiB')
    return
  }
  resetValidation()
  const current = revision
  action.value = 'validate'
  try {
    const checked = await validateDeptImport(file)
    if (current === revision) result.value = checked
  } catch {
    // 公共请求层负责展示文件级校验错误。
  } finally {
    action.value = null
  }
}

async function submit() {
  const file = selectedFile.value
  const checked = result.value
  if (!file || !checked || !canImport.value || busy.value) return

  const current = revision
  action.value = 'import'
  try {
    const imported = await importDepartments(file, checked.tenantId)
    if (current !== revision) return
    if (imported.errors.length || imported.createdCount === 0) {
      result.value = imported
      return
    }
    ElMessage.success(`成功导入 ${imported.createdCount} 个部门`)
    visible.value = false
    emit('success')
  } catch {
    // 失败后重新校验可发现期间的租户切换或部门树变更。
    if (current === revision) resetValidation()
  } finally {
    action.value = null
  }
}
</script>

<style scoped>
.import-template {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 4px 16px;
  margin-bottom: 12px;
}

.import-template p {
  margin: 0;
  line-height: 1.6;
}

.import-result {
  margin-top: 16px;
}

.import-errors {
  margin: 8px 0;
  max-height: 270px;
  overflow: auto;
}

.import-errors table {
  width: 100%;
  border-collapse: collapse;
  text-align: left;
}

.import-errors th,
.import-errors td {
  padding: 8px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}

.import-errors th {
  position: sticky;
  top: 0;
  background: var(--el-fill-color-light);
  white-space: nowrap;
}
</style>
