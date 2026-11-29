<script setup lang="ts">
import { computed } from 'vue'
import { ElAlert, ElEmpty, ElTag } from 'element-plus'
import type { Department, TriageResult } from '../../types/ai'

const props = withDefaults(defineProps<{
  result: TriageResult | null
  departments?: Department[]
  handoffMessage?: string
}>(), {
  departments: () => []
})

const emergency = computed(
  () => props.result?.requiresEmergencyCare === true || props.result?.urgency === 'EMERGENCY'
)
const confidence = computed(() =>
  props.result ? `${Math.round(props.result.confidence * 100)}%` : ''
)
const urgencyText = computed(() => {
  if (emergency.value) return '紧急'
  if (props.result?.urgency === 'URGENT') return '尽快就医'
  return '常规咨询'
})
const urgencyType = computed(() => {
  if (emergency.value) return 'danger' as const
  if (props.result?.urgency === 'URGENT') return 'warning' as const
  return 'success' as const
})
const departmentNames = computed(() =>
  (props.result?.departmentIds ?? []).map((id) => {
    const department = props.departments.find((item) => item.id === id)
    return department?.name ?? `科室 #${id}`
  })
)
</script>

<template>
  <section class="triage-panel" aria-label="分诊结果">
    <template v-if="result">
      <el-alert
        v-if="emergency"
        class="emergency-alert"
        title="紧急情况：请立即拨打 120"
        type="error"
        show-icon
        :closable="false"
      >
        <p>请立即联系急救服务或前往最近的急诊，不要等待在线回复。不要自行开车；如情况允许，请让他人陪同。</p>
      </el-alert>
      <el-alert
        v-else
        class="medical-disclaimer"
        title="分诊结果仅供就医参考，不替代医生诊断。"
        type="info"
        show-icon
        :closable="false"
      />

      <div class="result-heading">
        <span class="section-label">分诊等级</span>
        <el-tag disable-transitions :type="urgencyType" effect="dark">{{ urgencyText }}</el-tag>
      </div>

      <div v-if="!emergency" class="result-section">
        <h3>推荐科室</h3>
        <div v-if="departmentNames.length" class="department-list">
          <el-tag v-for="name in departmentNames" :key="name" disable-transitions type="primary" effect="plain">
            {{ name }}
          </el-tag>
        </div>
        <p v-else class="muted">暂未推荐具体科室，请补充症状信息。</p>
      </div>

      <div class="result-section">
        <h3>判断理由</h3>
        <ul v-if="result.reasons.length" class="detail-list">
          <li v-for="reason in result.reasons" :key="reason">{{ reason }}</li>
        </ul>
        <p v-else class="muted">暂无更多说明。</p>
      </div>

      <div v-if="result.missingInformation.length" class="result-section">
        <h3>需要补充的信息</h3>
        <ul class="detail-list">
          <li v-for="item in result.missingInformation" :key="item">{{ item }}</li>
        </ul>
      </div>

      <p class="confidence">结果可信度：{{ confidence }}</p>
      <el-alert
        v-if="handoffMessage"
        class="handoff-message"
        :title="handoffMessage"
        type="warning"
        show-icon
        :closable="false"
      />
    </template>

    <el-empty v-else description="尚未进行分诊" :image-size="76">
      <p class="empty-description">描述症状后，分诊结果将在这里显示。</p>
    </el-empty>
  </section>
</template>

<style scoped>
.triage-panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.emergency-alert,
.medical-disclaimer,
.handoff-message {
  border-radius: 8px;
}

.emergency-alert :deep(.el-alert__title) {
  font-size: 16px;
}

.emergency-alert p {
  margin: 6px 0 0;
  line-height: 1.65;
}

.result-heading,
.result-section {
  padding-top: 16px;
  border-top: 1px solid #eef1f6;
}

.result-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.section-label,
.muted,
.confidence,
.empty-description {
  color: #667085;
  font-size: 13px;
}

.result-section h3 {
  margin: 0 0 10px;
  color: #172033;
  font-size: 14px;
}

.department-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.detail-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding-left: 20px;
  color: #475467;
  font-size: 13px;
  line-height: 1.6;
}

.muted,
.confidence,
.empty-description {
  margin: 0;
  line-height: 1.6;
}

.confidence {
  margin-top: auto;
  padding-top: 8px;
}
</style>
