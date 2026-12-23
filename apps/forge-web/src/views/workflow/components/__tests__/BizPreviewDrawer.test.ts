import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { BizViewData } from '@/types/workflow'
import BizViewCard from '../BizViewCard.vue'

const api = vi.hoisted(() => ({ getBizPreview: vi.fn(), downloadBizAttachment: vi.fn() }))
vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: api }))
enableAutoUnmount(afterEach)
beforeEach(() => { vi.resetAllMocks() })
afterEach(() => { vi.restoreAllMocks() })

const fields = [{ label: '单据编号', value: '0007' }]
const pdf = { id: '9007199254740993', name: '归档.PDF', extension: 'PDF', size: 100 }
const image = { id: 2, name: '凭证.png', extension: null, size: 20 }
const documentBlob = () => new Blob(['%PDF-1.4'], { type: 'application/pdf' })

function render(data: Partial<BizViewData>) {
  return mount(BizViewCard, {
    props: { instanceId: '101', data: { available: true, ...data } },
    // 单测直接触发文件选择事件，隔离下拉浮层与抽屉在 happy-dom 中的嵌套传送。
    global: { plugins: [ElementPlus], stubs: { teleport: true, ElSelect: true } }
  })
}

async function open(data: Partial<BizViewData>) {
  const wrapper = render(data)
  await wrapper.get('.card-header button').trigger('click')
  await flushPromises()
  return wrapper
}

describe('工作流单据预览', () => {
  it('无附件的立项直接展示业务详情，保留金额和空值语义，不请求文件', async () => {
    const wrapper = await open({
      bizType: 'project', previewEnabled: false, attachments: [],
      fields: [{ label: '项目金额', value: '6666.00', format: 'CNY' }, { label: '备注', value: null }],
      detailSections: [{ title: '立项审批', fields: [{ label: '审批状态', value: '审批中' }] }]
    })
    expect(wrapper.get('.preview-detail').text()).toContain('立项审批')
    expect(wrapper.findAll('.preview-detail dd').map(el => el.text())).toEqual(['¥ 6,666.00', '-', '审批中'])
    expect(wrapper.find('.preview-tools').exists()).toBe(false)
    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(api.getBizPreview).not.toHaveBeenCalled()
    expect(api.downloadBizAttachment).not.toHaveBeenCalled()
  })

  it('无附件的合同优先展示详情，切到正文才加载 PDF，返回详情释放 URL', async () => {
    api.getBizPreview.mockResolvedValue(documentBlob())
    const revoke = vi.spyOn(URL, 'revokeObjectURL')
    const wrapper = await open({ bizType: 'contract', fields, previewEnabled: true })
    expect(wrapper.get('.preview-detail').text()).toContain('0007')
    expect(api.getBizPreview).not.toHaveBeenCalled()
    const [detail, document] = wrapper.findAll('.preview-tools button')
    await document.trigger('click')
    await flushPromises()
    expect(api.getBizPreview).toHaveBeenCalledOnce()
    const url = wrapper.get('iframe').element.src.split('#')[0]
    await detail.trigger('click')
    await flushPromises()
    expect(revoke).toHaveBeenCalledWith(url)
    expect(wrapper.find('iframe').exists()).toBe(false)
  })

  it('已有附件优先显示，选择其他附件后丢弃旧响应，切换实例关闭预览', async () => {
    let finish!: (blob: Blob) => void
    api.downloadBizAttachment.mockReturnValueOnce(new Promise<Blob>(resolve => { finish = resolve }))
      .mockResolvedValueOnce(new Blob(['image'], { type: 'image/png' }))
    const wrapper = await open({ fields, previewEnabled: true, attachments: [pdf, image] })
    expect(api.downloadBizAttachment).toHaveBeenCalledWith('101', pdf.id, expect.any(AbortSignal))
    const signal = api.downloadBizAttachment.mock.calls[0][2]
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('change', 1)
    await flushPromises()
    expect(signal.aborted).toBe(true)
    expect(api.downloadBizAttachment).toHaveBeenLastCalledWith('101', image.id, expect.any(AbortSignal))
    finish(documentBlob())
    await flushPromises()
    expect(wrapper.get('.preview-image').attributes('alt')).toBe('凭证.png')
    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(api.getBizPreview).not.toHaveBeenCalled()
    await wrapper.setProps({ instanceId: '102' })
    expect(wrapper.classes()).not.toContain('bizview-card--preview-open')
    expect(wrapper.find('.preview-image').exists()).toBe(false)
  })

  it('首个附件失效后可从详情直接切换到另一个附件', async () => {
    api.downloadBizAttachment.mockRejectedValueOnce(new Error('404')).mockResolvedValueOnce(documentBlob())
    const wrapper = await open({ fields, attachments: [image, pdf] })
    expect(wrapper.get('.preview-detail').text()).toContain('0007')
    wrapper.getComponent({ name: 'ElSelect' }).vm.$emit('change', 1)
    await flushPromises()
    expect(wrapper.get('iframe').attributes('title')).toBe(pdf.name)
    expect(api.downloadBizAttachment).toHaveBeenCalledTimes(2)
  })

  it.each(['请求出错', '类型不符', '空文件'])('%s 时回到只读详情，不嵌入错误内容', async reason => {
    if (reason === '请求出错') api.downloadBizAttachment.mockRejectedValueOnce(new Error('404'))
    else api.downloadBizAttachment.mockResolvedValueOnce(reason === '类型不符'
      ? new Blob(['<script>'], { type: 'text/html' }) : new Blob([], { type: 'application/pdf' }))
    const wrapper = await open({ fields, attachments: [pdf] })
    expect(wrapper.get('.preview-detail').text()).toContain('0007')
    expect(wrapper.get('.el-alert').text()).toContain('文件暂时无法预览')
    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(api.getBizPreview).not.toHaveBeenCalled()
  })

  it('未知模块的旧字段仍能预览，非预览附件只提供下载，空单据不显示入口', async () => {
    const attachment = { ...pdf, name: '清单.xlsx', extension: 'xlsx' }
    const wrapper = await open({ bizType: 'expense', fields, attachments: [attachment] })
    expect(wrapper.get('.preview-detail').text()).toContain('0007')
    expect(wrapper.get('.attachment-row').text()).toContain('下载')
    expect(api.downloadBizAttachment).not.toHaveBeenCalled()
    expect(render({ attachments: [attachment] }).find('.card-header button').exists()).toBe(false)
    expect(render({ available: false, fields }).find('.card-header button').exists()).toBe(false)
  })
})
