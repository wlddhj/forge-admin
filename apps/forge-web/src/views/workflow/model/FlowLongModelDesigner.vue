<template>
  <div class="flowlong-model-designer" :class="{ 'is-embedded': embedded }">
    <!-- 顶部工具栏（抽屉内嵌时兼作抽屉头） -->
    <div class="designer-toolbar">
      <div class="toolbar-left">
        <el-button size="small" @click="handleGoBack">
          <el-icon><Close v-if="embedded" /><ArrowLeft v-else /></el-icon>
          {{ embedded ? '关闭' : '返回' }}
        </el-button>
        <span class="page-title">{{ modelData?.name || '流程设计' }}</span>
      </div>
      <div class="toolbar-center">
        <el-button-group>
          <el-button size="small" @click="handleZoomOut">
            <el-icon><ZoomOut /></el-icon>
          </el-button>
          <el-button size="small" @click="handleResetZoom">适应</el-button>
          <el-button size="small" @click="handleZoomIn">
            <el-icon><ZoomIn /></el-icon>
          </el-button>
        </el-button-group>
      </div>
      <div class="toolbar-right">
        <el-button size="small" @click="showJsonDrawer">
          <el-icon><View /></el-icon>
          查看 JSON
        </el-button>
        <el-button type="success" size="small" @click="handleSave">
          <el-icon><Check /></el-icon>保存
        </el-button>
        <el-button type="primary" size="small" @click="handleDeploy">
          <el-icon><Upload /></el-icon>部署
        </el-button>
      </div>
    </div>

    <!-- 设计器主体 -->
    <div v-if="processModel" class="designer-content" :style="canvasStyle">
      <ScWorkflow
        ref="workflowRef"
        v-model="processModel.nodeConfig"
      />
    </div>
    <div v-else class="designer-content loading-content">
      <el-icon class="is-loading" size="40"><Loading /></el-icon>
    </div>

    <!-- JSON 查看抽屉（内嵌于设计抽屉时须 append-to-body） -->
    <el-drawer v-model="jsonDrawerVisible" title="流程模型 JSON" :size="500" append-to-body>
      <el-button type="primary" plain @click="copyJson">复制 JSON</el-button>
      <pre class="json-preview">{{ modelJsonStr }}</pre>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { watch, ref, computed, onMounted } from 'vue'
import { useBusinessAiStore } from '@/stores/businessAi'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, Close, ZoomOut, ZoomIn, Check, Upload, View, Loading } from '@element-plus/icons-vue'
import ScWorkflow from './components/FlowLongDesigner/index.vue'
import { modelApi } from '@/api/workflow/model'
import { useFlowLongDataTransform } from '@/composables/useFlowLongDataTransform'
import type { FlowlongProcessModel } from '@/composables/useFlowLongDataTransform'

const businessAi = useBusinessAiStore()
const props = defineProps<{
  /** 模型ID：抽屉等嵌入场景注入；不传则取路由 query.id（页面模式） */
  modelId?: string
  /** 嵌入模式：返回按钮变为关闭，离开设计器时 emit close 而非路由跳转 */
  embedded?: boolean
}>()

const emit = defineEmits<{
  close: []
  saved: []
  deployed: []
}>()

const router = useRouter()
const route = useRoute()
const workflowRef = ref<InstanceType<typeof ScWorkflow> | null>(null)

const currentModelId = computed(() => props.modelId || (route.query.id as string) || '')

// 数据转换 Hook
const { createInitialModel, restoreAiSettings, transformDesignerToBackend, transformBackendToDesigner } = useFlowLongDataTransform()

// 流程模型数据（flowlong-designer 格式）
const processModel = ref<FlowlongProcessModel | null>(null)

// 模型数据缓存（用于保存其他字段）
const modelData = ref<any>(null)

// 用最近一次成功加载或保存的原始 JSON 做基准，未保存的 AI 改动不能在重新启用时复活。
function savedRoot() {
  const raw = modelData.value?.modelJson
  if (!raw) return undefined
  const saved = JSON.parse(raw)
  return saved.nodeConfig || saved
}

watch(() => businessAi.enabled, enabled => {
  if (enabled || !processModel.value) return
  const saved = savedRoot()
  restoreAiSettings(processModel.value.nodeConfig, saved && transformBackendToDesigner(saved).nodeConfig, false)
}, { flush: 'sync' })

// 缩放
const scale = ref(1)

// JSON 抽屉
const jsonDrawerVisible = ref(false)

const canvasStyle = computed(() => ({
  transform: `scale(${scale.value})`,
  transformOrigin: 'center top'
}))

const modelJsonStr = computed(() => {
  if (!processModel.value) return ''
  return JSON.stringify(processModel.value, null, 2)
})

// 修复旧数据中可能被污染的节点类型（旧保存逻辑可能导致发起人节点 type=1）
const fixNodeTypes = (node: any): any => {
  if (!node) return node

  // 发起人节点特征：nodeName 包含"发起人" 或 nodeKey 以 "start_" 开头
  // 修复：type 应为 0，移除 setType 等审批人字段
  if ((node.nodeName?.includes('发起人') || node.nodeKey?.startsWith('start_')) && node.type !== 0) {
    node.type = 0
    // 发起人节点不应该有 setType、examineMode 等审批配置字段
    delete node.setType
    delete node.examineMode
    delete node.termAuto
    delete node.term
    delete node.termMode
  }

  // 递归处理子节点
  if (node.childNode) {
    fixNodeTypes(node.childNode)
  }

  // 处理条件分支
  if (node.conditionNodes) {
    node.conditionNodes.forEach((cn: any) => {
      if (cn.childNode) {
        fixNodeTypes(cn.childNode)
      }
    })
  }

  // 并行/包容/路由分支（迭代二新增容器，结构同条件分支）
  const branchArrays = [node.parallelNodes, node.inclusiveNodes, node.routeNodes]
  branchArrays.forEach((list: any[]) => {
    list?.forEach((cn: any) => {
      if (cn.childNode) {
        fixNodeTypes(cn.childNode)
      }
    })
  })

  return node
}

// 加载模型数据
const loadModelData = async (id: string) => {
  try {
    const data = await modelApi.getById(id)
    modelData.value = data

    // 加载流程模型 JSON
    if (data.modelJson) {
      try {
        const savedModel = JSON.parse(data.modelJson)
        // 获取节点配置（可能是整个模型对象，也可能是单独的节点配置）
        const nodeConfig = savedModel.nodeConfig || savedModel

        // 将后端格式转换为设计器格式
        // extendConfig.aiApproval → aiApproval/aiApprovalConfig
        const transformedModel = transformBackendToDesigner(nodeConfig)

        // 修复旧数据中可能被污染的节点类型
        const fixedNodeConfig = fixNodeTypes(transformedModel.nodeConfig)

        processModel.value = {
          name: data.name,
          key: data.key,
          nodeConfig: fixedNodeConfig
        }
      } catch (e) {
        // JSON 解析失败，创建初始模型
        processModel.value = createInitialModel(data.key, data.name)
      }
    } else {
      // 没有流程模型，创建初始模型
      processModel.value = createInitialModel(data.key, data.name)
    }
  } catch (e) {
    ElMessage.error('加载模型失败')
    handleGoBack()
  }
}

// 缩放控制
const handleZoomIn = () => {
  if (scale.value < 2) {
    scale.value = Math.min(2, scale.value + 0.1)
  }
}

const handleZoomOut = () => {
  if (scale.value > 0.5) {
    scale.value = Math.max(0.5, scale.value - 0.1)
  }
}

const handleResetZoom = () => {
  scale.value = 1
}

// 离开设计器：嵌入模式关闭抽屉，页面模式回列表
const handleGoBack = () => {
  if (props.embedded) {
    emit('close')
    return
  }
  router.push('/workflow/model')
}

// 显示 JSON 抽屉
const showJsonDrawer = () => {
  jsonDrawerVisible.value = true
}

// 复制 JSON
const copyJson = async () => {
  try {
    await navigator.clipboard.writeText(modelJsonStr.value)
    ElMessage.success('已复制到剪贴板')
  } catch (e) {
    ElMessage.error('复制失败')
  }
}

// 保存模型
const handleSave = async () => {
  const id = currentModelId.value
  if (!id) {
    ElMessage.warning('缺少模型 ID')
    return
  }

  if (!processModel.value) {
    ElMessage.warning('流程模型为空')
    return
  }

  try {
    await ElMessageBox.confirm('确定保存模型？', '保存确认', { type: 'info' })

    // 转换设计器格式到 FlowLong 后端格式
    // 将 aiApprovalConfig、remindAuto 等扩展配置放入 extendConfig
    const transformedNodeConfig = transformDesignerToBackend({
      name: modelData.value?.name || processModel.value.name,
      key: modelData.value?.key || processModel.value.key,
      nodeConfig: processModel.value.nodeConfig
    })

    if (!businessAi.enabled) restoreAiSettings(transformedNodeConfig, savedRoot(), true)

    // FlowLong 期望的格式: { name, key, nodeConfig: {...} }
    const processModelJson = {
      name: modelData.value?.name || processModel.value.name,
      key: modelData.value?.key || processModel.value.key,
      nodeConfig: transformedNodeConfig
    }
    await modelApi.update({
      id,
      name: modelData.value?.name || '',
      key: modelData.value?.key || '',
      categoryId: modelData.value?.category,
      description: modelData.value?.description,
      formType: modelData.value?.formType,
      formId: modelData.value?.formId,
      autoCopyStrategy: modelData.value?.autoCopyStrategy,
      autoCopyParam: modelData.value?.autoCopyParam,
      titleRule: modelData.value?.titleRule,
      metaInfo: modelData.value?.metaInfo,
      modelJson: JSON.stringify(processModelJson)
    })
    if (modelData.value) modelData.value.modelJson = JSON.stringify(processModelJson)
    ElMessage.success('保存成功')
    emit('saved')
  } catch (e) {
    // 用户取消或其他错误
  }
}

// 部署模型
const handleDeploy = async () => {
  const id = currentModelId.value
  if (!id) {
    ElMessage.warning('缺少模型 ID')
    return
  }

  try {
    await ElMessageBox.confirm('确定部署该模型？部署后将创建流程定义。', '部署确认', { type: 'info' })
    await modelApi.deploy(id)
    ElMessage.success('部署成功')
    emit('deployed')
    handleGoBack()
  } catch (e) {
    // 用户取消或其他错误
  }
}

onMounted(async () => {
  if (currentModelId.value) {
    await loadModelData(currentModelId.value)
  } else {
    ElMessage.warning('缺少模型 ID')
    handleGoBack()
  }
})
</script>

<style scoped lang="scss">
.flowlong-model-designer {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 120px);
  background: #f5f7fa;

  // 嵌入抽屉时铺满抽屉 body，滚动交给画布区
  &.is-embedded {
    height: 100%;
  }
}

.designer-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 20px;
  background: #fff;
  border-bottom: 1px solid #e4e7ed;

  .toolbar-left {
    display: flex;
    align-items: center;
    gap: 12px;

    .page-title {
      font-size: 16px;
      font-weight: 600;
      color: #303133;
    }
  }

  .toolbar-center {
    display: flex;
    align-items: center;
  }

  .toolbar-right {
    display: flex;
    align-items: center;
    gap: 8px;
  }
}

.designer-content {
  flex: 1;
  overflow: auto;
  padding: 40px 20px;
  display: flex;
  justify-content: center;
}

.loading-content {
  align-items: center;
}

.json-preview {
  margin-top: 16px;
  padding: 16px;
  background: #f5f7fa;
  border-radius: 4px;
  overflow: auto;
  max-height: calc(100vh - 100px);
  font-size: 12px;
  white-space: pre-wrap;
}
</style>