<template>
  <section v-loading="loading" class="history">
    <p class="note">仅显示用户的直接变更。角色定义和菜单变更可在操作日志中按「授权变更[角色#编号]」查找。</p>
    <div class="table-area">
      <vxe-table id="userPermissionHistoryTable" ref="historyTable" :data="historyRows" height="100%"
        :seq-config="{ seqMethod }" :row-config="{ keyField: 'id' }" :show-overflow="false"
        :scroll-y="{ enabled: false }" show-header-overflow="tooltip" stripe border="none"
        :empty-text="failed ? '变更记录加载失败' : '暂无授权变更记录'">
        <vxe-column v-if="!isMobile" type="seq" title="序号" width="52" align="center" />
        <vxe-column field="operateTime" :title="isMobile ? '时间 / 操作人' : '变更时间'" :width="isMobile ? 114 : 156">
          <template #default="{ row }">
            <time>{{ formatDateTime(row.operateTime) }}</time>
            <div v-if="isMobile">{{ row.operator }}</div>
          </template>
        </vxe-column>
        <vxe-column v-if="!isMobile" field="operator" title="操作人" min-width="96" />
        <vxe-column v-if="!isMobile" field="subject" title="变更类型" width="86" />
        <vxe-column :title="isMobile ? '变更明细' : '变更明细（变更前 → 变更后）'" :min-width="isMobile ? 180 : 280">
          <template #default="{ row }">
            <strong v-if="isMobile">{{ row.subject }}</strong>
            <div v-for="change in row.details" :key="change.label" class="change">
              <span class="field">{{ change.label }}</span>
              <span v-if="change.label === '启用状态'">
                <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="change.before" /> →
                <dict-value :dict-type="DICT_TYPE.SYS_NORMAL_DISABLE" :value="change.after" />
              </span>
              <span v-else>{{ change.before }} → {{ change.after }}</span>
            </div>
          </template>
        </vxe-column>
      </vxe-table>
    </div>
    <TablePagination v-if="total > 20" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { VxeTableInstance } from 'vxe-table'
import { useResponsive } from '@/composables/useResponsive'
import { useTableSeq } from '@/composables/useTableSeq'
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
const { isMobile } = useResponsive()
const historyTable = ref<VxeTableInstance>()
const { seqMethod } = useTableSeq({ currentPage: page, pageSize: size })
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

// 一次操作可能同时修改多个字段，明细留在同一行，序号与服务端按操作分页的口径一致。
const historyRows = computed(() => rows.value.map(row => ({
  id: row.id,
  operateTime: row.operateTime,
  operator: row.operatorName || ('用户 #' + row.operatorId),
  subject: row.title.split('] ')[1] || '授权变更',
  details: changes(row)
})))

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
    historyTable.value?.scrollTo(0, 0)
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
.history { display: flex; flex-direction: column; height: 100%; gap: 10px; min-height: 0; }
time { word-break: normal; font-variant-numeric: tabular-nums; }
.note, .field { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.change { display: flex; align-items: baseline; gap: 0 10px; flex-wrap: wrap; overflow-wrap: anywhere; }
.change + .change { margin-top: 4px; }
.field { min-width: 82px; }
.change > span:last-child { flex: 1 1 160px; }
</style>
