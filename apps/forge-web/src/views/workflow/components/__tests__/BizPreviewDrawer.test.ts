import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { createMemoryHistory, createRouter, RouterView } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { bizPreviewRoutes } from '@/router/bizPreview'
import type { BizViewData } from '@/types/workflow'
import ProjectDetail from '@/views/demo/project/components/ProjectDetail.vue'
import ProjectDetailDrawer from '@/views/demo/project/components/ProjectDetailDrawer.vue'
import BizViewCard from '../BizViewCard.vue'
import { buildBizPreview } from '../bizPreview'

const api = vi.hoisted(() => ({ getBizPreview: vi.fn(), downloadBizAttachment: vi.fn() }))
const project = vi.hoisted(() => ({ detail: vi.fn(), preview: vi.fn() }))
vi.mock('@/api/workflow/process-instance', () => ({ processInstanceApi: api }))
vi.mock('@/api/demo/project', () => ({ projectApi: project }))
enableAutoUnmount(afterEach)
beforeEach(() => { vi.resetAllMocks() })
afterEach(() => {
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

const fields = [{ label: '摘要字段', value: '不应重复显示' }]
const projectView = {
  available: true, bizType: 'project', bizId: '42', previewUrl: '/demo/project/preview/42/101', fields
}
const record = {
  id: '42', processInstanceId: '101', projectName: '园区立项', totalAmount: 1234.56,
  bidderCount: 0, remark: '包含业务详情', cancelable: true, approveStatus: 'APPROVING'
}
const pdf = { id: '9007199254740993', name: '归档.PDF', extension: 'pdf', size: 100 }
const other = { id: 2, name: '其他.pdf', extension: 'pdf', size: 20 }
const contractView = {
  available: true, bizType: 'contract', bizId: '12', fields, attachments: [other, pdf],
  previewEnabled: true, previewContentType: 'application/pdf', previewUrl: `/workflow/instance/101/biz-attachment/${pdf.id}`
}
const documentBlob = () => new Blob(['%PDF-1.4'], { type: 'application/pdf' })
const stubs = { teleport: true, DictValue: true }

async function open(data: BizViewData, stubTeleport = true) {
  const wrapper = mount(BizViewCard, {
    props: { instanceId: '101', data },
    global: { plugins: [ElementPlus], stubs: { ...stubs, teleport: stubTeleport } }
  })
  await wrapper.get('.card-header button').trigger('click')
  await vi.dynamicImportSettled()
  await flushPromises()
  return wrapper
}

describe('工作流单据预览', () => {
  it.each([projectView, contractView])('手机端 $bizType 全屏预览，跨过 768px 断点恢复分屏且不重新请求', async data => {
    vi.stubGlobal('innerWidth', 390)
    project.preview.mockResolvedValue(record)
    api.downloadBizAttachment.mockResolvedValue(documentBlob())
    // 在真实 Teleport 下验证布局变化。happy-dom 的 iframe 无法加载 Blob URL，替换为本地空白页。
    vi.spyOn(URL, 'createObjectURL').mockReturnValue('about:blank')
    const wrapper = await open(data, false)
    const drawer = wrapper.getComponent({ name: 'ElDrawer' })
    expect(drawer.props()).toMatchObject({ size: '100%', modalPenetrable: false, lockScroll: true })
    expect(wrapper.classes()).not.toContain('bizview-card--preview-open')

    vi.stubGlobal('innerWidth', 768)
    window.dispatchEvent(new Event('resize'))
    await vi.waitFor(() => expect(drawer.props()).toMatchObject({ size: '50%', modal: false, modalPenetrable: true }))
    expect(wrapper.classes()).toContain('bizview-card--preview-open')

    vi.stubGlobal('innerWidth', 767)
    window.dispatchEvent(new Event('resize'))
    await vi.waitFor(() => expect(drawer.props('size')).toBe('100%'))
    expect(wrapper.classes()).not.toContain('bizview-card--preview-open')
    expect(data.bizType === 'project' ? project.preview : api.downloadBizAttachment).toHaveBeenCalledOnce()
  })

  it('立项即使带附件也直接打开业务详情组件，独立于摘要且没有操作区', async () => {
    project.preview.mockResolvedValue(record)
    const wrapper = await open({ ...projectView, attachments: [pdf] })
    const detail = wrapper.getComponent(ProjectDetail)
    expect(detail.props()).toMatchObject({ preview: true, bizId: '42', instanceId: '101' })
    expect(project.preview).toHaveBeenCalledWith('42', '101', expect.any(AbortSignal))
    expect(project.detail).not.toHaveBeenCalled()
    expect(detail.text()).toContain('园区立项')
    expect(detail.text()).toContain('¥ 1,234.56')
    expect(detail.text()).toContain('参标单位数0')
    expect(detail.text()).not.toContain('不应重复显示')
    expect(detail.find('button, input, textarea, a, iframe').exists()).toBe(false)
    expect(api.downloadBizAttachment).not.toHaveBeenCalled()
    expect(api.getBizPreview).not.toHaveBeenCalled()
  })

  it('业务列表使用同一个详情组件和原有的业务详情接口', async () => {
    project.detail.mockResolvedValue(record)
    const wrapper = mount(ProjectDetailDrawer, {
      props: { modelValue: true, projectId: '42' }, global: { plugins: [ElementPlus], stubs }
    })
    await flushPromises()
    expect(wrapper.getComponent(ProjectDetail).text()).toContain('园区立项')
    expect(project.detail).toHaveBeenCalledWith('42', expect.any(AbortSignal))
    expect(project.preview).not.toHaveBeenCalled()
  })

  it('可直接打开预览链接，查询参数不能覆盖只读模式和绑定单据', async () => {
    const router = createRouter({ history: createMemoryHistory(), routes: bizPreviewRoutes })
    project.preview.mockResolvedValue(record)
    await router.push(projectView.previewUrl + '?preview=false&bizId=99')
    const wrapper = mount(RouterView, { global: { plugins: [ElementPlus, router], stubs } })
    await flushPromises()
    expect(wrapper.getComponent(ProjectDetail).props()).toMatchObject({ preview: true, bizId: '42', instanceId: '101' })
    expect(project.preview).toHaveBeenCalledWith('42', '101', expect.any(AbortSignal))
    expect(project.detail).not.toHaveBeenCalled()
  })

  it('立项读取失败或绑定不符时只提示重试，不借用管理接口或摘要', async () => {
    project.preview.mockRejectedValueOnce(new Error('403')).mockResolvedValueOnce({ ...record, processInstanceId: '102' })
    const wrapper = await open(projectView)
    const detail = wrapper.getComponent(ProjectDetail)
    expect(detail.text()).toContain('重试')
    await detail.get('button').trigger('click')
    await flushPromises()
    expect(detail.text()).not.toContain('园区立项')
    expect(detail.text()).not.toContain('不应重复显示')
    expect(project.preview).toHaveBeenCalledTimes(2)
    expect(project.detail).not.toHaveBeenCalled()
  })

  it('换单后取消旧业务详情请求，不展示迟到内容', async () => {
    let finish!: (value: typeof record) => void
    project.preview.mockReturnValue(new Promise(resolve => { finish = resolve }))
    const wrapper = await open(projectView)
    const signal = project.preview.mock.calls[0][2]
    await wrapper.setProps({ instanceId: '102' })
    expect(signal.aborted).toBe(true)
    finish(record)
    await flushPromises()
    expect(wrapper.findComponent(ProjectDetail).exists()).toBe(false)
    expect(wrapper.classes()).not.toContain('bizview-card--preview-open')
  })

  it('合同只展示指定的归档 PDF，忽略其他附件及摘要，关闭后释放文件', async () => {
    api.downloadBizAttachment.mockResolvedValue(documentBlob())
    const revoke = vi.spyOn(URL, 'revokeObjectURL')
    const wrapper = await open(contractView)
    expect(api.downloadBizAttachment).toHaveBeenCalledWith('101', pdf.id, expect.any(AbortSignal))
    expect(api.getBizPreview).not.toHaveBeenCalled()
    const body = wrapper.get('.preview-body')
    expect(body.find('button, .el-select, .el-descriptions').exists()).toBe(false)
    const url = body.get('iframe').element.src.split('#')[0]
    wrapper.getComponent({ name: 'ElDrawer' }).vm.$emit('update:modelValue', false)
    await flushPromises()
    expect(revoke).toHaveBeenCalledWith(url)
  })

  it('未归档合同只加载实时 PDF，换单时取消未完成的请求', async () => {
    let finish!: (file: Blob) => void
    api.getBizPreview.mockReturnValue(new Promise(resolve => { finish = resolve }))
    const wrapper = await open({ ...contractView, previewUrl: '/workflow/instance/101/biz-preview' })
    expect(api.downloadBizAttachment).not.toHaveBeenCalled()
    expect(api.getBizPreview).toHaveBeenCalledWith('101', expect.any(AbortSignal))
    await wrapper.setProps({ instanceId: '102' })
    expect(api.getBizPreview.mock.calls[0][1].aborted).toBe(true)
    finish(documentBlob())
    await flushPromises()
    expect(wrapper.find('iframe').exists()).toBe(false)
  })

  it.each(['请求出错', '类型不符', '空文件'])('%s 时不显示其他合同内容，仅重试指定 PDF', async reason => {
    if (reason === '请求出错') api.downloadBizAttachment.mockRejectedValueOnce(new Error('404'))
    else api.downloadBizAttachment.mockResolvedValueOnce(reason === '类型不符'
      ? new Blob(['<script>'], { type: 'text/html' }) : new Blob([], { type: 'application/pdf' }))
    const wrapper = await open(contractView)
    const body = wrapper.get('.preview-body')
    expect(body.find('iframe').exists()).toBe(false)
    expect(body.text()).not.toContain('不应重复显示')
    api.downloadBizAttachment.mockResolvedValueOnce(documentBlob())
    await body.get('button').trigger('click')
    await flushPromises()
    expect(body.find('iframe').exists()).toBe(true)
    expect(api.getBizPreview).not.toHaveBeenCalled()
  })

  it('不加载外站、未登记页面、错误单据、错误实例或未授权的文件', () => {
    for (const previewUrl of ['https://example.org', '//example.org', 'javascript:alert(1)', '/demo/project',
      '/demo/project/preview/41/101', '/demo/project/preview/42/102', '/demo/project/preview/42/101?edit=true',
      '/workflow/instance/102/biz-preview', '/workflow/instance/101/biz-attachment/7']) {
      expect(buildBizPreview({ ...projectView, previewUrl, previewEnabled: true }, '101')).toBeUndefined()
    }
    expect(buildBizPreview({ ...projectView, bizType: 'another' }, '101')).toBeUndefined()
    expect(buildBizPreview({ ...projectView, available: false }, '101')).toBeUndefined()
    expect(buildBizPreview({ available: true, fields, attachments: [pdf] }, '101')).toBeUndefined()
  })
})
