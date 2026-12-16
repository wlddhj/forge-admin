<template>
  <div class="trial-answer">
    <div v-if="preview" class="format-bar">
      <span>{{ preview.format }}</span>
      <el-button link type="primary" size="small" @click="raw = !raw">
        {{ raw ? '格式化显示' : '查看原文' }}
      </el-button>
    </div>
    <div v-if="preview && !raw" class="formatted"><Content /></div>
    <pre v-else class="original">{{ output }}</pre>
  </div>
</template>

<script setup lang="ts">
import { computed, h, ref, watch, type VNodeChild } from 'vue'
import { Marked, type MarkedToken, type Token, type Tokens } from 'marked'

/** 展示当前试跑返回的原始文本，仅在浏览器内排版。切换原文或预览不会再次调用模型。 */
const props = defineProps<{ output: string }>()
const raw = ref(false)
watch(() => props.output, () => { raw.value = false })

// 仅使用独立的 Markdown 分词器，避免共享聊天页的 HTML 渲染选项。
const markdown = new Marked({ breaks: true, gfm: true })

/** 只校验 JSON 语法，按原始字面量排版，保留长整型 ID、金额精度、转义和重复字段。 */
function jsonBlock(text: string) {
  try {
    JSON.parse(text)
  } catch {
    // 试跑可能截断回答，不能补齐缺失字段或伪造闭合符号。
    return null
  }
  const parts = text.match(/"(?:\\.|[^"\\])*"|[^\s"[\]{},:]+|\S/g) ?? []
  const children: VNodeChild[] = []
  let depth = 0
  const newLine = () => '\n' + '  '.repeat(Math.min(depth, 16))
  parts.forEach((part, index) => {
    const next = parts[index + 1]
    if (part === '{' || part === '[') {
      depth++
      children.push(part, next === '}' || next === ']' ? '' : newLine())
    } else if (part === '}' || part === ']') {
      depth--
      const previous = parts[index - 1]
      children.push(previous === '{' || previous === '[' ? '' : newLine(), part)
    } else if (part === ',') {
      children.push(',', newLine())
    } else if (part === ':') {
      children.push(': ')
    } else {
      const kind = next === ':' ? 'key' : part.startsWith('"') ? 'string' : 'literal'
      children.push(h('span', { class: kind }, part))
    }
  })
  return h('pre', h('code', { class: 'language-json' }, children))
}

function codeBlock(token: Tokens.Code) {
  const language = token.lang?.trim().toLowerCase().split(/\s+/)[0]
  const json = !language || language === 'json' ? jsonBlock(token.text) : null
  return {
    format: json || language === 'json' ? 'JSON' : 'Markdown',
    content: json ?? h('pre', h('code', token.text))
  }
}

/** 只生成固定的排版元素。链接、图片、HTML 及未支持的标记保留为文本，模型内容不会成为 DOM 属性。 */
function renderTokens(tokens: Token[]): VNodeChild[] {
  return (tokens as MarkedToken[]).map(token => {
    switch (token.type) {
      case 'space': return null
      case 'br': case 'hr': return h(token.type)
      case 'heading': return h('h' + Math.min(6, token.depth + 3), renderTokens(token.tokens))
      case 'paragraph': return h('p', renderTokens(token.tokens))
      case 'blockquote': case 'strong': case 'em': case 'del':
        return h(token.type, renderTokens(token.tokens))
      case 'codespan': return h('code', token.text)
      case 'code': return codeBlock(token).content
      case 'list': return h(token.ordered ? 'ol' : 'ul', token.ordered ? { start: token.start } : {},
        token.items.map(item => h('li', renderTokens(item.tokens))))
      case 'table': {
        const row = (cells: Tokens.TableCell[]) => h('tr', cells.map(cell =>
          h(cell.header ? 'th' : 'td', renderTokens(cell.tokens))))
        return h('div', { class: 'table-wrap' }, h('table', [
          h('thead', row(token.header)), h('tbody', token.rows.map(row))
        ]))
      }
      case 'text': return token.tokens ? renderTokens(token.tokens) : token.text
      case 'escape': return token.text
      default: return token.raw
    }
  })
}

const preview = computed(() => {
  const text = props.output.trim()
  if (text.startsWith('{') || text.startsWith('[')) {
    const json = jsonBlock(text)
    if (json) return { format: 'JSON', content: json }
    // 疑似中断的 JSON 留在原文视图，避免把字符串中的星号、下划线误当作 Markdown。
    if (text.startsWith('{') || /^\[\s*["[{]/.test(text)) return null
  }
  const tokens = markdown.lexer(text) as MarkedToken[]
  const first = tokens[0]
  if (tokens.length === 1 && first.type === 'code') return codeBlock(first)
  // 普通文本沿用原排版，不显示无意义的切换按钮。
  if (tokens.every(token => token.type === 'space' || token.type === 'html'
    || token.type === 'paragraph' && token.tokens?.every(t => ['text', 'html', 'br'].includes(t.type)))) return null
  return { format: 'Markdown', content: renderTokens(tokens) }
})
const Content = () => preview.value?.content
</script>

<style scoped>
.trial-answer { margin: 14px 0; color: var(--el-text-color-primary); line-height: 1.75; overflow-wrap: anywhere; }
.format-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
  color: var(--preview-muted);
  font-size: 12px;
  font-weight: 500;
}
.original { font: inherit; white-space: pre-wrap; }
.formatted :deep(pre), .format-bar + .original {
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  padding: 12px 14px;
  background: var(--el-fill-color-lighter);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  font: 13px/1.7 ui-monospace, SFMono-Regular, Consolas, monospace;
}
.formatted :deep(pre code) { font: inherit; }
.formatted :deep(.key) { color: #235ead; }
.formatted :deep(.string) { color: #127353; }
.formatted :deep(.literal) { color: #9b4c00; }
html.dark .formatted :deep(.key) { color: #8bbfff; }
html.dark .formatted :deep(.string) { color: #89d8b2; }
html.dark .formatted :deep(.literal) { color: #ffc481; }
.formatted :deep(> * + *) { margin-top: 10px; }
.formatted :deep(:is(h4, h5, h6)) { font-size: 15px; font-weight: 600; }
.formatted :deep(:is(ol, ul)) { padding-left: 1.5em; }
.formatted :deep(blockquote) { padding-left: 10px; border-left: 3px solid var(--el-color-primary); }
.formatted :deep(:not(pre) > code) { background: var(--el-fill-color); padding: 2px 4px; border-radius: 4px; }
.formatted :deep(.table-wrap) { overflow-x: auto; }
.formatted :deep(table) { border-collapse: collapse; width: 100%; }
.formatted :deep(:is(th, td)) { padding: 6px 10px; text-align: left; border: 1px solid var(--el-border-color); }
.formatted :deep(th) { background: var(--el-fill-color-light); }
</style>
