<template>
  <el-dialog v-model="visible" title="模板检查" width="min(680px, 94vw)" append-to-body destroy-on-close>
    <div class="check-panel">
      <section v-if="variables">
        <div class="check-heading">
          <h3>变量定义</h3>
          <el-tag :type="variableRows.length ? 'warning' : 'success'" effect="plain">
            {{ variableRows.length ? '待检查' : '通过' }}
          </el-tag>
        </div>
        <dl v-if="variableRows.length" class="check-list">
          <template v-for="row in variableRows" :key="row.label">
            <dt>{{ row.label }}</dt>
            <dd><code v-for="(key, index) in row.keys" :key="index">{{ key || '空标识' }}</code></dd>
          </template>
        </dl>
        <p v-if="autoFieldKeys.length" class="check-note">
          编辑器已用默认配置补齐 {{ autoFieldKeys.join('、') }}，可在右侧变量字段属性确认类型和必填设置。
        </p>
      </section>
      <section v-if="signing">
        <div class="check-heading">
          <h3>签署区</h3>
          <el-tag :type="signing.complete ? 'success' : 'warning'" effect="plain">
            {{ signing.complete ? '填写项齐全' : '待检查' }}
          </el-tag>
        </div>
        <p v-if="!signing.found" class="check-note">未识别到独立签署区。可以在文末添加双方的签字、盖章和日期栏。</p>
        <template v-else>
          <ul v-if="signing.parties.length" class="signer-list">
            <li v-for="party in signing.parties" :key="party.name">
              <strong>{{ party.name }}</strong>
              <el-tag v-for="field in signingFields" :key="field.key" size="small" effect="plain"
                :type="party.fields[field.key] ? 'success' : 'warning'">
                {{ field.label }}{{ party.fields[field.key] ? '已识别' : '未识别' }}
              </el-tag>
            </li>
          </ul>
          <p v-if="signing.parties.length < 2" class="check-note">尚未识别到两方签署栏，请核对签署方标题和对应填写项。</p>
        </template>
        <p class="check-note">按正文标签检查常见双边合同的填写项，特殊签署版式请人工核对。</p>
      </section>
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { inspectVariables, parseTemplateContent } from '../templateReview'
import type { TemplateReviewSnapshot } from '../templateReview'
import { inspectSigning } from '../templateSigning'
import type { SigningFields } from '../templateSigning'

defineOptions({ name: 'TemplateCheckDialog' })

const props = defineProps<{
  /** 打开弹窗当时的编辑器内容和变量定义。 */
  snapshot: TemplateReviewSnapshot
  /** 本次从芯片自动补齐的默认变量，用于提示用户复核属性。 */
  autoFieldKeys: string[]
}>()
const visible = defineModel<boolean>({ default: false })
const content = computed(() => visible.value ? parseTemplateContent(props.snapshot.contentHtml) : null)
const variables = computed(() => content.value ? inspectVariables(content.value, props.snapshot.fieldDefs) : null)
const signing = computed(() => content.value ? inspectSigning(content.value) : null)

const variableRows = computed(() => {
  const result = variables.value
  if (!result) return []
  return [
    { label: '正文引用缺少定义', keys: result.missing },
    { label: '正文未使用的定义', keys: result.unused },
    { label: '重复定义', keys: result.duplicates },
    { label: '变量标识无效', keys: result.invalid },
    { label: '未转换为变量芯片', keys: result.placeholders },
    { label: '缺少显示名称或下拉选项', keys: result.incomplete }
  ].filter(row => row.keys.length)
})

const signingFields: Array<{ key: keyof SigningFields; label: string }> = [
  { key: 'signature', label: '签字' },
  { key: 'seal', label: '盖章' },
  { key: 'date', label: '日期' }
]
</script>

<style scoped>
.check-panel {
  display: grid;
  gap: 20px;
}
.check-heading,
.signer-list li {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}
.check-heading h3 {
  margin: 0;
  color: var(--el-text-color-primary);
  font-size: 15px;
}
.check-list {
  display: grid;
  grid-template-columns: minmax(128px, max-content) 1fr;
  gap: 8px 12px;
}
.check-list dd {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0;
  overflow-wrap: anywhere;
}
.check-list code {
  padding: 0 6px;
  border-radius: 4px;
  background: var(--el-fill-color-light);
}
.signer-list {
  display: grid;
  gap: 8px;
  padding: 0;
  list-style: none;
}
.check-note {
  margin: 8px 0 0;
  color: var(--el-text-color-regular);
  line-height: 1.6;
}

@media (max-width: 540px) {
  .check-list {
    grid-template-columns: 1fr;
    gap: 4px;
  }
  .check-list dd {
    margin-bottom: 6px;
  }
}
</style>
