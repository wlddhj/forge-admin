<template>
  <el-sub-menu v-if="visibleChildren.length" :index="menu.routePath || `menu_${menu.id}`">
    <template #title>
      <IconPreview v-if="menu.icon" :icon="menu.icon" :size="18" />
      <span>{{ menu.menuName || menu.meta?.title }}</span>
    </template>
    <SidebarMenuItem
      v-for="child in visibleChildren"
      :key="child.id"
      :menu="child"
      :parent-path="fullPath"
    />
  </el-sub-menu>
  <el-menu-item v-else-if="isNavNode(menu)" :index="fullPath">
    <IconPreview v-if="menu.icon" :icon="menu.icon" :size="18" />
    <span>{{ menu.menuName || menu.meta?.title }}</span>
  </el-menu-item>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import IconPreview from '@/components/IconPreview.vue'
import { isNavNode } from '@/utils/navigationMenu'

const props = defineProps<{
  menu: any
  parentPath?: string
}>()

// 侧栏、顶栏和移动端共用此递归组件，空目录不能退化为可点击的页面。
const visibleChildren = computed(() => (props.menu.children || []).filter(isNavNode))

const fullPath = computed(() => {
  const p = props.menu.routePath || props.menu.path || ''
  // 外链地址直接作为 index，不与父路径拼接
  if (/^https?:\/\//.test(p) || p.startsWith('/')) return p
  return props.parentPath ? `${props.parentPath}/${p}` : p
})
</script>
