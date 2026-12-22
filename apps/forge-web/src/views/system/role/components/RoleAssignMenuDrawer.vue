<template>
  <el-drawer
    :model-value="modelValue"
    title="分配菜单"
    :size="isMobile ? '85%' : '700px'"
    @update:model-value="(val: boolean) => emit('update:modelValue', val)"
    @closed="emit('closed')"
  >
    <el-alert
      title="请勾选该角色可以访问的菜单"
      type="info"
      :closable="false"
      show-icon
      style="margin-bottom: 12px"
    />
    <el-skeleton v-if="loading" animated />
    <MenuAssignTree
      v-else-if="menuTree?.length"
      ref="menuTreeRef"
      v-model="assignedMenuIds"
      :data="menuTree"
      max-height="max(320px, calc(100vh - 210px))"
    />
    <el-empty v-else :description="menuTree ? '暂无可分配菜单' : '菜单加载失败，请重新打开'" />
    <template #footer>
      <div style="display: flex; gap: 12px">
        <el-button @click="emit('update:modelValue', false)">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="!menuTreeRef" @click="handleConfirm">确定</el-button>
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { assignRoleMenus, getMenuTree, getRoleMenus } from '@/api/system'
import MenuAssignTree from '@/components/MenuAssignTree.vue'
import { useResponsive } from '@/composables/useResponsive'
import type { MenuTree, Role } from '@/types/system'

const props = defineProps<{
  modelValue: boolean
  /** 每次打开时由父页面传入当前角色，关闭动画结束后卸载。 */
  role: Role
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  success: []
  closed: []
}>()

const { isMobile } = useResponsive()
const loading = ref(true)
const submitting = ref(false)
const menuTree = ref<MenuTree[] | null>(null)
const menuTreeRef = ref<InstanceType<typeof MenuAssignTree>>()
const assignedMenuIds = ref<number[]>([])

// 两份数据都就绪后才挂载授权树，避免加载期间或请求失败时把角色权限覆盖为空。
onMounted(async () => {
  try {
    const [tree, ids] = await Promise.all([getMenuTree(), getRoleMenus(props.role.id)])
    menuTree.value = tree
    assignedMenuIds.value = ids
  } catch (error) {
    console.error('获取角色菜单失败:', error)
  } finally {
    loading.value = false
  }
})

const handleConfirm = async () => {
  if (!menuTreeRef.value || submitting.value) return
  submitting.value = true
  try {
    // 只在提交时合并，未改动勾选的旧角色也能补齐目录，且不会把半选父级回写为全选。
    const directories = menuTreeRef.value.getHalfCheckedDirectoryIds()
    const menuIds = [...new Set([...assignedMenuIds.value, ...directories])]
    await assignRoleMenus(props.role.id, menuIds)
    ElMessage.success('分配成功')
    emit('update:modelValue', false)
    emit('success')
  } finally {
    submitting.value = false
  }
}
</script>
