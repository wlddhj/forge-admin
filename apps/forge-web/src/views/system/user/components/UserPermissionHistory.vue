<template>
  <section v-loading="loading" class="history">
    <p class="note">这里只显示直接变更。角色定义和菜单变更可在操作日志中按「授权变更[角色#编号]」查找。</p>
    <el-empty v-if="!loading && !rows.length" :description="failed ? '变更记录加载失败' : '暂无授权变更记录'" />
    <article v-for="row in rows" :key="row.id">
      <div class="heading">
        <strong>{{ row.title.split('] ')[1] || '授权变更' }} · {{ row.operatorName || ('用户 #' + row.operatorId) }}</strong>
        <time>{{ formatDateTime(row.operateTime) }}</time>
      </div>
      <div v-for="change in changes(row)" :key="change.label" class="change">
        <span>{{ change.label }}</span>
        <template v-if="change.label === '启用状态'">
          <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="change.before" /> →
          <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="change.after" />
        </template>
        <template v-else>{{ change.before }} → {{ change.after }}</template>
      </div>
    </article>
    <TablePagination v-if="total > 20" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
  </section>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { getOperationLogList } from '@/api/system'
import type { OperationLog } from '@/types/system'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'

// 仅在拥有操作日志读权限且选中变更页时挂载，不把日志内容混入诊断接口。
const props = defineProps<{ userId: number }>()
const rows = ref<OperationLog[]>([])
const page = ref(1)
const size = ref(20)
const total = ref(0)
const loading = ref(false)
const failed = ref(false)
let sequence = 0

function value(raw: unknown, field: string) {
  if (Array.isArray(raw)) return raw.length ? raw.map(id => '#' + id).join('、') : '无'
  if (raw == null) return '—'
  if (field === '账户类型') {
    if (raw === 1) return '历史管理员'
    if (raw === 2) return '平台超级管理员'
    if (raw === 0) return '角色授权账号'
  }
  return String(raw)
}

// 只展示后端白名单中的差异字段，不直接展示请求参数或响应体。
function changes(row: OperationLog) {
  try {
    const before = JSON.parse(row.requestParam)
    const after = JSON.parse(row.jsonResult)
    if ('移除角色ID' in before) {
      return [{ label: '移除 → 新增', before: value(before['移除角色ID'], ''), after: value(after['新增角色ID'], '') }]
    }
    return ['账户类型', '部门ID', '启用状态']
      .filter(label => before[label] !== after[label])
      .map(label => ({ label, before: value(before[label], label), after: value(after[label], label) }))
  } catch {
    return [{ label: '记录格式异常', before: '—', after: '—' }]
  }
}

async function load() {
  const current = ++sequence
  loading.value = true
  failed.value = false
  rows.value = []
  try {
    const result = await getOperationLogList({
      title: `授权变更[用户#${props.userId}]`, businessType: 'GRANT', pageNum: page.value, pageSize: size.value
    })
    if (current !== sequence) return
    rows.value = result.list
    total.value = result.total
  } catch {
    if (current === sequence) failed.value = true
  } finally {
    if (current === sequence) loading.value = false
  }
}

watch(() => props.userId, () => {
  page.value = 1
  total.value = 0
  load()
}, { immediate: true })
</script>

<style scoped lang="scss">
.history { min-height: 120px; font-size: 14px; }
.note, time { color: var(--el-text-color-secondary); font-size: 13px; }
article { padding: 14px 0; border-bottom: 1px solid var(--el-border-color-lighter); }
.heading, .change { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; overflow-wrap: anywhere; }
.heading { justify-content: space-between; }
.change { margin-top: 8px; }
.change > span:first-child { min-width: 90px; color: var(--el-text-color-secondary); }
</style>
