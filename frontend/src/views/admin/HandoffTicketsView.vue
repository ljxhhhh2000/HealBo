<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElCard, ElMessage, ElOption, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
import { listHandoffTickets, resolveHandoffTicket } from '../../api/ai'
import type { HandoffTicket } from '../../types/ai'

const tickets = ref<HandoffTicket[]>([])
const loading = ref(false)
const resolvingId = ref<number | null>(null)
const statusFilter = ref<'ALL' | 'OPEN' | 'RESOLVED'>('ALL')
const errorMessage = ref('')
const visibleTickets = computed(() => tickets.value.filter(
  (ticket) => statusFilter.value === 'ALL' || ticket.status === statusFilter.value
))

async function loadTickets() {
  loading.value = true
  errorMessage.value = ''
  try {
    tickets.value = await listHandoffTickets()
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '人工协助工单加载失败'
  } finally {
    loading.value = false
  }
}

async function resolve(ticket: HandoffTicket) {
  resolvingId.value = ticket.id
  errorMessage.value = ''
  try {
    const resolved = await resolveHandoffTicket(ticket.id)
    tickets.value = tickets.value.map((item) => item.id === resolved.id ? resolved : item)
    ElMessage.success('工单已标记为已处理')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '工单处理失败'
    ElMessage.error(errorMessage.value)
  } finally {
    resolvingId.value = null
  }
}

function formatTime(value: string | null) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit'
  })
}

onMounted(loadTickets)
</script>

<template>
  <section class="admin-page" aria-labelledby="handoff-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">人工协助</p>
        <h1 id="handoff-title">转人工工单</h1>
        <p class="page-description">查看待处理和已处理工单，并记录处理状态。</p>
      </div>
      <el-button :loading="loading" @click="loadTickets">刷新列表</el-button>
    </header>

    <el-alert v-if="errorMessage" class="error-alert" :title="errorMessage" type="error" show-icon :closable="false" />

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="ticket-toolbar">
          <strong>工单列表</strong>
          <el-select v-model="statusFilter" aria-label="按工单状态筛选" class="status-filter">
            <el-option label="全部工单" value="ALL" />
            <el-option label="待处理" value="OPEN" />
            <el-option label="已处理" value="RESOLVED" />
          </el-select>
        </div>
      </template>
      <el-table v-loading="loading" :data="visibleTickets" empty-text="暂无工单" stripe row-key="id">
        <el-table-column prop="id" label="工单编号" width="100" />
        <el-table-column prop="patientId" label="测试患者编号" min-width="140" show-overflow-tooltip />
        <el-table-column prop="conversationId" label="关联对话" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.conversationId || '—' }}</template>
        </el-table-column>
        <el-table-column prop="reason" label="转人工原因" min-width="170" show-overflow-tooltip />
        <el-table-column label="状态" width="105">
          <template #default="{ row }">
            <el-tag disable-transitions :type="row.status === 'OPEN' ? 'warning' : 'success'">
              {{ row.status === 'OPEN' ? '待处理' : '已处理' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="175">
          <template #default="{ row }">{{ formatTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="处理时间" min-width="175">
          <template #default="{ row }">{{ formatTime(row.resolvedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'OPEN'"
              type="primary"
              link
              :loading="resolvingId === row.id"
              :disabled="resolvingId !== null"
              @click="resolve(row as HandoffTicket)"
            >标记已处理</el-button>
            <span v-else class="muted">已处理</span>
          </template>
        </el-table-column>
      </el-table>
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
.ticket-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.status-filter { width: 160px; }
.muted { color: #98a2b3; font-size: 12px; }
</style>
