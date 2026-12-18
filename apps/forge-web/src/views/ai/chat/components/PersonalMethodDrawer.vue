<template>
  <el-drawer v-model="visible" title="我的方法" size="min(600px, 100%)" append-to-body destroy-on-close>
    <el-result v-if="needsTenant" icon="info" title="请先切换到具体租户" />
    <div v-else>
      <div class="line">
        <el-radio-group v-model="tab" aria-label="方法范围" :disabled="using" @change="reset">
          <el-radio-button value="methods">个人方法</el-radio-button>
          <el-radio-button value="shares">我的分享</el-radio-button>
        </el-radio-group>
        <el-button link type="primary" :disabled="using" :loading="loading" @click="load">刷新</el-button>
      </div>
      <p v-if="tab === 'methods'" class="hint">仅本人在当前租户使用。<template v-if="canPick">「仅本轮使用」会在发送时附加方法，发送前可以移除。</template><template v-if="!pickOnly">插入输入框会把步骤作为普通消息保存。</template></p>
      <p v-else class="hint">这里显示你在当前租户提交的候选。采纳后可另行申请贡献，租户授权前可撤回申请。</p>
      <el-alert v-if="failed" type="error" :closable="false" title="加载失败，请刷新重试。" />
      <section v-else v-loading="loading">
        <el-empty v-if="!loading && !methods.length && !shares.length" :image-size="72"
          :description="tab === 'methods' ? '在 Agent 或团队的成功回答下，点击「提炼经验」保存方法' : '还没有提交过租户候选'" />
        <article v-for="row in methods" :key="row.id">
          <div class="line">
            <strong>{{ row.title }}</strong>
            <div>
              <el-button v-if="canPick" link type="primary" :disabled="busy || using" @click="use(row, true)">仅本轮使用</el-button>
              <el-button v-if="!pickOnly" link type="primary" :disabled="busy || using || disableInsert" @click="use(row)">插入输入框</el-button>
            </div>
          </div>
          <p>{{ row.description }}</p>
          <details>
            <summary>查看步骤</summary>
            <div class="steps">{{ row.instructions }}</div>
          </details>
          <div class="line">
            <small>运行 #{{ row.runId }} · {{ formatDateTime(row.createTime, true) }}</small>
            <div>
              <el-button link type="primary" :disabled="using" @click="open('share', row)">提交租户候选</el-button>
              <el-button link type="danger" :disabled="using" @click="open('remove', row)">删除</el-button>
            </div>
          </div>
        </article>
        <article v-for="record in shares" :key="String(record.candidate.id)">
          <div class="line">
            <strong>{{ record.candidate.title }}</strong>
            <DictValue :dict-type="DICT_TYPE.AI_EXPERIENCE_STATE" :value="record.candidate.state" />
          </div>
          <p>
            候选 #{{ record.candidate.id }} · 运行 #{{ record.candidate.runId }}
            <template v-if="record.candidate.skillCode"> · {{ record.candidate.skillCode }}</template>
          </p>
          <details>
            <summary>查看已分享步骤</summary>
            <div class="steps">{{ record.candidate.instructions }}</div>
          </details>
          <div class="line">
            <DictValue v-if="record.candidate.reason" :dict-type="DICT_TYPE.AI_EXPERIENCE_REASON" :value="record.candidate.reason" />
            <span v-if="record.state">平台贡献 <DictValue :dict-type="DICT_TYPE.AI_CONTRIBUTION_STATE" :value="record.state" /></span>
            <el-button v-if="record.candidate.state === 'PENDING'" link type="danger"
              @click="open('withdraw', record.candidate)">
              撤回候选
            </el-button>
            <el-button v-else-if="record.state === 'REQUESTED'" link type="danger"
              @click="open('cancel', record.candidate, record.requestId)">
              撤回贡献
            </el-button>
            <small v-else-if="!record.state && record.candidate.state === 'ADOPTED' && !record.matchesDraft && canContribute">
              合并稿含其他步骤，不能用这条候选申请贡献
            </small>
            <el-button v-else-if="!record.state && record.candidate.state === 'ADOPTED' && canContribute"
              link type="primary" @click="open('apply', record.candidate)">
              申请贡献给平台
            </el-button>
          </div>
        </article>
      </section>
    </div>
    <template #footer>
      <TablePagination v-if="total" v-model:page-num="page" v-model:page-size="size" :total="total" @change="load" />
    </template>
    <PersonalMethodDialog v-if="dialog && selected" v-model="dialog" :action="action" :method="selected"
      :request-id="requestId" @success="refresh" />
  </el-drawer>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { methodApi, type PersonalMethod, type Sharing } from '@/api/ai/experiencePlus'
import type { Experience, ExperienceId } from '@/api/ai/experience'
import { useTenantConfig } from '@/composables/useTenantConfig'
import { useUserStore } from '@/stores/user'
import { hasPermission } from '@/directives/permission'
import { formatDateTime } from '@/utils/dateFormat'
import { DICT_TYPE } from '@/constants/dict'
import DictValue from '@/components/DictValue.vue'
import TablePagination from '@/components/TablePagination.vue'
import PersonalMethodDialog from './PersonalMethodDialog.vue'

const props = defineProps<{ busy: boolean; pickOnly?: boolean; disableInsert?: boolean }>()
const visible = defineModel<boolean>({ required: true })
const emit = defineEmits<{ use: [steps: string]; pick: [row: PersonalMethod] }>()
const canPick = computed(() => hasPermission('ai:assistant:query'))
const store = useUserStore()
const { enabled, loadIfNeeded } = useTenantConfig()
const needsTenant = computed(() => enabled.value && !store.tenantId)
const canContribute = computed(() => hasPermission('ai:experience:contribute'))
const tab = ref<'methods' | 'shares'>('methods')
const methods = ref<PersonalMethod[]>([])
const shares = ref<Sharing[]>([])
const page = ref(1)
const size = ref(20)
const total = ref(0)
const loading = ref(false)
const failed = ref(false)
const using = ref(false)
const dialog = ref(false)
const selected = ref<Experience | PersonalMethod>()
const requestId = ref<ExperienceId | null>()
type Action = 'share' | 'remove' | 'withdraw' | 'apply' | 'cancel'
const action = ref<Action>('share')
let revision = 0

// 身份变更和分页时废弃旧列表及尚未完成的选用请求。
function clear() {
  revision++
  methods.value = []
  shares.value = []
  dialog.value = using.value = loading.value = failed.value = false
  selected.value = undefined
}

async function load() {
  clear()
  if (!visible.value) return
  const token = revision
  loading.value = true
  try {
    await loadIfNeeded()
    if (token !== revision || needsTenant.value) return
    if (tab.value === 'methods') {
      const data = await methodApi.page(page.value, size.value)
      if (token !== revision) return
      methods.value = data.list
      total.value = Number(data.total)
    } else {
      const data = await methodApi.mine(page.value, size.value)
      if (token !== revision) return
      shares.value = data.list
      total.value = Number(data.total)
    }
  } catch {
    if (token === revision) failed.value = true
  } finally {
    if (token === revision) loading.value = false
  }
}

function reset() {
  page.value = 1
  total.value = 0
  void load()
}

function refresh(showShares: boolean) {
  if (showShares) tab.value = 'shares'
  reset()
}

function open(next: Action, method: PersonalMethod | Experience, request?: ExperienceId | null) {
  action.value = next
  selected.value = method
  requestId.value = request
  dialog.value = true
}

// 只将再次校验过的步骤交给输入框。即使方法加载期间用户切换租户，也不能把旧内容带过去。
async function use(row: PersonalMethod, once = false) {
  if (using.value || props.busy) return
  const token = revision
  using.value = true
  try {
    const fresh = await methodApi.get(row.id)
    if (token !== revision || props.busy || !visible.value) return
    if (fresh.fingerprint !== row.fingerprint) {
      ElMessage.warning('方法已变化，请刷新后再次选用')
      return
    }
    if (once) {
      if (!canPick.value) return
      emit('pick', fresh)
    } else if (!props.pickOnly && !props.disableInsert) emit('use', fresh.instructions)
    visible.value = false
  } catch {
    // 方法可能已在其他页面删除，刷新列表以当前可用状态为准。
    if (token === revision) void load()
  } finally {
    if (token === revision) using.value = false
  }
}

watch(visible, reset, { immediate: true })
watch([() => store.tenantId, () => store.userInfo?.userId, canContribute], () => {
  clear()
  visible.value = false
})
onBeforeUnmount(clear)
</script>

<style scoped>
.line { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 8px; }
section { min-height: 120px; }
article { border-top: 1px solid var(--el-border-color-lighter); padding: 16px 0; }
strong { font-size: 15px; }
p, details { margin: 8px 0; line-height: 1.65; }
small, .hint { color: var(--el-text-color-secondary); }
summary { width: fit-content; color: var(--el-color-primary); cursor: pointer; }
.steps { background: var(--el-fill-color-light); border-radius: 6px; padding: 12px; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
