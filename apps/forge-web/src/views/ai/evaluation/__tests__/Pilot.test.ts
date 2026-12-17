import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { ref } from 'vue'
import { afterEach, expect, it, vi } from 'vitest'
import type { Batch, Report } from '@/api/ai/evaluation'
import ReportDrawer from '../components/ReportDrawer.vue'

const api = vi.hoisted(() => ({ report: vi.fn(), pilot: vi.fn() }))
const permissions = new Set(['ai:evaluation:publish', 'ai:agent:query', 'ai:agent:config'])
vi.mock('@/api/ai/evaluation', () => ({ evaluationApi: api }))
vi.mock('@/directives/permission', () => ({ hasPermission: (key: string) => permissions.has(key) }))
vi.mock('@/composables/useTenantConfig', () => ({ useTenantConfig: () => ({ enabled: ref(true) }) }))
vi.mock('@/composables/useResponsive', () => ({ useResponsive: () => ({ isMobile: ref(false) }) }))
vi.mock('@/utils/adminIdentity', () => ({ isPlatformAdmin: () => true }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ tenantId: 7, userInfo: {} }) }))

afterEach(() => {
  vi.resetAllMocks()
  permissions.delete('ai:evaluation:release')
})

/** 聚合数据不含运行正文。耗时和用量沿用后端 long 的字符串序列化。 */
function report(state: Batch['pilotState'], success = 2): Report {
  const arm = { model: { name: '文本模型', id: '7', fingerprint: 'm' }, skills: [], fingerprint: 'arm' }
  const metrics = {
    total: 1, judged: 1, pendingReview: 0, reviewed: 1, rejected: 0, failed: 0,
    structured: 1, passed: 1, tokens: '80', usageCount: 1
  }
  return {
    batch: {
      id: '13', state: 'SUCCEEDED', factor: 'CONFIG', agentId: '6', pilotState: state, setId: '4', name: '巡检',
      revision: 1, sampleCount: 1, taskId: '52', completed: 1, createdAt: 1788700000000, scenario: 'WORKFLOW', scenarioName: '流程巡检'
    },
    plan: {
      start: { choice: { factor: 'CONFIG', guidance: '先说明统计口径' } },
      agentName: '流程巡检', fingerprint: 'version', base: arm, candidate: arm, revision: '1', setHash: 'set'
    },
    rollout: {
      stats: {
        total: success + 3, succeeded: success, failed: 1, invalid: 0, cancelled: 0, running: 1, waiting: 1,
        calls: 6, timed: 4, durationMs: '1200', tokensIn: '80', tokensOut: '30', missingUsage: 1
      },
      releaseBlockers: success ? [] : ['至少需要一次成功的真实试点运行'],
      releaseTime: state === 'RELEASED' ? 1788800000000 : undefined,
      releaseNote: state === 'RELEASED' ? '已核对结果' : undefined
    },
    dataset: {
      samples: [], name: '巡检', scenario: 'WORKFLOW',
      limits: { minStructure: 80, minBusiness: 80, maxRejected: 0, maxTokens: 1000 }
    },
    base: metrics, candidate: metrics, trend: [], items: [], blockers: []
  }
}

async function drawer(value: Report) {
  api.report.mockResolvedValue(value)
  const dialog = { template: '<div><slot /><slot name="footer" /></div>' }
  const wrapper = mount(ReportDrawer, {
    props: { id: '13', modelValue: true },
    global: {
      plugins: [ElementPlus],
      stubs: { ElDrawer: dialog, ElDialog: dialog, DictValue: true, ReportMetrics: true }
    }
  })
  await flushPromises()
  return wrapper
}

it('试点权限不自动包含正式发布，排除未结束运行和无计时调用', async () => {
  const view = await drawer(report('ACTIVE'))
  expect(view.text()).toContain('66.7%')
  expect(view.text()).toContain('300 ms')
  expect(view.text()).toContain('估算费用未知')
  expect(view.text()).toContain('回退试点')
  expect(view.findAll('button').some(b => b.text() === '正式发布')).toBe(false)
  view.unmount()
})

it('没有成功运行时显示原因，禁止正式发布但仍可回退', async () => {
  permissions.add('ai:evaluation:release')
  const view = await drawer(report('ACTIVE', 0))
  expect(view.text()).toContain('至少需要一次成功的真实试点运行')
  expect(view.findAll('button').find(b => b.text() === '正式发布')!.attributes('disabled')).toBeDefined()
  expect(view.findAll('button').find(b => b.text() === '回退试点')!.attributes('disabled')).toBeUndefined()
  view.unmount()
})

it('核对租户和目标后独立提交正式发布，刷新后只能撤回发布', async () => {
  permissions.add('ai:evaluation:release')
  const view = await drawer(report('ACTIVE'))
  const button = (text: string) => view.findAll('button').find(b => b.text() === text)!
  await button('正式发布').trigger('click')
  expect(view.text()).toContain('先说明统计口径')
  expect(button('确认正式发布').attributes('disabled')).toBeDefined()
  const [tenant, agent] = view.findAllComponents({ name: 'ElSelect' })
  tenant!.vm.$emit('update:modelValue', '当前租户 #7')
  agent!.vm.$emit('update:modelValue', '6')
  await view.get('textarea').setValue('  已核对结果  ')
  api.report.mockResolvedValue(report('RELEASED'))
  await button('确认正式发布').trigger('click')
  await flushPromises()
  expect(api.pilot).toHaveBeenCalledWith('13', 'release', '6', 'version', '已核对结果')
  expect(view.text()).toContain('试点结束时的效果')
  expect(button('回退试点')).toBeUndefined()
  expect(button('撤回发布')).toBeDefined()
  expect(view.emitted('success')).toHaveLength(1)
  view.unmount()
})
