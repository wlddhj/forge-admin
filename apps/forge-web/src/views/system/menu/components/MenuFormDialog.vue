<template>
  <el-dialog v-model="visible" :title="dialogTitle" width="600px" class="dialog-form-responsive">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="100px">
      <el-form-item label="上级菜单">
        <el-tree-select
          v-model="formData.parentId"
          :data="menuTreeOptions"
          node-key="id"
          :props="{ label: 'menuName' }"
          placeholder="请选择上级菜单（不选则为顶级菜单）"
          clearable
          check-strictly
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="菜单类型" prop="menuType">
        <el-radio-group v-model="formData.menuType">
          <el-radio :value="0">目录</el-radio>
          <el-radio :value="1">菜单</el-radio>
          <el-radio :value="2">按钮</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="菜单名称" prop="menuName">
        <el-input v-model="formData.menuName" placeholder="请输入菜单名称" />
      </el-form-item>
      <el-form-item v-if="formData.menuType !== 2" prop="routePath">
        <template #label>
          <span>路由路径</span>
          <el-tooltip
            content="站内路径可填写 /system/user 或相对上级目录的 user。HTTP(S) 外链始终在新窗口打开。"
            placement="top"
          >
            <el-icon class="label-tip-icon"><QuestionFilled /></el-icon>
          </el-tooltip>
        </template>
        <el-input v-model.trim="formData.routePath" placeholder="请输入站内路由路径或完整的 HTTP(S) 地址" />
        <el-text v-if="external" type="info" size="small">外链始终在新窗口打开</el-text>
      </el-form-item>
      <el-form-item v-if="canChooseWindow" label="新窗口打开" prop="isNewWindow">
        <el-switch v-model="formData.isNewWindow" :active-value="1" :inactive-value="0" />
      </el-form-item>
      <el-form-item v-if="formData.menuType === 1" label="组件路径" prop="componentPath">
        <el-input v-model="formData.componentPath" placeholder="请输入组件路径，如 /views/system/user/index" />
      </el-form-item>
      <el-form-item v-if="formData.menuType === 2" label="权限标识">
        <el-input v-model="formData.permission" placeholder="请输入权限标识，如 system:user:list" />
      </el-form-item>
      <!-- 图标/权限标识 + 排序 -->
      <el-row>
        <el-col v-if="formData.menuType !== 2" :span="12">
          <el-form-item label="图标">
            <IconPicker v-model="formData.icon" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label="排序" prop="sortOrder">
            <el-input-number v-model="formData.sortOrder" :min="0" controls-position="right" style="width: 100%" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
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
        </el-col>
        <el-col v-if="formData.menuType !== 2" :span="12">
          <el-form-item label="显示状态">
            <el-radio-group v-model="formData.visible">
              <el-radio :value="1">显示</el-radio>
              <el-radio :value="0">隐藏</el-radio>
            </el-radio-group>
          </el-form-item>
        </el-col>
        <!-- 存量菜单可手工补充插件归属，插件自身菜单由注册同步维护。 -->
        <el-col :span="12">
          <el-form-item>
            <template #label>
              <span>归属插件</span>
              <el-tooltip
                content="标记后菜单随插件启停。键须与插件描述符声明一致，否则下次启动同步时可能被清理。底座菜单请留空。"
                placement="top"
              >
                <el-icon class="label-tip-icon"><QuestionFilled /></el-icon>
              </el-tooltip>
            </template>
            <el-input v-model="formData.pluginCode" placeholder="如 demo，留空为底座菜单" clearable />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item label-width="100px">
            <template #label>
              <span>插件菜单键</span>
              <el-tooltip
                content="同一插件内唯一，是插件菜单增量同步的幂等键（如 demo-project）"
                placement="top"
              >
                <el-icon class="label-tip-icon"><QuestionFilled /></el-icon>
              </el-tooltip>
            </template>
            <el-input v-model="formData.pluginMenuKey" placeholder="如 demo-project" clearable />
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitLoading" @click="handleSubmit">确定</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { QuestionFilled } from '@element-plus/icons-vue'
import { addMenu, getMenuTree, updateMenu } from '@/api/system'
import IconPicker from '@/components/IconPicker.vue'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import type { MenuRequest, MenuTree } from '@/types/system'
import { isExternalPath, isInternalMenuPath } from '@/utils/navigationMenu'

/** 菜单新增和编辑共用表单。传 row 时编辑，否则使用 parentId 预选上级目录。 */
const props = defineProps<{
  modelValue: boolean
  row?: MenuTree | null
  parentId?: number
}>()

const emit = defineEmits<{
  'update:modelValue': [visible: boolean]
  /** 写入成功后通知列表刷新导航和表格。 */
  success: []
}>()

const visible = computed({
  get: () => props.modelValue,
  set: value => emit('update:modelValue', value)
})
const dialogTitle = computed(() => props.row ? '编辑菜单' : props.parentId ? '新增子菜单' : '新增菜单')
const { dictData: statusOptions } = useDict(DICT_TYPE.SYS_NORMAL_DISABLE)
const menuTreeOptions = ref<Pick<MenuTree, 'id' | 'menuName' | 'children'>[]>([])
const formRef = ref<FormInstance>()
const submitLoading = ref(false)
const formData = ref<MenuRequest>({ menuName: '' })
const external = computed(() => isExternalPath(formData.value.routePath?.trim()))
const canChooseWindow = computed(() => formData.value.menuType === 1 && !external.value)

const formRules: FormRules = {
  menuType: [{ required: true, message: '请选择菜单类型', trigger: 'change' }],
  menuName: [{ required: true, message: '请输入菜单名称', trigger: 'blur' }],
  routePath: [
    {
      validator: (_rule, value: string, callback) => {
        if (formData.value.menuType === 2) return callback()
        if (!value || !value.trim()) return callback(new Error('请输入路由路径'))
        const path = value.trim()
        if (isExternalPath(path)) {
          return /^https?:\/\/\S+$/i.test(path)
            ? callback()
            : callback(new Error('外链地址以 http(s):// 开头且不能包含空白字符'))
        }
        if (isInternalMenuPath(path)) return callback()
        callback(new Error('请输入站内路由路径或完整的 HTTP(S) 地址'))
      },
      trigger: 'blur'
    }
  ]
}

// 只复制可维护字段，避免把树表的 children 和上一条记录的开关带入新请求。
watch(visible, async (open) => {
  if (!open) return
  const row = props.row
  formData.value = {
    id: row?.id,
    parentId: row ? row.parentId : props.parentId,
    menuType: row?.menuType ?? 1,
    menuName: row?.menuName ?? '',
    routePath: row?.routePath ?? '',
    componentPath: row?.componentPath ?? '',
    icon: row?.icon ?? '',
    permission: row?.permission ?? '',
    sortOrder: row?.sortOrder ?? 0,
    status: row?.status ?? 1,
    visible: row?.visible ?? 1,
    isNewWindow: row?.isNewWindow ?? 0,
    pluginCode: row?.pluginCode ?? null,
    pluginMenuKey: row?.pluginMenuKey ?? null
  }
  await nextTick()
  formRef.value?.clearValidate()
  try {
    menuTreeOptions.value = [{ id: 0, menuName: '顶级菜单', children: await getMenuTree() }]
  } catch (error) {
    console.error('获取菜单树失败', error)
  }
}, { immediate: true })

const handleSubmit = async () => {
  if (!formRef.value || submitLoading.value) return
  if (!await formRef.value.validate().catch(() => false)) return
  // 类型或路径变化后隐藏的开关不再生效。外链即使没有这个开关也会新开。
  const data: MenuRequest = {
    ...formData.value,
    parentId: formData.value.parentId ?? 0,
    routePath: formData.value.routePath?.trim(),
    isExternal: formData.value.menuType !== 2 && external.value ? 1 : 0,
    isNewWindow: canChooseWindow.value ? formData.value.isNewWindow : 0
  }
  submitLoading.value = true
  try {
    if (props.row) {
      await updateMenu(data)
      ElMessage.success('更新成功')
    } else {
      await addMenu(data)
      ElMessage.success('新增成功')
    }
    visible.value = false
    emit('success')
  } finally {
    submitLoading.value = false
  }
}
</script>

<style scoped lang="scss">
.label-tip-icon {
  margin-left: 2px;
  color: var(--el-text-color-secondary);
  cursor: help;
}
</style>
