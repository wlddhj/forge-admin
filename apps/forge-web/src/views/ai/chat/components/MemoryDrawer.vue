<template>
  <el-drawer v-model="visible" title="长期记忆" size="min(590px, 100%)" destroy-on-close>
    <el-result v-if="needsTenant" icon="info" title="请先切换到具体租户" />
    <div v-else class="memory-panel">
      <section class="preference">
        <div class="line">
          <strong>在对话中使用记忆</strong>
          <el-switch :model-value="setting?.enabled || false" :disabled="!setting || loading || changing"
            :loading="changing" aria-label="在对话中使用记忆" @change="toggle" />
        </div>
        <p>只在当前租户生效。开启后，普通对话、Agent 和团队主管会将匹配内容发给模型。关闭后保留条目和历史回答。</p>
      </section>
      <div class="line tabs">
        <el-radio-group v-model="tab" aria-label="记忆范围" @change="reset">
          <el-radio-button value="PERSONAL">{{ getDictLabel('PERSONAL') }}</el-radio-button>
          <el-radio-button value="TENANT">{{ getDictLabel('TENANT') }}</el-radio-button>
          <el-radio-button value="history">使用记录</el-radio-button>
        </el-radio-group>
        <el-button link type="primary" :loading="loading" @click="load">刷新</el-button>
      </div>
      <div v-if="tab !== 'history'" class="line intro">
        <span>{{ tab === 'PERSONAL' ? '仅自己可见，不会自动保存对话。' : '当前租户有记忆权限的成员可见。' }}</span>
        <el-button v-if="writable" type="primary" plain size="small" :disabled="loading || changing || !setting" @click="edit()">
          {{ tab === 'PERSONAL' ? '添加偏好' : '发布事实' }}
        </el-button>
      </div>
      <p v-else class="intro">仅显示本人的操作和对话采用的版本，不留存原文。</p>
      <section v-loading="loading" class="records">
        <el-alert v-if="failed" title="记忆加载失败，请核对当前权限后刷新。" type="error" :closable="false" />
        <el-empty v-else-if="!loading && !entries.length && !history.length" :image-size="80" :description="emptyText" />
        <article v-for="entry in entries" :key="entry.id">
          <div class="line">
            <strong class="keyword">{{ entry.keyword ? '包含「' + entry.keyword + '」' : '所有问题' }}</strong>
            <span v-if="entry.expired" class="expired">已过期</span>
            <span v-else class="meta">{{ formatDateTime(entry.expireTime, true) }} 到期</span>
          </div>
          <div class="content">{{ entry.content }}</div>
          <div class="line">
            <span class="meta">#{{ entry.id }} · 版本 {{ entry.revision }} · {{ memorySourceLabel(entry) || '手动录入' }}</span>
            <div v-if="writable" class="actions">
              <el-button type="primary" link :disabled="changing" @click="edit(entry)">修正</el-button>
              <el-button type="danger" link :disabled="changing" @click="remove(entry)">删除</el-button>
            </div>
          </div>
        </article>
        <article v-for="event in history" :key="'event-' + event.id">
          <div class="line">
            <dict-value :dict-type="DICT_TYPE.AI_MEMORY_ACTION" :value="event.actionType" />
            <span class="meta">{{ formatDateTime(event.createTime, true) }}</span>
          </div>
          <p v-if="event.memoryId">
            {{ getDictLabel(event.scopeType || '') }} #{{ event.memoryId }} · 版本 {{ event.revision }}
            <span v-if="event.runId"> · {{ event.actionType === 'RECALL' ? '运行' : '来源运行' }} #{{ event.runId }}</span>
            <span v-if="event.replyId"> · {{ event.actionType === 'RECALL' ? '对话回复' : '来源回复' }} #{{ event.replyId }}</span>
          </p>
        </article>
      </section>
      <MemoryFormDialog v-if="editing && tab !== 'history' && writable" v-model="editing" :scope="tab"
        :entry="selected" @success="reset" />
    </div>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { memoryApi, type MemoryActivity, type MemoryEntry, type MemoryScope, type MemorySetting } from '@/api/ai/memory'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { useDict } from '@/composables/useDict'
import { DICT_TYPE } from '@/constants/dict'
import { hasPermission } from '@/directives/permission'
import { useUserStore } from '@/stores/user'
import { formatDateTime } from '@/utils/dateFormat'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import MemoryFormDialog from './MemoryFormDialog.vue'
import { memorySourceLabel } from './memorySource'

// 每次打开加载本人的设置和当前页。关闭、切换租户或撤权时清除正文以及待确认操作。
const visible = defineModel<boolean>({ required: true })
const store = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const { getDictLabel } = useDict(DICT_TYPE.AI_MEMORY_SCOPE)
const needsTenant = computed(() => enabled.value && !store.tenantId)
const canUse = computed(() => hasPermission('ai:memory:use'))
const publish = computed(() => hasPermission('ai:memory:publish'))
const tab = ref<MemoryScope | 'history'>('PERSONAL')
const writable = computed(() => tab.value === 'PERSONAL' || (tab.value === 'TENANT' && publish.value))
const setting = ref<MemorySetting>()
const entries = ref<MemoryEntry[]>([])
const history = ref<MemoryActivity[]>([])
const selected = ref<MemoryEntry>()
const editing = ref(false)
const failed = ref(false)
const loading = ref(false)
const changing = ref(false)
const page = ref(1)
const size = ref(20)
const total = ref(0)
const emptyText = computed(() => tab.value === 'PERSONAL' ? '还没有保存个人偏好'
  : tab.value === 'TENANT' ? '当前租户还没有发布事实' : '暂无使用记录')
let session = 0
let request = 0
let confirming = false

function clear() {
  session++
  request++
  if (confirming) ElMessageBox.close()
  editing.value = loading.value = changing.value = false
  setting.value = selected.value = undefined
  entries.value = []
  history.value = []
  total.value = 0
}

async function load() {
  const token = ++request
  entries.value = []
  history.value = []
  failed.value = false
  loading.value = true
  try {
    await loadIfNeeded()
    if (token !== request || !visible.value || needsTenant.value || !canUse.value) return
    const scope = tab.value
    const [current, result] = await Promise.all([memoryApi.setting(), scope === 'history'
      ? memoryApi.history(page.value, size.value) : memoryApi.list(scope, page.value, size.value)])
    if (token !== request) return
    setting.value = current
    total.value = Number(result.total)
    if (scope === 'history') history.value = result.list as MemoryActivity[]
    else entries.value = result.list as MemoryEntry[]
  } catch {
    if (token === request) {
      failed.value = true
      setting.value = undefined
      total.value = 0
    }
  } finally {
    if (token === request) loading.value = false
  }
}

function reset() {
  page.value = 1
  total.value = 0
  selected.value = undefined
  void load()
}

function edit(entry?: MemoryEntry) {
  selected.value = entry
  editing.value = true
}

// 确认框打开期间可能切换租户。原请求的结果不能写回新页面，保存冲突后强制重读。
async function change(action: () => Promise<unknown>, message?: string) {
  if (changing.value || loading.value || !canUse.value || !visible.value) return
  const token = session
  changing.value = true
  try {
    if (message) {
      confirming = true
      const confirmed = await ElMessageBox.confirm(message, '长期记忆', {
        confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning'
      }).then(() => true, () => false)
      confirming = false
      if (!confirmed || token !== session) return
    }
    await action()
    if (token === session) {
      ElMessage.success('长期记忆已更新')
      reset()
    }
  } catch {
    if (token === session) void load()
  } finally {
    if (token === session) changing.value = false
  }
}

function toggle(value: boolean | number | string) {
  if (!setting.value) return
  const input = { enabled: value === true, revision: setting.value.revision }
  void change(() => memoryApi.toggle(input), input.enabled
    ? '同意将匹配的个人偏好和租户事实发送给本次对话所用的模型？此选择适用于当前租户下的后续对话，可随时关闭。'
    : undefined)
}

function remove(entry: MemoryEntry) {
  const subject = entry.scopeType === 'TENANT' ? '删除后，当前租户的所有成员都将无法再使用这条事实。' : '删除后将清除这条偏好。'
  void change(() => memoryApi.remove(entry), subject + '已经生成的历史回答不会修改。确认删除？')
}

watch(visible, open => {
  clear()
  if (open) {
    tab.value = 'PERSONAL'
    reset()
  }
}, { immediate: true })
watch([() => store.tenantId, () => store.userInfo?.userId, canUse, publish], () => {
  clear()
  visible.value = false
})
onBeforeUnmount(clear)
</script>

<style scoped>
.memory-panel { color: var(--el-text-color-regular); font-size: 14px; line-height: 1.6; }
.preference { background: var(--el-fill-color-light); border-radius: 8px; padding: 12px 15px; }
.line { display: flex; align-items: center; justify-content: space-between; gap: 6px; flex-wrap: wrap; }
strong, .content { color: var(--el-text-color-primary); }
p { margin: 6px 0 0; }
.preference p, .intro { font-size: 13px; }
.tabs { margin: 20px 0 12px; }
.intro { margin-bottom: 10px; }
.records { min-height: 135px; }
article { padding: 14px 0; border-top: 1px solid var(--el-border-color-lighter); overflow-wrap: anywhere; }
.keyword { font-size: 13px; }
.content { margin: 7px 0 10px; white-space: pre-wrap; }
.meta { font-size: 12px; color: var(--el-text-color-secondary); }
.expired { font-size: 12px; color: var(--el-color-warning); }
.actions { display: flex; flex: none; }
@media (max-width: 540px) {
  .tabs :deep(.el-radio-button__inner) { padding-inline: 9px; }
}
</style>
