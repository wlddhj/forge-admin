# 前端开发规范

> 适用范围：`apps/forge-web`（管理端，Vue 3.4 + TypeScript + Element Plus + vxe-table）。小程序（`apps/forge-miniapp`）与大屏编辑器（`apps/forge-screen`）另行约定。
>
> 配套文档：后端接口规范见 [后端开发规范](./backend-development-specification.md)；新模块端到端流程见 [新模块开发向导](./module-development.md)。
>
> v2.0 变化：在 v1.0「页面组件组织与弹窗/抽屉拆分」专题基础上，扩充为覆盖页面开发全流程的完整规范（文件结构 / API / 页面模板 / vxe-table / 样式 / 字典 / 检查清单）。
>
> v2.1 变化：新增第 9 章「日期/时间格式化」（统一工具函数、表格列渲染、详情展示、时间范围查询）。
>
> **维护约定**：本文档与代码实际冲突时，以已验证的代码为准并回改本文档（例：API 文件导入形态以 request 封装的命名导入为当前验证形态）。可机检条款由 `scripts/frontend-spec-guard.mjs` 强制（存量豁免见 `scripts/frontend-spec-guard-baseline.txt`）。

---

## 1. 核心原则

- **一个文件一个职责**：`index.vue` 只负责"搜索 + 列表 + 编排"，弹窗/抽屉的内部实现一律独立成文件
- **复杂弹窗禁止内联**：表单弹窗、详情抽屉、导入/分配等业务弹窗必须抽为独立 Vue 文件
- **封装边界清晰**：弹窗组件自包含（表单数据、校验、加载、提交全在弹窗内），父组件只控制开关与传参
- **表格组件统一**：列表一律使用 vxe-table（不是 el-table），配 `useTableHeight` / `useTableSeq` / `vxe-toolbar`；**行内编辑表格也用 vxe-table**（编辑组件嵌 `vxe-column` 的 `#default` slot）。边界（2026-10-25 用户确认）：弹窗/抽屉/详情页内嵌的只读展示、动态列预览、勾选类辅助表格允许 el-table
- **当前行与批量勾选相互独立**。点击数据行只切换当前行，工具栏的单条操作作用于该行。复选框只控制批量操作，勾选时不高亮整行（见第 5.3 节）。
- **分页组件统一**：使用 `<TablePagination>`（不是 el-pagination），默认 `pageSize: 20`
- **枚举走数据字典**：下拉选项、状态标签全部通过 `useDict` + `DICT_TYPE` + `<dict-value>` 渲染，禁止硬编码

### 1.1 代码注释

以下要求适用于新增代码和本次修改的公共接口或业务逻辑。行为变更时，必须同步更新受影响的注释。注释默认用中文，保留 API、字段名等原始标识。

- **TypeScript 公共接口。** 对外的请求方法（含导出 API 对象中的方法）、共享 composable、工具函数和公共业务类型必须写 JSDoc。按需说明参数的取值、单位、空值语义，以及返回值、错误处理和副作用。时间戳一律标明秒或毫秒。
- **Vue 组件。** 跨页面复用的组件必须说明用途和使用条件。在 prop、emit、slot 或 `defineExpose` 声明附近，说明调用方需要了解的默认值、事件触发时机、数据约束或使用顺序。
- **关键实现。** 在复杂的异步或状态逻辑、权限展示、跨端兼容和第三方组件变通处，说明设计原因或执行顺序。用 `//` 注释脚本逻辑，用 `<!-- ... -->` 注释模板中的业务分支。
- **注释粒度。** 简单赋值、显而易见的事件转发和常规渲染可省略逐行注释。优先记录调用方必须遵守的约定和容易误改的条件。

---

## 2. 文件结构

### 2.1 全局结构

```
src/
├── api/{module}/           API 接口文件
│   └── {entity}.ts         接口定义 + 类型 + 请求函数
├── views/{module}/         页面组件
│   └── {entity}/           页面目录
│       ├── index.vue       页面入口：搜索 + 列表 + 弹窗编排
│       └── components/     页面私有组件（弹窗/抽屉）
│           ├── XxxFormDialog.vue    新增/编辑表单弹窗
│           └── XxxDetailDrawer.vue  详情抽屉
├── constants/dict.ts       字典类型常量
├── components/             公共组件
│   ├── DictValue.vue       字典标签渲染
│   ├── MobileSearchDrawer.vue  移动端搜索抽屉
│   ├── MobileSearchButton.vue  移动端搜索按钮
│   └── MobileBottomActions.vue 移动端底部操作栏
└── composables/
    ├── useDict.ts          字典数据 composable
    ├── useResponsive.ts    响应式布局 composable
    ├── useTableHeight.ts   表格高度自适应
    ├── useTableSeq.ts      序号计算
    └── useTableSort.ts     排序处理
```

### 2.2 页面目录结构

```
src/views/{module}/{entity}/
├── index.vue                      # 页面入口：搜索栏 + 表格 + 弹窗编排
└── components/                    # 页面私有组件
    ├── XxxFormDialog.vue          # 新增/编辑表单弹窗
    ├── XxxDetailDrawer.vue        # 详情抽屉
    ├── XxxImportDialog.vue        # 导入弹窗（如有）
    ├── XxxAssignYyyDialog.vue     # 分配/关联等业务弹窗（如有）
    └── XxxDataList.vue            # 子表编辑组件（抽屉内可编辑表格，见 6.6，如有）
```

### 2.3 index.vue 职责边界

| 职责 | 归属 |
|------|------|
| 搜索表单、查询参数、重置 | `index.vue` |
| 表格数据加载（getList）、分页、多选 | `index.vue` |
| 移动端适配（isMobile、搜索抽屉、底部操作栏） | `index.vue` |
| 弹窗的引用与打开（handleAdd/handleEdit 只设开关与传参） | `index.vue` |
| 弹窗内部表单、校验规则、详情加载、提交/重置 | **弹窗组件** |
| 提交成功后的列表刷新 | `index.vue`（监听 `@success` 回调） |

`index.vue` 原则上控制在 **~400 行**以内；超出时优先检查是否有应抽离的弹窗或区块。

### 2.4 是否抽离弹窗的判定标准

| 场景 | 要求 | 示例 |
|------|------|------|
| 表单新增/编辑弹窗（含校验） | **必须抽离** | `XxxFormDialog.vue` |
| 详情弹窗/抽屉（多字段展示） | **必须抽离** | `XxxDetailDrawer.vue` |
| 导入、分配角色、批量操作等业务弹窗 | **必须抽离** | `UserImportDialog.vue` |
| 纯删除/风险确认 | 内联 `ElMessageBox.confirm`，不抽离 | — |
| 仅单个输入框、无校验逻辑的极简弹窗 | 可内联；超过一个输入框即抽离 | — |

### 2.5 项目内先例

新代码对齐以下现有写法：

| 先例 | 说明 |
|------|------|
| `views/workflow/process/components/FlowDiagramDialog.vue` | 流程图弹窗 |
| `views/workflow/task/components/TaskDetailDrawer.vue` | 任务详情抽屉 |
| `views/system/user/UserImportDialog.vue` | 用户导入弹窗 |
| `views/system/dict-type/components/DictDataList.vue` | 字典数据子表（抽屉内行内编辑 + 整组批量保存，见 6.6） |

---

## 3. API 文件规范

```typescript
// src/api/{module}/{entity}.ts
import request from '@/utils/request'
import type { PageResult } from '@/utils/request'

/** 分页筛选条件，未指定状态时查询所有状态。 */
export interface XxxQuery {
  pageNum: number
  pageSize: number
  name?: string
  /** 0 表示禁用，1 表示启用，省略时按所有状态查询。 */
  status?: number
}

/** 列表和编辑表单共用的业务记录。 */
export interface XxxEntity {
  id: number
  name: string
  /** 0 表示禁用，1 表示启用。 */
  status: number
  remark: string
  createTime: string
  updateTime: string
}

export const xxxApi = {
  /** 按条件分页查询，页码从 1 开始。 */
  page: (params: XxxQuery) => request.get<PageResult<XxxEntity>>('/{module}/{entity}/list', { params }),
  /** 按业务主键获取编辑回显所需的详情。 */
  get: (id: number) => request.get<XxxEntity>(`/{module}/{entity}/${id}`),
  /** 提交新增表单，主键由服务端分配。 */
  add: (data: Partial<XxxEntity>) => request.post('/{module}/{entity}', data),
  /** 提交编辑表单，data 必须携带原记录的 ID。 */
  update: (data: Partial<XxxEntity>) => request.put('/{module}/{entity}', data),
  /** 批量删除选中记录，业务主键数组放在请求体中。 */
  delete: (ids: number[]) => request.delete('/{module}/{entity}', { data: ids })
}
```

**要点：**
- 查询用 `GET + params`，提交用 `POST/PUT + data`
- 删除用 `DELETE + body`（`{ data: ids }`）
- 所有接口字段可选（`?`）
- 接口返回值自动被 `request.ts` 拦截器解析为 `Result<T>`

---

## 4. 页面组件规范

### 4.1 Template 标准模板

```vue
<template>
  <div class="app-container">
    <!-- 1. 搜索栏（桌面端表单 + 移动端按钮） -->
    <el-card shadow="never" class="search-card">
      <el-form v-if="!isMobile" :model="queryParams" inline>
        <el-form-item label="名称">
          <el-input v-model="queryParams.name" placeholder="请输入名称" clearable style="width: 200px" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="queryParams.status" clearable style="width: 120px">
            <el-option v-for="item in statusOptions" :key="item.dictValue"
              :label="item.dictLabel" :value="item.dictValue" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" @click="handleQuery">搜索</el-button>
          <el-button @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
      <div v-else class="mobile-search-actions">
        <span class="title">{页面标题}</span>
        <div class="actions">
          <MobileSearchButton :badge-count="activeConditionsCount"
            @click="searchDrawerVisible = true" />
        </div>
      </div>
    </el-card>

    <!-- 2. 移动端搜索抽屉 -->
    <MobileSearchDrawer v-model="searchDrawerVisible" :form-data="queryParams"
      @search="handleSearchFromDrawer" @reset="handleResetFromDrawer">
      <template #form-items>
        <el-form-item label="名称" style="width: 100%">
          <el-input v-model="queryParams.name" placeholder="请输入名称" clearable />
        </el-form-item>
        <el-form-item label="状态" style="width: 100%">
          <el-select v-model="queryParams.status" clearable style="width: 100%">
            <el-option v-for="item in statusOptions" :key="item.dictValue"
              :label="item.dictLabel" :value="item.dictValue" />
          </el-select>
        </el-form-item>
      </template>
    </MobileSearchDrawer>

    <!-- 3. 数据表格 -->
    <el-card shadow="never" class="table-card">
      <vxe-toolbar v-if="!isMobile" ref="toolbarRef" custom>
        <template #buttons>
          <el-button v-permission="'{module}:{entity}:add'" type="primary" @click="handleAdd">新增</el-button>
        </template>
        <template #tools>
          <vxe-button circle icon="vxe-icon-refresh" style="margin-right: 10px" @click="handleQuery" />
        </template>
      </vxe-toolbar>

      <vxe-table
        ref="tableRef"
        id="{entity}Table"
        :custom-config="{mode: 'modal'}"
        :data="tableData"
        :height="tableHeight"
        :loading="loading"
        :row-config="{ isCurrent: true, isHover: true }"
        :column-config="{ resizable: true }"
        border="none"
        stripe
        show-overflow="tooltip"
        show-header-overflow="tooltip"
        @current-change="handleCurrentChange"
      >
        <vxe-column v-if="!isMobile" type="seq" title="序号" width="60" :seq-method="seqMethod" />
        <vxe-column field="name" title="名称" min-width="150" />
        <vxe-column field="status" title="状态" width="100">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.SYS_COMMON_STATUS" :value="row.status" />
          </template>
        </vxe-column>
        <vxe-column v-if="!isMobile" title="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button v-permission="'{module}:{entity}:query'" type="primary" link
              @click.stop="handleView(row)">详情</el-button>
            <el-button v-permission="'{module}:{entity}:edit'" type="warning" link
              @click.stop="handleEdit(row)">编辑</el-button>
            <el-button v-permission="'{module}:{entity}:delete'" type="danger" link
              @click.stop="handleDelete(row)">删除</el-button>
          </template>
        </vxe-column>
      </vxe-table>

      <TablePagination v-model:page-num="queryParams.pageNum"
        v-model:page-size="queryParams.pageSize" :total="total"
        @change="getList" />
    </el-card>

    <!-- 4. 移动端底部操作栏 -->
    <MobileBottomActions v-if="isMobile" :show="!!selectedRow" :item="selectedRow"
      :item-title="selectedRow?.name" @cancel="clearCurrentRow">
      <template #actions="{ item }">
        <el-button v-permission="'{module}:{entity}:query'" size="small"
          @click.stop="handleView(item)">详情</el-button>
        <el-button v-permission="'{module}:{entity}:edit'" size="small" type="warning"
          @click.stop="handleEdit(item)">编辑</el-button>
        <el-button v-permission="'{module}:{entity}:delete'" size="small" type="danger"
          @click.stop="handleDelete(item)">删除</el-button>
      </template>
    </MobileBottomActions>

    <!-- 5. 新增/编辑表单弹窗（独立组件，见第 6 章） -->
    <XxxFormDialog v-model="dialogVisible" :row="formRow" @success="getList" />

    <!-- 6. 详情抽屉（独立组件，见第 6 章） -->
    <XxxDetailDrawer v-model="detailVisible" :row="detailRow" />
  </div>
</template>
```

### 4.2 Script 标准模板

```vue
<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import { xxxApi } from '@/api/{module}/{entity}'
import type { XxxEntity, XxxQuery } from '@/api/{module}/{entity}'
import { useResponsive } from '@/composables/useResponsive'
import { useTableHeight } from '@/composables/useTableHeight'
import { useTableSeq } from '@/composables/useTableSeq'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import DictValue from '@/components/DictValue.vue'
import MobileSearchDrawer from '@/components/MobileSearchDrawer.vue'
import MobileSearchButton from '@/components/MobileSearchButton.vue'
import MobileBottomActions from '@/components/MobileBottomActions.vue'
import XxxFormDialog from './components/XxxFormDialog.vue'
import XxxDetailDrawer from './components/XxxDetailDrawer.vue'

const { isMobile } = useResponsive()
const { tableHeight } = useTableHeight()

// 字典数据（用于下拉选项，见第 8 章）
const { dictData: statusOptions } = useDict(DICT_TYPE.SYS_COMMON_STATUS)

// 表格引用
const tableRef = ref<VxeTableInstance<XxxEntity> | null>(null)
const toolbarRef = ref<VxeToolbarInstance | null>(null)

// 序号计算
const pageNumRef = computed(() => queryParams.pageNum)
const pageSizeRef = computed(() => queryParams.pageSize)
const { seqMethod } = useTableSeq({ currentPage: pageNumRef, pageSize: pageSizeRef })

// 查询参数
const queryParams = reactive<XxxQuery>({
  pageNum: 1, pageSize: 20,
  name: '', status: undefined
})

// 表格数据
const loading = ref(false)
const tableData = ref<XxxEntity[]>([])
const total = ref(0)
const selectedRow = ref<XxxEntity | null>(null)

// 移动端
const searchDrawerVisible = ref(false)
const activeConditionsCount = computed(() => {
  let count = 0
  if (queryParams.name) count++
  if (queryParams.status !== undefined) count++
  return count
})

// 弹窗编排：只控制开关与传参，表单/详情逻辑封装在弹窗组件内（见第 6 章）
const dialogVisible = ref(false)
const formRow = ref<XxxEntity | null>(null)
const detailVisible = ref(false)
const detailRow = ref<XxxEntity | null>(null)

// 获取列表
const getList = async () => {
  loading.value = true
  clearCurrentRow()
  // 支持当前页批量操作时，在此处同时调用第 5.3 节的 clearCheckedRows()。
  try {
    const res = await xxxApi.page(queryParams)
    tableData.value = res.data?.list || []
    total.value = res.data?.total || 0
  } catch (error) {
    console.error('获取列表失败:', error)
  } finally {
    loading.value = false
  }
}

const handleQuery = () => { queryParams.pageNum = 1; getList() }
const handleReset = () => { queryParams.name = ''; queryParams.status = undefined; handleQuery() }

// 移动端搜索
const handleSearchFromDrawer = () => { handleQuery(); searchDrawerVisible.value = false }
const handleResetFromDrawer = () => { handleReset(); searchDrawerVisible.value = false }

// 桌面端单条操作和移动端底部操作栏共用当前行。
const handleCurrentChange = ({ row }: { row: XxxEntity | null }) => {
  selectedRow.value = row
}

// 清空当前行时保留批量勾选。
const clearCurrentRow = () => {
  selectedRow.value = null
  tableRef.value?.clearCurrentRow()
}

// 新增
const handleAdd = () => {
  formRow.value = null
  dialogVisible.value = true
}

// 编辑
const handleEdit = (row: XxxEntity) => {
  formRow.value = row
  dialogVisible.value = true
}

// 详情
const handleView = (row: XxxEntity) => {
  detailRow.value = row
  detailVisible.value = true
}

// 删除
const handleDelete = async (row: XxxEntity) => {
  try {
    await ElMessageBox.confirm('确认删除吗？', '提示', { type: 'warning' })
    await xxxApi.delete([row.id])
    ElMessage.success('删除成功')
    getList()
  } catch (error) {
    console.error('删除失败:', error)
  }
}

// 初始化
onMounted(() => {
  getList()
  // 关联工具栏与表格
  if (tableRef.value && toolbarRef.value) {
    tableRef.value.connect(toolbarRef.value)
  }
})
</script>
```

---

## 5. vxe-table 规范

### 5.1 属性对照

**表格属性：**

| 属性 | 说明 |
|------|------|
| `id="{entity}Table"` | 唯一标识（必填，用于列配置持久化） |
| `:custom-config="{mode: 'modal'}"` | 自定义列弹窗模式 |
| `:height="tableHeight"` | 自适应高度（使用 useTableHeight） |
| `:loading="loading"` | 加载状态 |
| `:row-config="{ isCurrent: true, isHover: true }"` | 行配置 |
| `:column-config="{ resizable: true }"` | 列宽可调整 |
| `border="none"` | 边框样式（全局配置已设置） |
| `stripe` | 斑马纹 |
| `show-overflow="tooltip"` | 内容溢出提示 |
| `show-header-overflow="tooltip"` | 表头溢出提示 |
| `@current-change="handleCurrentChange"` | 更新当前行，供桌面端单条操作和移动端底部操作栏使用 |
| `:checkbox-config="{ highlight: false, range: true }"` | 批量勾选支持拖选，勾选时不高亮整行 |

**列属性：**

| 属性 | 说明 |
|------|------|
| `field` | 字段名 |
| `title` | 列标题 |
| `type="seq"` | 序号列（配合 :seq-method） |
| `width` | 固定宽度 |
| `min-width` | 最小宽度 |
| `fixed="right"` | 固定列 |
| `align="center"` / `align="right"` | 对齐方式 |

**工具栏属性：**

| 属性 | 说明 |
|------|------|
| `custom` | 启用自定义列功能 |
| `#buttons` | 左侧按钮插槽 |
| `#tools` | 右侧工具插槽 |

### 5.2 树形表格配置

**重要：后端接口数据规范**

树形表格接口必须返回**平铺的完整 List 数据**，由前端自动渲染树形结构：

| 做法 | 说明 |
|------|------|
| ❌ 后端组装 tree | 不要在后端组装 `children` 嵌套结构 |
| ✅ 后端返回平铺 List | 返回所有记录（含 `id`、`parentId` 字段） |
| ✅ 前端自动渲染树形 | vxe-table 根据 `rowField` + `parentField` 自动构建 |

**正确示例：**

```json
// 后端返回（平铺 List）
[
  {"id": 1, "parentId": 0, "dirName": "01"},
  {"id": 2, "parentId": 0, "dirName": "02"},
  {"id": 3, "parentId": 1, "dirName": "01-1"}
]

// 前端 tree-config 自动渲染为：
// 01
//   └─ 01-1
// 02
```

**后端 Service 实现：**

```java
// 正确做法：直接返回平铺列表
public List<XxxResponse> getTreeList() {
    return lambdaQuery()
            .orderByAsc(XxxEntity::getSortOrder)
            .list()
            .stream()
            .map(this::toResponse)
            .collect(Collectors.toList());
}

// 错误做法：不要组装 children 结构
// ❌ response.setChildren(childrenList);
```

**前端配置：**

```vue
<vxe-table
  :tree-config="{
    expandAll: !isMobile,
    indent: 20,
    transform: true,      <!-- 关键：启用 transform 模式 -->
    rowField: 'id',       <!-- 行唯一标识字段 -->
    parentField: 'parentId'  <!-- 父节点字段 -->
  }"
  :row-config="{ keyField: 'id', isCurrent: true, isHover: true }"
  ...
>
```

**展开/折叠控制：**

```typescript
const isAllExpand = ref(true)

const toggleExpandAll = () => {
  if (tableRef.value) {
    if (isAllExpand.value) {
      tableRef.value.clearTreeExpand()
    } else {
      tableRef.value.setAllTreeExpand(true)
    }
    isAllExpand.value = !isAllExpand.value
  }
}

// 高度配置（树形表格无分页）
const { tableHeight } = useTableHeight({ hasPagination: false })
```

### 5.3 当前行与批量勾选

**分别保存当前行和勾选 ID 列表，允许两者同时存在。** 各按钮仍须满足原有权限和业务条件。

| 用户操作 | 表格反馈 | 工具栏操作对象 |
|---|---|---|
| 点击数据行 | 高亮当前行，保留已有勾选 | 单条操作只读取当前行。没有当前行时，即使勾选了一条记录也要禁用单条操作 |
| 勾选、取消勾选、全选或拖选 | 只更新复选框，保留当前行及其高亮 | 批量操作只读取勾选的 ID。没有勾选时，即使已有当前行也要禁用批量操作 |

以[用户管理](../../apps/forge-web/src/views/system/user/index.vue)为例，点击用户 A，再勾选 B、C。编辑、权限诊断、IM 绑定和重置密码仍作用于 A。批量分配角色和批量删除只作用于 B、C。行内的“分配角色”直接使用该行的 `row`，通过 `@click.stop` 避免切换当前行。

在第 4 章的页面模板上增加批量操作时，沿用 `@current-change`。保留复选框的默认触发方式，不要在 `checkbox-config` 中设置 `trigger: 'row'`。如需将勾选状态存入行数据，可用 `checkField: 'checked'` 指定字段。

```vue
<!-- 桌面端 vxe-toolbar 的 #buttons 插槽 -->
<el-button v-permission="'{module}:{entity}:delete'" type="danger"
  :disabled="!checkedIds.length" @click="handleBatchDelete">批量删除</el-button>
<el-button v-permission="'{module}:{entity}:edit'" type="primary" plain
  :disabled="!selectedRow" @click="selectedRow && handleEdit(selectedRow)">编辑</el-button>

<!-- 表格仅列出与选择有关的配置 -->
<vxe-table
  ref="tableRef"
  :data="tableData"
  :row-config="{ isCurrent: true, isHover: true }"
  :checkbox-config="{ highlight: false, range: true }"
  @current-change="handleCurrentChange"
  @checkbox-change="handleCheckboxChange"
  @checkbox-all="handleCheckboxChange"
  @checkbox-range-end="handleCheckboxChange"
>
  <vxe-column v-if="!isMobile" type="checkbox" width="50" />
  <!-- 业务列 -->
</vxe-table>
```

```typescript
const checkedIds = ref<number[]>([])

// 三种勾选事件只更新批量操作对象。
const handleCheckboxChange = () => {
  checkedIds.value = tableRef.value?.getCheckboxRecords().map(row => row.id) ?? []
}

const clearCheckedRows = () => {
  checkedIds.value = []
  tableRef.value?.clearCheckboxRow()
}

// 确认框显示的数量和最终请求使用同一份勾选列表。
const handleBatchDelete = async () => {
  const ids = [...checkedIds.value]
  if (!ids.length) return
  const confirmed = await ElMessageBox.confirm(
    `确认删除勾选的 ${ids.length} 条记录吗？`, '提示', { type: 'warning' }
  ).then(() => true, () => false)
  if (!confirmed) return
  await xxxApi.delete(ids)
  await getList()
}
```

根据业务范围处理列表重载时的选择状态。

- 批量操作**仅限当前页**时，翻页、筛选或刷新都要在 `getList()` 中分别调用 `clearCurrentRow()` 和 `clearCheckedRows()`，同步清除界面标记和本地状态。
- 需要**跨页勾选**时，设置稳定的 `row-config.keyField`，在 `checkbox-config` 中开启 `reserve: true`。翻页时清除当前行，保留勾选。合并 `getCheckboxRecords()` 和 `getCheckboxReserveRecords()` 的 ID 并去重。清空全部勾选时还要调用 `clearCheckboxReserve()`。

---

## 6. 弹窗/抽屉组件规范

### 6.1 命名

- 弹窗：`XxxDialog.vue`；抽屉：`XxxDrawer.vue`；PascalCase
- 业务语义命名：表单类 `XxxFormDialog`、详情类 `XxxDetailDrawer` / `XxxDetailDialog`、导入类 `XxxImportDialog`、分配类 `XxxAssignYyyDialog`、子表数据类 `XxxDataList`（见 6.6）
- **新文件统一放在页面目录的 `components/` 子目录下**；历史文件放在模块根目录的（如 `UserImportDialog.vue`）可保持不动，不做强制回改

### 6.2 父子通信协议

| 通道 | 约定 |
|------|------|
| 显隐控制 | `v-model`：子组件 `modelValue` prop + `update:modelValue` emit + computed `visible` |
| 初始数据 | props 传入（如编辑时传 `row`），数据回显/详情加载由弹窗内部完成 |
| 结果通知 | `emit('success')`；父组件在回调中刷新列表。成功提示、关闭弹窗由弹窗自行处理 |
| 关闭/取消 | 弹窗内部处理，无需通知父组件 |

### 6.3 子组件标准模板（表单弹窗）

```vue
<!-- views/{module}/{entity}/components/XxxFormDialog.vue -->
<template>
  <el-dialog v-model="visible" :title="title" width="600px" @close="handleClose">
    <el-form ref="formRef" :model="formData" :rules="formRules" label-width="100px">
      <el-form-item label="名称" prop="name">
        <el-input v-model="formData.name" placeholder="请输入名称" />
      </el-form-item>
      <el-form-item label="状态" prop="status">
        <el-radio-group v-model="formData.status">
          <el-radio :value="1">启用</el-radio>
          <el-radio :value="0">禁用</el-radio>
        </el-radio-group>
      </el-form-item>
      <el-form-item label="备注">
        <el-input v-model="formData.remark" type="textarea" :rows="3" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" @click="handleSubmit">确定</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, computed, watch, nextTick } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { xxxApi } from '@/api/{module}/{entity}'
import type { XxxEntity } from '@/api/{module}/{entity}'

const props = defineProps<{
  modelValue: boolean
  /** 编辑时传入行数据；新增时传 null */
  row?: XxxEntity | null
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'success'): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (val) => emit('update:modelValue', val)
})

const title = computed(() => (props.row?.id ? '编辑' : '新增'))

const formRef = ref<FormInstance>()
const submitting = ref(false)
const formData = ref<Partial<XxxEntity>>({})
const formRules: FormRules = {
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }],
  status: [{ required: true, message: '请选择状态', trigger: 'change' }]
}

// 每次打开时初始化：新增重置表单，编辑回显数据
watch(
  () => props.modelValue,
  (val) => {
    if (val) {
      formData.value = props.row?.id ? { ...props.row } : { status: 1 }
      nextTick(() => formRef.value?.clearValidate())
    }
  }
)

const handleSubmit = async () => {
  if (!formRef.value) return
  await formRef.value.validate()
  try {
    submitting.value = true
    if (formData.value.id) {
      await xxxApi.update(formData.value)
      ElMessage.success('更新成功')
    } else {
      await xxxApi.add(formData.value)
      ElMessage.success('新增成功')
    }
    visible.value = false
    emit('success')
  } finally {
    submitting.value = false
  }
}

const handleClose = () => {
  formRef.value?.resetFields()
  formData.value = {}
}
</script>
```

### 6.4 父组件标准用法（index.vue）

模板中只保留一行引用：

```vue
<XxxFormDialog v-model="dialogVisible" :row="formRow" @success="getList" />
<XxxDetailDrawer v-model="detailVisible" :row="detailRow" />
```

编排逻辑只剩开关与传参：

```typescript
import XxxFormDialog from './components/XxxFormDialog.vue'
import XxxDetailDrawer from './components/XxxDetailDrawer.vue'

const dialogVisible = ref(false)
const formRow = ref<XxxEntity | null>(null)
const detailVisible = ref(false)
const detailRow = ref<XxxEntity | null>(null)

const handleAdd = () => {
  formRow.value = null
  dialogVisible.value = true
}

const handleEdit = (row: XxxEntity) => {
  formRow.value = row
  dialogVisible.value = true
}

const handleView = (row: XxxEntity) => {
  detailRow.value = row
  detailVisible.value = true
}
```

### 6.5 封装要点

- **打开时初始化**：`watch(() => props.modelValue)`，在打开瞬间重置表单或回显数据，`nextTick` 后 `clearValidate()` 清除校验残留
- **编辑回显**：优先直接使用传入的 `row`；若列表字段不全或需要最新详情，由弹窗内部调用 `xxxApi.get(row.id)` 加载，**不要**由父组件取好详情再传入
- **校验**：`FormRules` 定义在弹窗组件内，提交前 `formRef.value.validate()`
- **提交**：弹窗内部调用 API，成功后 `ElMessage.success` → 关闭 → `emit('success')`；提交按钮加 `:loading` 防重复提交
- **禁止外漏**：`formData`、`formRules`、`handleSubmit`、`formRef` 不得出现在 `index.vue` 中
- **详情类弹窗/抽屉**：同样接收 `row`，内部按 `row.id` 加载详情并渲染 `el-descriptions`

### 6.6 子表编辑（抽屉内可编辑表格）

主表行需要维护一组从表数据（如字典类型 → 字典数据）时，采用「父页面抽屉 + 独立子表组件 + vxe 行内编辑 + 脏标记整组批量保存」模式。先例：`views/system/dict-type/components/DictDataList.vue`（全项目唯一行内编辑实现，新代码对齐它）。

**适用场景判定**：

| 从表特征 | 采用方式 |
|------|------|
| 单主表键下数据量小（几十条内）、字段少、整组联动维护 | 本节：抽屉内行内编辑 + 全量批量保存，不分页 |
| 数据量大需分页、字段多、行间相互独立 | 逐行打开表单弹窗编辑（6.3），从表列表页按常规列表页写 |

**父组件（index.vue）只拥有抽屉与业务键**，模板一行引用：

```vue
<!-- 打开只设开关与传参；必须 v-if 挂载：每次打开全新挂载，
     子组件内部状态（dirty、查询参数、新增行）随之自动重置 -->
<el-drawer v-model="dataDrawerVisible" title="字典数据" :size="isMobile ? '85%' : '70%'">
  <dict-data-list v-if="dataDrawerVisible" :dict-type="currentDictType" />
</el-drawer>
```

```typescript
const dataDrawerVisible = ref(false)
const currentDictType = ref('')

const handleViewData = (row: XxxEntity) => {
  if (isMobile.value) clearCurrentRow()
  currentDictType.value = row.dictType
  dataDrawerVisible.value = true
}
```

要点：传**业务键**（如 `dictType`）而非整行对象；子组件不含 `v-model`（显隐由父级抽屉控制，见 6.2 的差异），数据由子组件自主拉取。

**子组件标准骨架**：

```typescript
const props = defineProps<{ dictType: string }>()

// 业务键变化即加载（v-if 挂载后 immediate 必触发一次）
watch(() => props.dictType, (val) => {
  if (val) { queryParams.dictType = val; getList() }
}, { immediate: true })

// 抽屉内表格高度用 useDrawerTableHeight（不是 useTableHeight）
const containerRef = ref<HTMLElement>()
const { tableHeight } = useDrawerTableHeight({
  containerRef,
  excludeSelectors: ['.search-form', '.vxe-toolbar', '.mobile-search-actions'],
})

const dirty = ref(false)
const hasChanges = computed(() => dirty.value)
const validRules = { label: [{ required: true, message: '请输入名称' }] }
```

**可编辑表格核心配置**：

```vue
<!-- spec-guard-disable-r4: 小数据量一次性全量拉取(pageSize 9999)行内编辑,无需分页 -->
<vxe-table
  id="xxxDataListTable" ref="tableRef"
  keep-source
  :data="tableData" :height="tableHeight"
  :edit-config="{}" :edit-rules="validRules"
  :checkbox-config="{ reserve: true, highlight: false }"
  @edit-closed="onEditClosed"
>
  <vxe-column type="checkbox" width="40" align="center" />
  <vxe-column type="seq" title="序号" width="50" align="center" />
  <!-- 文本/数字列：edit-render autoFocus + #edit 插槽 -->
  <vxe-column field="label" title="名称" min-width="140" align="center" :edit-render="{ autoFocus: true }">
    <template #edit="{ row }">
      <el-input v-model="row.label" size="small" />
    </template>
  </vxe-column>
  <!-- 枚举列：#default 展示态用 dict-value，#edit 放 select -->
  <vxe-column field="status" title="状态" width="90" align="center" :edit-render="{}">
    <template #default="{ row }">
      <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="row.status" />
    </template>
    <template #edit="{ row }">
      <el-select v-model="row.status" style="width: 100%" popper-class="vxe-table--ignore-clear">
        <el-option v-for="item in statusOptions" :key="item.dictValue" :label="item.dictLabel" :value="Number(item.dictValue)" />
      </el-select>
    </template>
  </vxe-column>
</vxe-table>
```

行内编辑硬性约定：

| 约定 | 说明 |
|------|------|
| `:edit-render` + `#edit` 插槽 | 每个可编辑列必须；文本/数字列加 `{ autoFocus: true }` 进入编辑即聚焦 |
| 编辑控件 `size="small"` | 适配单元格高度 |
| select 弹层 `popper-class="vxe-table--ignore-clear"` | **必须**；防止点击弹层选项触发表格清除编辑态导致选值丢失 |
| `:teleported="false"` | 仅当弹层需跟随单元格定位/就地自定义样式时使用，须配合 popper-class |
| `#default` 渲染展示态 | 枚举列用 `dict-value` / `el-tag`，空值显示 `-`；不可编辑列（如 createTime）无 `#edit` |
| `@edit-closed` → `dirty.value = true` | 一切变更以脏标记驱动「保存修改」按钮可用性 |

**脏标记 + 整组批量保存**（增删改只改本地、不逐行调 API）：

```typescript
const handleAddRow = () => {
  const newRow: XxxData = { id: undefined as any, dictType: props.dictType, label: '', status: 1, /* 其余默认值 */ }
  tableData.value.push(newRow)
  dirty.value = true
  // 直接进入该行编辑态并聚焦首列（nextTick 走 auto-import，也可显式 import）
  nextTick(() => tableRef.value?.setEditRow(newRow, 'label'))
}

const handleBatchSave = async () => {
  if (!tableRef.value) return
  // 按 edit-rules 校验全表
  const errMap = await tableRef.value.validate(true).catch(() => true)
  if (errMap) { ElMessage.error('请填写必填字段'); return }
  loading.value = true
  try {
    await batchSaveXxxData({
      dictType: props.dictType,
      dataList: tableData.value.map(row => ({
        ...row,
        id: row.id && row.id > 0 ? row.id : undefined, // 新行 id 置空；后端按业务键整组同步增删改
      })),
    })
    ElMessage.success('保存成功')
    getList()
    // 字典类从表必须：刷新前端已缓存字典，已打开页面的翻译即时生效
    reloadDictCache(props.dictType)   // import { reloadDictCache } from '@/composables/useDict'
  } finally {
    loading.value = false
  }
}

const onEditClosed = () => { dirty.value = true }
```

要点：

- **保存**：按钮 `:disabled="!hasChanges"` + `:loading`；提交前 `validate(true)` 按 `edit-rules` 全表校验；整组提交后重新 `getList()` 复位 `dirty`
- **取消修改**：直接重新 `getList()`（本地未提交改动全部丢弃）
- **删除**：勾选 `getCheckboxRecords()` → `ElMessageBox.confirm` → 本地移除（`removeCheckboxRow()` + filter）→ 置 `dirty`；不即时调 API，随保存统一提交
- **字典写入口**：保存成功后必须 `reloadDictCache(dictType)`（见 8.2 与关键约定速查）
- **不分页豁免**：全量拉取（`pageSize: 9999`）须在表格上方写 `<!-- spec-guard-disable-r4: 原因 -->` 豁免注释

**移动端降级**（`isMobile`）：

- 隐藏勾选列/序号列与次要列；操作列只留删除，走 `MobileSearchButton` + `MobileSearchDrawer` 搜索
- 新增改为 `el-dialog` 表单（`el-form` 校验通过后 push 行、置 `dirty`，仍走批量保存）
- 保存/取消走 `MobileBottomActions`（`:show="isMobile && hasChanges"`），取消即重新 `getList()`

---

## 7. 样式规范

页面样式**不需要**重复定义基础布局，只需定义特有的业务样式：

```scss
<style scoped lang="scss">
// 只定义页面特有的样式
.weight-warning {
  color: #F56C6C;
  font-weight: bold;
}

.mobile-search-actions {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 0 16px;
  .title { font-size: 18px; font-weight: bold; }
  .actions { display: flex; gap: 8px; }
}
</style>
```

**禁止使用：**
- ❌ `<el-card><template #header>` 包裹标题
- ❌ 自定义容器类名（如 `xxx-container`）
- ❌ 在页面中重复定义 `.app-container` / `.search-card` / `.table-card` 样式

**禁止重复定义布局类的原因：**
这些类的布局（间隔、分页对齐、移动端适配）统一定义在全局 `styles/table-page.scss`，页面重复定义会引发实际问题：
- 在 `.table-card` 上设置 `padding` 会与 `.el-card__body` 自带的 20px padding **双层叠加**，使表格区实际高度超出 `useTableHeight` 的计算预留值，页面出现**竖向滚动条**
- 覆盖 `.search-card` 的 `margin-bottom`（全局为 5px）会导致页面间隔与其他列表页不一致
- 页面 scoped 样式只需保留该页特有的业务样式（如内容格式化、代码块等）

---

## 8. 数据字典使用指南

数据字典用于管理枚举类型数据，实现下拉选项、状态标签等的统一管理和复用。

### 8.1 核心组件

| 组件/文件 | 说明 |
|-----------|------|
| `constants/dict.ts` | 字典类型常量定义 |
| `composables/useDict.ts` | 字典数据加载 Composable |
| `components/DictValue.vue` | 字典标签渲染组件 |

### 8.2 前端使用流程

**步骤 1：定义字典常量**

在 `constants/dict.ts` 中添加：

```typescript
/** {描述} */
{MODULE}_{ENTITY}_{ATTRIBUTE}: '{module}_{entity}_{attribute}',
```

命名规范：`UPPER_SNAKE_CASE`，格式为 `模块_实体_属性`。

**步骤 2：导入并使用字典**

```typescript
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import DictValue from '@/components/DictValue.vue'

// 获取字典数据（用于下拉选项）
const { dictData: xxxOptions } = useDict(DICT_TYPE.XXX)

// 获取字典标签（用于单独转换）
const { getDictLabel, getTagType } = useDict(DICT_TYPE.XXX)
```

**步骤 3：下拉选项绑定**

```vue
<el-select v-model="queryParams.status" clearable>
  <el-option v-for="item in statusOptions" :key="item.dictValue"
    :label="item.dictLabel" :value="item.dictValue" />
</el-select>
```

**步骤 4：表格列字典渲染**

```vue
<vxe-column field="status" title="状态" width="100">
  <template #default="{ row }">
    <dict-value :dict-type="DICT_TYPE.XXX" :value="row.status" />
  </template>
</vxe-column>
```

### 8.3 useDict Composable API

```typescript
const {
  dictData,       // DictData[] - 字典数据数组
  loading,        // boolean - 加载状态
  loadDictData,   // () => Promise<void> - 手动刷新
  getDictLabel,   // (value: string | number) => string - 获取标签文本
  getTagType,     // (value: string | number) => string - 获取标签类型
  getCssClass     // (value: string | number) => string - 获取自定义样式
} = useDict(dictType)
```

### 8.4 后端 SQL 模板

字典数据的表结构与命名规范见 [数据库设计规范](./database-design-specification.md) 第 11 章。

```sql
-- 字典类型
INSERT INTO `sys_dict_type` (`dict_name`, `dict_type`, `status`, `is_system`, `create_time`, `update_time`, `deleted`) VALUES
('{字典名称}', '{module}_{entity}_{attr}', 1, 0, NOW(), NOW(), 0);

-- 字典数据（listClass 用于指定标签样式）
INSERT INTO `sys_dict_data` (`dict_type`, `dict_label`, `dict_value`, `dict_sort`, `list_class`, `status`, `create_time`, `update_time`, `deleted`) VALUES
('{dict_type}', '启用', '1', 1, 'success', 1, NOW(), NOW(), 0),
('{dict_type}', '禁用', '0', 2, 'danger', 1, NOW(), NOW(), 0);
```

**list_class 常用值：**
- `success`（绿色）→ 正常/启用/成功状态
- `danger`（红色）→ 异常/禁用/失败状态
- `warning`（橙色）→ 警告/待处理状态
- `primary`（蓝色）→ 默认/重要状态
- `info`（灰色）→ 次要状态

---

## 9. 日期/时间格式化

### 9.1 统一工具函数

日期/时间显示**一律使用** `utils/dateFormat.ts` 的工具函数，禁止引入 dayjs/moment 等日期库，禁止手写 `toLocaleString` 或字符串拼接：

```typescript
import { formatDate, formatDateTime } from '@/utils/dateFormat'

formatDate(1718150400)        // "2024-06-12"（日期显示）
formatDateTime(1718150400)    // "2024-06-12 10:00:00"（日期时间显示）
formatDateTime(null)          // "-"（空值统一兜底）
```

**函数说明：**

| 函数 | 输出格式 | 适用场景 |
|------|---------|---------|
| `formatDate` | `YYYY-MM-DD` | 纯日期字段（生日、有效期等） |
| `formatDateTime` | `YYYY-MM-DD HH:mm:ss` | 时间字段（创建时间、操作时间、审批时间等） |

**要点：**
- 入参兼容秒级/毫秒级时间戳、字符串、`Date` 对象，内部自动判断
- 空值（`null`/`undefined`/空串/非法值）统一返回 `'-'`，模板中无需再判空

### 9.2 表格列渲染

时间列通过 `#default` 插槽调用 `formatDateTime`，列宽建议 160-180：

```vue
<vxe-column v-if="!isMobile" field="createTime" title="创建时间" width="180">
  <template #default="{ row }">{{ formatDateTime(row.createTime) }}</template>
</vxe-column>
```

### 9.3 详情展示

详情抽屉/弹窗的 `el-descriptions-item` 中直接插值：

```vue
<el-descriptions-item label="发起时间">
  {{ formatDateTime(instanceInfo?.startTime) }}
</el-descriptions-item>
```

### 9.4 搜索日期范围

时间范围查询使用独立的 `dateRange` ref（**不放入 queryParams**），通过 `el-date-picker type="daterange"` 选择，watch 同步到查询参数：

```vue
<el-form-item label="操作时间">
  <el-date-picker
    v-model="dateRange"
    type="daterange"
    range-separator="至"
    start-placeholder="开始日期"
    end-placeholder="结束日期"
    value-format="YYYY-MM-DD HH:mm:ss"
    :default-time="[new Date(0, 0, 0, 0, 0, 0), new Date(0, 0, 0, 23, 59, 59)]"
    style="width: 240px"
  />
</el-form-item>
```

```typescript
const dateRange = ref<[string, string] | null>(null)

// 监听日期范围变化，同步到查询参数
watch(dateRange, (val) => {
  if (val && val.length === 2) {
    queryParams.startTime = val[0]
    queryParams.endTime = val[1]
  } else {
    queryParams.startTime = ''
    queryParams.endTime = ''
  }
})
```

**要点：**
- `value-format="YYYY-MM-DD HH:mm:ss"`（token 为大写 `YYYY`/`HH`，dayjs 风格），提交给后端即为格式化字符串
- `:default-time` 自动补齐边界时刻：起始 00:00:00、结束 23:59:59，保证范围查询闭合
- 重置按钮中显式清空：`dateRange.value = null`
- 移动端搜索抽屉中同样配置，`style="width: 100%"`

---

## 10. 关键约定速查

| 项目 | 规范 |
|------|------|
| 前端权限 | `v-permission="'module:entity:action'"`（数组为任一匹配）或脚本 `hasPermission()` |
| 弹窗/抽屉 | 复杂弹窗抽为独立组件放页面 `components/` 目录，`v-model` 控显隐 + `@success` 刷新，禁止内联 index.vue（见第 6 章） |
| 子表编辑 | 抽屉内独立子组件 `XxxDataList.vue`（父级 `v-if` 挂载 + 业务键 prop），vxe 行内编辑 + 脏标记整组批量保存，编辑态 select 弹层加 `vxe-table--ignore-clear`（见 6.6） |
| 下拉选项 | 全部用数据字典，通过 `useDict` + `DICT_TYPE` 获取 |
| 列表枚举显示 | 用 `<dict-value :dict-type="DICT_TYPE.XXX" :value="row.xxx" />` |
| API 请求 | `import request from '@/utils/request'`，GET 用 params，POST/PUT 用 data |
| 移动端适配 | `useResponsive()` → `isMobile`，搜索抽屉 + 底部操作栏 |
| 表格组件 | 使用 vxe-table（不是 el-table） |
| 分页组件 | `<TablePagination v-model:page-num v-model:page-size :total @change />`（不是 el-pagination），默认 `pageSize: 20` |
| 表格高度 | `useTableHeight()` / `useTableHeight({ hasPagination: false })` |
| 序号列 | `<vxe-column type="seq" :seq-method="seqMethod" />` + `useTableSeq` |
| 工具栏 | `<vxe-toolbar custom>` + `tableRef.value.connect(toolbarRef.value)` |
| 刷新按钮 | `<vxe-button circle icon="vxe-icon-refresh" style="margin-right: 10px" />` |
| 当前行 | `@current-change` 更新高亮行，工具栏单条操作只读取当前行 |
| 批量勾选 | `highlight: false`，保留默认勾选触发方式，批量操作只读取勾选 ID（见第 5.3 节） |
| 日期/时间显示 | `formatDate` / `formatDateTime`（`@/utils/dateFormat`），空值返回 `'-'`；禁止 dayjs/moment 与手写拼接（见第 9 章） |
| 时间范围查询 | 独立 `dateRange` + `el-date-picker type="daterange"` + `value-format="YYYY-MM-DD HH:mm:ss"` + `default-time` 边界补齐 |

---

## 11. 检查清单

新增或修改前端代码时，按改动范围选用以下检查项。

### 11.1 基础项

- [ ] 新增或修改的公共 API、共享组件及关键逻辑已按 1.1 节补齐或更新注释
- [ ] API 文件位于 `src/api/{module}/`，查询/实体类型与请求函数齐全（第 3 章）
- [ ] 页面位于 `src/views/{module}/{entity}/`，结构符合 2.2 节
- [ ] `index.vue` 行数控制在 ~400 行以内
- [ ] 纯确认操作使用 `ElMessageBox.confirm`，未抽成组件
- [ ] 组件命名 PascalCase，`XxxDialog` / `XxxDrawer` 后缀正确
- [ ] 页面只定义特有业务样式，未重复定义 `.app-container` / `.search-card` / `.table-card`
- [ ] 日期/时间显示统一用 `formatDate` / `formatDateTime`，无 dayjs/moment 引入与手写格式化（第 9 章）

### 11.2 vxe-table 必查项

- [ ] 添加 `id="xxxTable"` 唯一标识
- [ ] 添加 `:custom-config="{mode: 'modal'}"`
- [ ] 添加 `:row-config="{ isCurrent: true, isHover: true }"`
- [ ] 添加 `:column-config="{ resizable: true }"`
- [ ] 添加 `show-header-overflow="tooltip"`
- [ ] 添加序号列 `<vxe-column type="seq" ... :seq-method="seqMethod" />`（树形页面 tree-config 例外：层级缩进与序号语义冲突，不加序号列）
- [ ] 添加工具栏 `<vxe-toolbar>` 并关联表格
- [ ] 导入 `VxeTableInstance` / `VxeToolbarInstance` 类型
- [ ] 导入并使用 `useTableHeight` / `useTableSeq`
- [ ] **无分页页面必须 `useTableHeight({ hasPagination: false })`**（默认 true 会预留 52px 分页高度，页面无 TablePagination 时表格底部多出空白；spec-guard R6 机检：spec-guard-disable-r4 豁免页与 tree-config 树形页均须设置）
- [ ] `@current-change` 更新当前行。无当前行时禁用工具栏单条操作，桌面端选行不弹出移动端底栏

### 11.3 树形表格附加项

- [ ] 添加 `:tree-config="{ transform: true, ... }"`
- [ ] 添加 `:row-config="{ keyField: 'id', ... }"`
- [ ] 配置 `useTableHeight({ hasPagination: false })`
- [ ] 添加展开/折叠按钮和逻辑

### 11.4 多选表格附加项

- [ ] 添加 `<vxe-column type="checkbox" />`
- [ ] 设置 `highlight: false`，点击数据行不改变勾选，勾选不切换当前行或高亮整行
- [ ] 处理 `@checkbox-change` 事件
- [ ] 处理 `@checkbox-all` 事件
- [ ] 处理 `@checkbox-range-end` 事件（拖选范围选择）
- [ ] 仅勾选一条且无当前行时，单条操作仍禁用。取消全部勾选后，批量操作禁用，当前行保持不变
- [ ] 点击 A 后勾选 B、C，验证单条操作只传 A，批量操作只传 B、C
- [ ] 列表重载时清理当前行和勾选状态。跨页勾选场景按第 5.3 节处理

### 11.5 弹窗/抽屉项

- [ ] 所有表单弹窗、详情弹窗/抽屉、业务弹窗（导入、分配等）均为独立 `.vue` 文件，位于页面目录 `components/` 下
- [ ] `index.vue` 中无 `formRef` / `formRules` / `formData` / `handleSubmit` 等弹窗内部逻辑
- [ ] 弹窗显隐走 `v-model`，初始数据走 props，提交结果走 `@success`
- [ ] 弹窗打开时正确初始化（新增重置、编辑回显、清除校验残留）
- [ ] 提交按钮有 `:loading`，成功后弹窗自行关闭并提示

### 11.6 子表编辑附加项（见 6.6）

- [ ] 父组件抽屉内 `v-if` 挂载子组件，传业务键 prop；子组件 `watch(..., { immediate: true })` 自主加载
- [ ] 表格有唯一 `id`、`keep-source`、`:edit-config` / `:edit-rules`、`@edit-closed` 置脏
- [ ] 可编辑列有 `:edit-render` + `#edit` 插槽，编辑控件 `size="small"`
- [ ] 编辑态 select 弹层加 `popper-class="vxe-table--ignore-clear"`
- [ ] 表格高度用 `useDrawerTableHeight`（非 `useTableHeight`）
- [ ] 增删改只改本地并置 `dirty`；保存按钮 `:disabled="!hasChanges"`，保存前 `validate(true)`，提交时 `id > 0` 才带 id（整组同步）
- [ ] 全量拉取不分页已写 `spec-guard-disable-r4` 豁免注释
- [ ] 字典类从表保存成功后调用 `reloadDictCache(dictType)`
- [ ] 移动端：新增降级为弹窗表单，保存/取消走 `MobileBottomActions`

---

## 12. 常见问题

### Q1: 工具栏自定义列按钮不显示？

确保 `vxe-toolbar` 设置了 `custom` 属性，且表格有 `id` 和 `custom-config`。

### Q2: 序号不连续？

检查 `useTableSeq` 的 `currentPage` 和 `pageSize` 是否正确绑定到查询参数。

### Q3: 树形表格展开/折叠不生效？

检查 `tree-config` 中 `rowField` 和 `parentField` 是否匹配数据结构，`row-config` 中是否设置了 `keyField`。

### Q4: 列宽无法调整？

检查 `column-config="{ resizable: true }"` 是否设置，且列未设置 `fixed`（固定列不可调整宽度）。

### Q5: 移动端行选中不触发？

检查 `row-config.isCurrent` 是否为 `true`，以及 `@current-change` 是否更新了 `selectedRow`。将 `v-if="isMobile"` 放在 `MobileBottomActions` 上，确保桌面端也能更新当前行。

---

*文档版本：v2.4*
*最后更新：2026-12-17*
