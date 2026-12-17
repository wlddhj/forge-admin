<template>
  <section class="skill-history" aria-label="技能操作记录">
    <vxe-toolbar ref="toolbarRef" :custom="!isMobile">
      <template #buttons>
        <div class="history-summary">
          <span>{{ action ? '匹配' : history.length === 100 ? '最近' : '共' }} <strong>{{ filtered.length }}</strong> 条记录</span>
          <span v-if="action && history.length === 100" class="limit">仅筛选最近 100 条</span>
        </div>
      </template>
      <template #tools>
        <el-select v-if="actions.length > 1" v-model="action" class="action-filter" clearable
          aria-label="筛选操作类型" placeholder="全部操作">
          <el-option v-for="key in actions" :key="key" :value="key" :label="getDictLabel(key)" />
        </el-select>
      </template>
    </vxe-toolbar>

    <div ref="viewport" class="history-viewport">
      <vxe-table id="aiSkillHistoryTable" ref="tableRef" :data="rows" :min-height="rows.length ? 0 : 144" :max-height="tableHeight"
        :custom-config="{ mode: 'modal', storage: false }" :row-config="{ isCurrent: true, isHover: true }"
        :column-config="{ resizable: true }" :show-overflow="false" show-header-overflow="tooltip"
        :stripe="false" size="small" border="inner" empty-text="暂无操作记录" @current-change="handleCurrentChange">
        <vxe-column v-if="!isMobile" type="seq" title="序号" width="54" align="center" :seq-method="seqMethod" />
        <vxe-column v-if="!isMobile" field="createTime" title="操作时间" width="168">
          <template #default="{ row }">{{ formatDateTime(row.createTime, true) }}</template>
        </vxe-column>
        <!-- 窄屏将时间、修订号及来源信息放到对应单元格的下一行，保留所有业务字段。 -->
        <vxe-column field="action" :title="isMobile ? '操作 / 时间' : '操作类型'" width="104">
          <template #default="{ row }">
            <dict-value :dict-type="DICT_TYPE.AI_SKILL_ACTION" :value="row.action" />
            <span v-if="isMobile" class="secondary">{{ formatDateTime(row.createTime, true) }}</span>
          </template>
        </vxe-column>
        <vxe-column field="operatorId" title="操作人" :width="isMobile ? 68 : 90" :show-overflow="isMobile ? false : 'tooltip'">
          <template #default="{ row }">
            <span class="operator" :title="'#' + row.operatorId">#{{ row.operatorId }}</span>
            <span v-if="isMobile" class="secondary">修订 {{ row.revision }}</span>
          </template>
        </vxe-column>
        <vxe-column v-if="!isMobile" field="revision" title="修订号" width="72" align="center" />
        <vxe-column field="comment" :title="isMobile ? '备注 / 指纹' : '备注'" :min-width="isMobile ? 100 : 118">
          <template #default="{ row }">
            <span v-if="row.comment || !row.ref" class="comment">{{ row.comment || '—' }}</span>
            <span v-if="row.ref" class="secondary">版本 {{ row.ref }}</span>
            <code v-if="isMobile" class="secondary" :title="row.fingerprint">{{ row.fingerprint.slice(0, 12) }}</code>
          </template>
        </vxe-column>
        <vxe-column v-if="!isMobile" field="fingerprint" title="内容指纹" width="140">
          <template #default="{ row }">
            <code :title="row.fingerprint">{{ row.fingerprint.slice(0, 12) }}</code>
          </template>
        </vxe-column>
      </vxe-table>
    </div>
    <TablePagination v-if="filtered.length > Math.min(20, pageSize)" v-model:page-num="pageNum" v-model:page-size="pageSize"
      :total="filtered.length" class="history-pagination" />
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import type { VxeTableInstance, VxeToolbarInstance } from 'vxe-table'
import type { SkillDetail } from '@/api/ai/skill'
import { useDict } from '@/composables/useDict'
import { useDrawerTableHeight } from '@/composables/useDrawerTableHeight'
import { useResponsive } from '@/composables/useResponsive'
import { useTableCurrentRow } from '@/composables/useTableCurrentRow'
import { useTableSeq } from '@/composables/useTableSeq'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'

/** 平台与租户技能共用。详情接口按最新操作在前返回至多 100 条，筛选和分页仅作用于本次结果。 */
const props = defineProps<{ history: SkillDetail['history'] }>()
const { isMobile } = useResponsive()
const { getDictLabel } = useDict(DICT_TYPE.AI_SKILL_ACTION)
const viewport = ref<HTMLElement>()
const tableRef = ref<VxeTableInstance>()
const toolbarRef = ref<VxeToolbarInstance>()
const { tableHeight } = useDrawerTableHeight({ containerRef: viewport })
const { clearCurrentRow, handleCurrentChange } = useTableCurrentRow(tableRef, isMobile)
const action = ref('')
const pageNum = ref(1)
const pageSize = ref(20)
const { seqMethod } = useTableSeq({ currentPage: pageNum, pageSize })
const actions = computed(() => [...new Set(props.history.map(item => item.action))])
const filtered = computed(() => action.value ? props.history.filter(item => item.action === action.value) : props.history)
const rows = computed(() => {
  const start = (pageNum.value - 1) * pageSize.value
  return filtered.value.slice(start, start + pageSize.value)
})

// 切换技能后丢弃上一个技能的筛选条件。筛选或调整每页条数后从第一页开始。
watch(() => props.history, () => {
  action.value = ''
  pageNum.value = 1
})
watch([action, pageSize], () => { pageNum.value = 1 })
watch(rows, clearCurrentRow)
onMounted(() => {
  if (toolbarRef.value) tableRef.value?.connect(toolbarRef.value)
})
</script>

<style scoped lang="scss">
.skill-history {
  display: flex;
  flex-direction: column;
  height: 100%;
  gap: 12px;
  font-variant-numeric: tabular-nums;
  :deep(.vxe-toolbar) { padding: 0; background: transparent; }
}
.history-summary {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 0 12px;
  font-size: 14px;
  color: var(--el-text-color-regular);
  strong { color: var(--el-text-color-primary); }
  .limit { font-size: 12px; color: var(--el-text-color-secondary); }
}
.action-filter { width: 126px; margin-right: 8px; }
.history-viewport {
  flex: 1;
  min-height: 0;
  .vxe-table {
    --vxe-ui-table-header-background-color: var(--el-fill-color-light);
    --vxe-ui-table-border-color: var(--el-border-color-lighter);
    --vxe-ui-table-cell-padding-left: 10px;
    --vxe-ui-table-cell-padding-right: 10px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 8px;
    overflow: hidden;
  }
  :deep(.vxe-cell) { overflow-wrap: anywhere; }
  .comment { white-space: pre-wrap; }
  .secondary { display: block; font-size: 12px; line-height: 1.5; color: var(--el-text-color-regular); word-break: normal; }
  * + .secondary { margin-top: 4px; }
  code { font-size: 12px; color: var(--el-text-color-regular); }
}
.history-pagination { justify-content: flex-end; flex-wrap: wrap; }
@media (max-width: 767px) {
  .history-summary { flex-direction: column; }
  .action-filter { width: 110px; margin: 0; }
  .history-pagination { justify-content: center; }
}
</style>
