import { readTemplateText } from './templateReview'

/** 从签署栏标签和日期占位符中识别出的填写项。 */
export interface SigningFields {
  signature: boolean
  seal: boolean
  date: boolean
}

/** 常见双边合同的签署区检查，按实际识别出的签署方分别报告。 */
export interface SigningCheck {
  found: boolean
  parties: Array<{ name: string; fields: SigningFields }>
  complete: boolean
}

const PARTY = /^(甲方|乙方|丙方|丁方|买方|卖方|采购方|供货方|供应商|委托方|受托方|出租方|承租方|发包方|承包方|转让方|受让方|借款方|出借方)(?=$|[\s:：（(]|签|盖)/
const HEADING = /^(?:第\s*[\d一二三四五六七八九十]+\s*[章节条]\s*[、.：:]?\s*)?(?:合同)?(?:签署(?:区|栏)?|签约(?:区|栏)?|签字(?:或)?盖章(?:区|栏)?|签章(?:区|栏)?)[：:]?$/
const SIGNING_LABEL = /^(?:(?:法定代表人|授权代表|委托代理人|代表人)(?:或授权代表)?\s*[（(]?\s*)?(签字(?:或盖章)?|签名|签署|签章|盖章(?:处)?|公章)(?=$|[\s）):：_＿（(／/])/
const DATE_LABEL = /^(?:(?:签署|签订|签约|签章)?日期\s*[:：]|[_＿\s]+年[_＿\s]+月[_＿\s]+日)/
const TEXT_BLOCK = 'h1,h2,h3,h4,h5,h6,p,li,pre,blockquote'
const emptyFields = (): SigningFields => ({ signature: false, seal: false, date: false })
const lines = (text: string) => text.split('\n').map(value => value.trim()).filter(Boolean)

function lineLabel(line: string, party?: string) {
  return (party ? line.slice(party.length) : line).replace(/^[\s（(:：]+/, '')
}

/** 识别独立的签署栏、并排表格和逐方书写的签署字段。正文中的签署约定不计为填写区。 */
export function inspectSigning(root: DocumentFragment): SigningCheck {
  const parties = new Map<string, SigningFields>()
  const declared = new Set<string>()
  const unassigned = emptyFields()
  let hasHeading = false
  let section = false
  let currentParty: string | undefined

  const merge = (party: string | undefined, fields: SigningFields) => {
    if (party && !parties.has(party)) parties.set(party, emptyFields())
    const target = party ? parties.get(party)! : unassigned
    target.signature ||= fields.signature
    target.seal ||= fields.seal
    target.date ||= fields.date
  }

  const scanLines = (text: string, initialParty: string | undefined, inSigningSection: boolean): string | undefined => {
    let party = initialParty
    for (const line of lines(text)) {
      const mentioned = PARTY.exec(line)?.[1]
      party = mentioned ?? party
      const label = lineLabel(line, mentioned)
      const match = SIGNING_LABEL.exec(label)
      const partyCaption = mentioned && /^(?:\s*[（(][^）)]*[）)])?\s*[:：]?\s*$/.test(line.slice(mentioned.length))
      const recognized = party ? parties.get(party) : unassigned
      const dateInSigningArea = inSigningSection || label.startsWith('签') || recognized?.signature || recognized?.seal
      if (match && (party || inSigningSection || /[:：_＿]/.test(label))) {
        // “签字（盖章）”和“签章”可同时提供两个标识，独立一栏也可分别命中。
        const field = label.split(/[:：]/, 1)[0] ?? ''
        merge(party, {
          signature: /签字|签名|签署|签章/.test(field),
          seal: /盖章|公章|签章/.test(field),
          date: false
        })
      } else if (DATE_LABEL.test(label) && dateInSigningArea) {
        merge(party, { ...emptyFields(), date: true })
      } else if (partyCaption && inSigningSection) {
        declared.add(mentioned)
        merge(party, emptyFields())
      }
    }
    return party
  }

  // 表格里的“甲方/乙方”表头绑定后续同列；整行合并的日期可以作为共用日期。
  const scanTable = (table: HTMLTableElement) => {
    const columns: Array<string | undefined> = []
    const rows = Array.from(table.rows)
    const hasSigningFields = rows.some(row => Array.from(row.cells).some(cell =>
      lines(readTemplateText(cell)).some(line => SIGNING_LABEL.test(lineLabel(line, PARTY.exec(line)?.[1])))))
    if (!section && !hasSigningFields) return
    const width = rows.reduce((max, row) =>
      Math.max(max, Array.from(row.cells).reduce((sum, cell) => sum + cell.colSpan, 0)), 0)
    for (const row of rows) {
      let column = 0
      for (const cell of row.cells) {
        const text = readTemplateText(cell).trim()
        const sharedCell = width > 1 && cell.colSpan >= width
        const party = scanLines(text, sharedCell ? undefined : columns[column], true)
        if (party && !sharedCell) {
          for (let offset = 0; offset < cell.colSpan; offset++) columns[column + offset] = party
        }
        column += cell.colSpan
      }
    }
    currentParty = undefined
  }

  const visit = (container: ParentNode) => {
    for (const child of container.children) {
      if (child instanceof HTMLTableElement) {
        scanTable(child)
      } else if (child.matches(TEXT_BLOCK)) {
        const text = readTemplateText(child).trim()
        if (HEADING.test(text)) {
          hasHeading = true
          section = true
          currentParty = undefined
        } else {
          if (child.matches('h1,h2,h3,h4,h5,h6') && !PARTY.test(text)) {
            section = false
            currentParty = undefined
          }
          currentParty = scanLines(text, currentParty, section)
        }
      } else {
        visit(child)
      }
    }
  }
  visit(root)

  const found = hasHeading || unassigned.signature || unassigned.seal
    || Array.from(parties.values()).some(fields => fields.signature || fields.seal)
  const signers = Array.from(parties, ([name, fields]) => ({
    name, fields: { ...fields, date: fields.date || unassigned.date }
  })).filter(({ name, fields }) => found && (fields.signature || fields.seal || declared.has(name)))
  const complete = signers.length >= 2 && signers.every(({ fields }) => fields.signature && fields.seal && fields.date)
  return { found, parties: signers, complete }
}
