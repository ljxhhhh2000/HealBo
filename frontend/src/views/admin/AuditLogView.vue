<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElCard, ElEmpty, ElOption, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
import { listAuditLogs } from '../../api/booking'
import type { AuditLogEntry, AuditLogFilters } from '../../types/booking'

const records = ref<AuditLogEntry[]>([])
const loading = ref(false)
const errorMessage = ref('')
const action = ref('ALL')
const fromDate = ref('')
const toDate = ref('')

const actionLabels: Record<string, string> = {
  APPOINTMENT_CREATE: '预约创建',
  APPOINTMENT_CANCEL: '预约取消'
}

function actionLabel(value: string) {
  return actionLabels[value] ?? value
}

function formatTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit'
  })
}

async function loadAudit() {
  loading.value = true
  errorMessage.value = ''
  try {
    records.value = await listAuditLogs({})
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '审计记录加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function queryAudit() {
  if (fromDate.value && toDate.value && fromDate.value > toDate.value) {
    errorMessage.value = '开始日期不能晚于结束日期'
    return
  }

  const filters: AuditLogFilters = {}
  if (action.value !== 'ALL') filters.action = action.value
  if (fromDate.value) filters.from = `${fromDate.value}T00:00:00.000Z`
  if (toDate.value) filters.to = `${toDate.value}T23:59:59.999Z`

  loading.value = true
  errorMessage.value = ''
  try {
    records.value = await listAuditLogs(filters)
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '审计记录查询失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

onMounted(loadAudit)
</script>

<template>
  <section class="admin-page" aria-labelledby="audit-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">安全与审计</p>
        <h1 id="audit-title">审计日志</h1>
        <p class="page-description">按动作和日期范围查询业务审计，仅展示脱敏后的操作元数据。</p>
      </div>
      <el-button :loading="loading" @click="queryAudit">查询审计</el-button>
    </header>

    <el-card shadow="never" class="admin-card filter-card">
      <div class="filters">
        <label>
          <span>动作</span>
          <el-select v-model="action" aria-label="审计动作">
            <el-option label="全部动作" value="ALL" />
            <el-option label="预约创建" value="APPOINTMENT_CREATE" />
            <el-option label="预约取消" value="APPOINTMENT_CANCEL" />
          </el-select>
        </label>
        <label>
          <span>开始日期</span>
          <input v-model="fromDate" type="date" aria-label="开始日期" />
        </label>
        <label>
          <span>结束日期</span>
          <input v-model="toDate" type="date" aria-label="结束日期" />
        </label>
      </div>
    </el-card>

    <el-alert v-if="errorMessage" class="error-alert" :title="errorMessage" type="error" show-icon :closable="false" />

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="card-heading">
          <strong>审计记录</strong>
          <span>最多显示最近 200 条</span>
        </div>
      </template>
      <el-table v-loading="loading" :data="records" empty-text="暂无审计记录" stripe row-key="id">
        <el-table-column prop="id" label="编号" width="80" />
        <el-table-column label="时间" min-width="180">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column prop="traceId" label="Trace ID" min-width="190" show-overflow-tooltip />
        <el-table-column prop="actorId" label="操作者" min-width="150" show-overflow-tooltip />
        <el-table-column label="动作" min-width="130">
          <template #default="{ row }">{{ actionLabel(row.action) }}</template>
        </el-table-column>
        <el-table-column prop="targetType" label="对象类型" min-width="120" />
        <el-table-column prop="targetId" label="对象编号" min-width="110" />
        <el-table-column label="结果" width="100">
          <template #default="{ row }">
            <el-tag :type="row.result === 'SUCCESS' ? 'success' : 'danger'" disable-transitions>
              {{ row.result === 'SUCCESS' ? '成功' : '失败' }}
            </el-tag>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!loading && records.length === 0" description="暂无符合条件的审计记录" :image-size="72" />
    </el-card>
  </section>
</template>

<style scoped>
.admin-page { display: flex; flex-direction: column; gap: 18px; }
.page-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.eyebrow { margin: 0 0 6px; color: #1f6feb; font-size: 12px; font-weight: 600; letter-spacing: .08em; }
h1 { margin: 0; color: #172033; font-size: 24px; }
.page-description { margin: 8px 0 0; color: #667085; font-size: 14px; }
.error-alert { margin: 0; }
.admin-card { border-radius: 10px; }
.filters { display: flex; flex-wrap: wrap; align-items: flex-end; gap: 16px; }
.filters label { display: flex; min-width: 180px; flex-direction: column; gap: 6px; color: #475467; font-size: 13px; }
.filters input { height: 32px; padding: 0 10px; border: 1px solid #dcdfe6; border-radius: 4px; background: #fff; color: #172033; }
.card-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.card-heading span { color: #667085; font-size: 13px; }
@media (max-width: 760px) {
  .page-heading { align-items: flex-start; flex-direction: column; }
  .filters label { width: 100%; }
}
</style>
