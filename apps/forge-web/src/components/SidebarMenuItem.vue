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
      @navigate="emit('navigate', $event)"
    />
  </el-sub-menu>
  <el-menu-item
    v-else-if="isNavNode(menu)"
    :index="fullPath"
    @click="emit('navigate', { fullPath, isNewWindow: menu.isNewWindow ?? menu.meta?.isNewWindow })"
  >
    <IconPreview v-if="menu.icon" :icon="menu.icon" :size="18" />
    <span>{{ menu.menuName || menu.meta?.title }}</span>
  </el-menu-item>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import IconPreview from '@/components/IconPreview.vue'
import type { MenuTarget } from '@/composables/useMenuNavigation'
import { isNavNode, joinPath } from '@/utils/navigationMenu'

/** 侧栏、顶栏及移动端的递归菜单，兼容用户菜单树和路由回退数据。 */
const props = defineProps<{
  menu: any
  parentPath?: string
}>()

// el-menu 的 select 事件只提供路径，叶子点击时逐层转发该菜单自己的打开方式。
const emit = defineEmits<{ navigate: [target: MenuTarget] }>()

// 空目录不能退化为可点击的页面。
const visibleChildren = computed(() => (props.menu.children || []).filter(isNavNode))

const fullPath = computed(() => joinPath(props.parentPath, props.menu.routePath || props.menu.path))
</script>
