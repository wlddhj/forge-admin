<template>
  <el-empty v-if="!detail.versions.length" description="通过审核并发布后，这里会保留每个版本。" />
  <section v-else>
    <p>发布不改变已有绑定。需要回滚时，查看当前版本的引用，再将对应 Agent 改绑至可用的旧版。</p>
    <article v-for="version in detail.versions" :key="version.ref" class="version">
      <div>
        <strong>{{ version.ref }}</strong>
        <dict-value :dict-type="DICT_TYPE.AI_SKILL_STATE" :value="version.state" />
        <small>{{ formatDateTime(version.createTime) }}</small>
      </div>
      <div>
        <el-button type="primary" link @click="compare(version)">对比</el-button>
        <el-button type="primary" link @click="showImpact(version)">引用与影响</el-button>
        <el-button v-if="!tenant" v-permission="'ai:skill:grant'" type="primary" link
          @click="showGrants(version)">
          租户授权
        </el-button>
        <el-button v-if="detail.skill.state !== 'REVIEW'" v-permission="permission('edit')" link @click="emit('copy', version)">
          复制到工作稿
        </el-button>
      </div>
    </article>
    <h3>版本对比</h3>
    <div class="comparison">
      <section v-for="(entry, i) in compared" :key="i">
        <el-select v-model="chosen[i]" :aria-label="i ? '对照版本' : '原版本'">
          <el-option v-for="option in choices" :key="option.ref" :label="option.ref" :value="option.ref" />
        </el-select>
        <h4 :class="{ changed: entry.name !== compared[1 - i].name }">{{ entry.name }}</h4>
        <p :class="{ changed: entry.description !== compared[1 - i].description }">{{ entry.description }}</p>
        <div v-for="(line, index) in entry.instructions.split('\n')" :key="index"
          :class="{ changed: line !== compared[1 - i].instructions.split('\n')[index] }">
          {{ line }}
        </div>
      </section>
    </div>
    <small>高亮表示名称、场景或相同行号的文本不同。</small>
    <SkillGrantDialog v-if="!tenant" v-model="grantVisible" :skill-id="detail.skill.id" :version="selected" />
    <SkillImpactDialog v-model="impactVisible" :skill-id="detail.skill.id" :version="selected" @success="emit('success')" />
  </section>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { SkillDetail, SkillVersion } from '@/api/ai/skill'
import { DICT_TYPE } from '@/constants/dict'
import { formatDateTime } from '@/utils/dateFormat'
import SkillImpactDialog from './SkillImpactDialog.vue'
import SkillGrantDialog from './SkillGrantDialog.vue'
import { useSkillCenter } from '../useSkillCenter'

const { tenant, permission } = useSkillCenter()

/** 版本历史只读，当前稿始终作为一个可比较的选项。 */
const props = defineProps<{ detail: SkillDetail }>()
/** 复制仅预填编辑表单，用户保存后才生成新工作稿。 */
const emit = defineEmits<{ copy: [version: SkillVersion]; success: [] }>()
const selected = ref<SkillVersion>()
const grantVisible = ref(false)
const impactVisible = ref(false)
const chosen = ref(['', '工作稿'])
const choices = computed(() => [
  { ref: '工作稿', name: props.detail.skill.name, description: props.detail.skill.description, instructions: props.detail.instructions },
  ...props.detail.versions
])
const compared = computed(() => chosen.value.map(refId => choices.value.find(item => item.ref === refId) ?? choices.value[0]))

function compare(version: SkillVersion) {
  chosen.value = [version.ref, '工作稿']
}

watch(() => props.detail, detail => {
  const versions = detail.versions
  if (versions.length) {
    chosen.value = [versions[0].ref, detail.skill.state === 'PUBLISHED' && versions.length > 1 ? versions[1].ref : '工作稿']
  }
}, { immediate: true })

function showGrants(version: SkillVersion) {
  selected.value = version
  grantVisible.value = true
}

function showImpact(version: SkillVersion) {
  selected.value = version
  impactVisible.value = true
}
</script>

<style scoped lang="scss">
.version, .version > div {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  align-items: center;
}
.version {
  justify-content: space-between;
  padding: 12px 0;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.comparison {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(280px, 100%), 1fr));
  gap: 12px;
  margin-bottom: 12px;
  section { padding: 14px; border: 1px solid var(--el-border-color); border-radius: 6px; overflow-wrap: anywhere; }
  h4 { margin-top: 12px; }
  p { margin: 4px 0 10px; color: var(--el-text-color-regular); }
  section > div { white-space: pre-wrap; line-height: 1.7; }
  .changed { background: var(--el-color-warning-light-9); }
}
h3 { margin: 16px 0 10px; }
small { color: var(--el-text-color-secondary); }
</style>
