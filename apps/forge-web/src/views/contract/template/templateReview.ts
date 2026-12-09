import type { FieldDef } from '@/types/contract'
import { isValidFieldKey } from './extensions/variable'

/** 编辑器的只读快照，与保存版本使用同一份正文和变量定义。 */
export interface TemplateReviewSnapshot {
  contentHtml: string
  fieldDefs: FieldDef[]
}

/** 保留文档顺序的正文块，section 是所在标题，空值表示标题前的正文。 */
interface ClauseBlock {
  kind: 'heading' | 'text' | 'row'
  section: string
  text: string
}

/** 有 before/after 时分别表示旧版和新版，缺省的一侧表示新增或删除。 */
export interface ClauseChange {
  section: string
  before?: string
  after?: string
}

/** 变量属性的版本差异。显示名称、类型、必填及选项顺序均参与比较。 */
export interface FieldChange {
  key: string
  before?: FieldDef
  after?: FieldDef
}

/** 当前稿的变量问题。原始占位符指尚未转换为变量芯片的 {{key}}。 */
export interface VariableIssues {
  missing: string[]
  unused: string[]
  duplicates: string[]
  invalid: string[]
  placeholders: string[]
  incomplete: string[]
}

const BLOCKS = 'h1,h2,h3,h4,h5,h6,p,li,blockquote,pre,tr,div'
const HIDDEN = 'script,style,template,noscript'
const MAX_ALIGNMENT_CELLS = 1_000_000

/** 在惰性模板中解析正文，检查过程不渲染历史 HTML 或加载其中的资源。 */
export function parseTemplateContent(html: string): DocumentFragment {
  const template = document.createElement('template')
  template.innerHTML = html
  template.content.querySelectorAll(HIDDEN).forEach(node => node.remove())
  return template.content
}

/** 提取文本，保留换行。用于比较时，按变量标识比较芯片，显示名称由变量差异展示。 */
export function readTemplateText(node: Node, useFieldKeys = false): string {
  if (node.nodeType === Node.TEXT_NODE) return node.textContent ?? ''
  if (node.nodeType === Node.ELEMENT_NODE) {
    const el = node as Element
    if (el.tagName === 'BR') return '\n'
    const field = el.getAttribute('data-field')?.trim()
    if (useFieldKeys && field) return '{{' + field + '}}'
    const text = Array.from(node.childNodes, child => readTemplateText(child, useFieldKeys)).join('')
    return el.matches(BLOCKS) ? text + '\n' : text
  }
  return Array.from(node.childNodes, child => readTemplateText(child, useFieldKeys)).join('')
}

function normalize(text: string): string {
  return text.replace(/[\u200b\ufeff]/g, '').replace(/[^\S\n]+/g, ' ')
    .split('\n').map(line => line.trim()).filter(Boolean).join('\n')
}

function clauseBlocks(html: string): ClauseBlock[] {
  const root = parseTemplateContent(html)
  const blocks: ClauseBlock[] = []
  let section = ''
  const append = (kind: ClauseBlock['kind'], content: string) => {
    const text = normalize(content)
    if (!text) return
    if (kind === 'heading') section = text
    blocks.push({ kind, section, text })
  }

  // 容器内的直接文字和子块按原顺序采集，表格行作为一个对比单位。
  const visit = (parent: ParentNode) => {
    let inline = ''
    for (const node of parent.childNodes) {
      const el = node instanceof Element ? node : null
      if (!el || !el.matches(`${BLOCKS},ul,ol,table,tbody,thead,tfoot`)) {
        inline += readTemplateText(node, true)
        continue
      }
      append('text', inline)
      inline = ''
      if (el.matches('h1,h2,h3,h4,h5,h6')) {
        append('heading', readTemplateText(el, true))
      } else if (el instanceof HTMLTableRowElement) {
        append('row', Array.from(el.cells, cell => normalize(readTemplateText(cell, true))).join(' ｜ '))
      } else {
        visit(el)
      }
    }
    append('text', inline)
  }
  visit(root)
  return blocks
}

type Match = [before: number, after: number]

function orderedMatches(before: string[], after: string[]): Match[] {
  // 普通编辑用最长公共子序列对齐，大文档按相同块的出现顺序匹配以限制内存。
  if ((before.length + 1) * (after.length + 1) > MAX_ALIGNMENT_CELLS) {
    const afterIndex = new Map<string, { positions: number[]; cursor: number }>()
    after.forEach((key, index) => {
      const entries = afterIndex.get(key)
      if (entries) entries.positions.push(index)
      else afterIndex.set(key, { positions: [index], cursor: 0 })
    })
    let last = -1
    return before.flatMap((key, index): Match[] => {
      const entries = afterIndex.get(key)
      if (!entries) return []
      while (entries.cursor < entries.positions.length && entries.positions[entries.cursor]! <= last) entries.cursor++
      const next = entries.positions[entries.cursor++]
      if (next === undefined) return []
      last = next
      return [[index, next]]
    })
  }
  const width = after.length + 1
  const lengths = new Uint16Array((before.length + 1) * width)
  for (let i = before.length - 1; i >= 0; i--) {
    for (let j = after.length - 1; j >= 0; j--) {
      const index = i * width + j
      lengths[index] = before[i] === after[j] ? lengths[index + width + 1]! + 1
        : Math.max(lengths[index + width]!, lengths[index + 1]!)
    }
  }
  const matches: Match[] = []
  let i = 0
  let j = 0
  while (i < before.length && j < after.length) {
    if (before[i] === after[j]) {
      matches.push([i++, j++])
    } else if (lengths[(i + 1) * width + j]! >= lengths[i * width + j + 1]!) {
      i++
    } else {
      j++
    }
  }
  return matches
}

/** 对齐相同段落后展示条款的新增、删除和修改。比较文字及变量引用，忽略字体和颜色。 */
export function compareClauses(beforeHtml: string, afterHtml: string): ClauseChange[] {
  const before = clauseBlocks(beforeHtml)
  const after = clauseBlocks(afterHtml)
  const key = (block: ClauseBlock) => `${block.kind}\0${block.text}`
  const matches = orderedMatches(before.map(key), after.map(key))
  const changes: ClauseChange[] = []
  let startBefore = 0
  let startAfter = 0
  for (const [endBefore, endAfter] of [...matches, [before.length, after.length] as Match]) {
    const removed = before.slice(startBefore, endBefore)
    const added = after.slice(startAfter, endAfter)
    const paired = Math.min(removed.length, added.length)
    for (let index = 0; index < paired; index++) {
      const a = removed[index]!
      const b = added[index]!
      if (key(a) === key(b)) continue
      if (a.kind === b.kind) {
        changes.push({ section: b.section || a.section, before: a.text, after: b.text })
      } else {
        changes.push({ section: a.section, before: a.text }, { section: b.section, after: b.text })
      }
    }
    removed.slice(paired).forEach(block => changes.push({ section: block.section, before: block.text }))
    added.slice(paired).forEach(block => changes.push({ section: block.section, after: block.text }))
    startBefore = endBefore + 1
    startAfter = endAfter + 1
  }
  return changes
}

/** 切出相同前后文和改动文字，用于在两个版本中突出实质变化。 */
export function changedText(before = '', after = '') {
  const a = Array.from(before)
  const b = Array.from(after)
  const length = Math.min(a.length, b.length)
  let prefix = 0
  let suffix = 0
  while (prefix < length && a[prefix] === b[prefix]) prefix++
  while (prefix + suffix < length && a[a.length - suffix - 1] === b[b.length - suffix - 1]) suffix++
  return {
    prefix: a.slice(0, prefix).join(''),
    before: a.slice(prefix, a.length - suffix).join(''),
    after: b.slice(prefix, b.length - suffix).join(''),
    suffix: a.slice(a.length - suffix).join('')
  }
}

/** 按稳定的变量标识比较两份定义。空选项与未配置选项等价。 */
export function compareFieldDefs(before: FieldDef[], after: FieldDef[]): FieldChange[] {
  const old = new Map(before.map(field => [field.key, field]))
  const current = new Map(after.map(field => [field.key, field]))
  const value = (field: FieldDef | undefined) => field
    ? JSON.stringify([field.label, field.type, !!field.required, field.options ?? []]) : undefined
  return Array.from(new Set([...old.keys(), ...current.keys()])).flatMap(key => {
    const a = old.get(key)
    const b = current.get(key)
    return value(a) === value(b) ? [] : [{ key, before: a, after: b }]
  })
}

/** 对照正文芯片与字段面板检查遗漏、重复、空配置和未转换的占位符。 */
export function inspectVariables(root: DocumentFragment, defs: FieldDef[]): VariableIssues {
  const keys = new Set(Array.from(root.querySelectorAll('[data-field]'), chip => chip.getAttribute('data-field')!.trim()))
  const defined = new Set(defs.map(field => field.key))
  const text = root.cloneNode(true) as DocumentFragment
  text.querySelectorAll('[data-field]').forEach(chip => chip.remove())
  const placeholders = Array.from(readTemplateText(text).matchAll(/\{\{([^{}\n]+)\}\}/g), match => match[1]!.trim()).filter(Boolean)
  const duplicates = new Set<string>()
  const seen = new Set<string>()
  defs.forEach(field => {
    if (seen.has(field.key)) duplicates.add(field.key)
    seen.add(field.key)
  })
  return {
    missing: [...keys].filter(key => key && !defined.has(key)),
    unused: [...defined].filter(key => key && !keys.has(key)),
    duplicates: [...duplicates],
    invalid: [...new Set([...keys, ...defined])].filter(key => !isValidFieldKey(key)),
    placeholders: [...new Set(placeholders)],
    incomplete: [...new Set(defs.filter(field => !field.label.trim()
      || (field.type === 'select' && !field.options?.some(option => option.trim()))).map(field => field.key))]
  }
}
