<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElButton, ElCard, ElDialog, ElMessage, ElOption, ElSelect, ElTable, ElTableColumn, ElTag } from 'element-plus'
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

const reasons: Record<string,string> = {
  MODEL_FAILURE_AFTER_RETRY:'AI 服务重试后仍不可用',
  EXPLICIT_STAFF_REQUEST:'患者请求人工协助',
  LOW_CONFIDENCE_HUMAN_HELP:'分诊信息不足，患者请求协助'
}
const outcomes = {
  ANSWERED: '已解答问题',
  REFERRED: '已引导线下办理',
  FOLLOW_UP_ARRANGED: '已安排后续跟进',
  DUPLICATE: '重复工单，已合并处理'
}
const active = ref<HandoffTicket | null>(null)
const outcome = ref<keyof typeof outcomes>()
const dialog = ref(false)
function openResolution(ticket: HandoffTicket) {
  active.value = ticket
  outcome.value = undefined
  dialog.value = true
}
async function resolve() {
  const ticket = active.value
  if (!ticket || !outcome.value || resolvingId.value !== null) return
  resolvingId.value = ticket.id
  errorMessage.value = ''
  try {
    const resolved = await resolveHandoffTicket(ticket.id, outcome.value)
    dialog.value = false
    tickets.value = tickets.value.map((item) => item.id === resolved.id ? resolved : item)
    if (resolved.resolution !== outcome.value) ElMessage.info('工单已由其他工作人员处理，已同步结果')
    else ElMessage.success('已记录处理结果')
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
      <el-button :loading="loading" :disabled="dialog" @click="loadTickets">刷新列表</el-button>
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
        <el-table-column prop="patientId" label="患者编号" min-width="140" show-overflow-tooltip />
        <el-table-column prop="conversationId" label="关联对话" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.conversationId || '—' }}</template>
        </el-table-column>
        <el-table-column label="转人工原因" min-width="190">
          <template #default="{row}">{{ reasons[row.reason] || row.reason }}</template>
        </el-table-column>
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
        <el-table-column label="处理结果" min-width="190">
          <template #default="{ row }">
            {{ row.resolution ? outcomes[row.resolution as keyof typeof outcomes] : '—' }}
            <div v-if="row.resolvedBy" class="muted">处理人 {{ row.resolvedBy }}</div>
          </template>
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
              @click="openResolution(row as HandoffTicket)"
            >标记已处理</el-button>
            <span v-else class="muted">已处理</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    <el-dialog v-model="dialog" title="记录处理结果" width="420px" :show-close="!resolvingId"
      :close-on-click-modal="false" :close-on-press-escape="!resolvingId">
      <p v-if="active">工单 #{{ active.id }} · {{ reasons[active.reason] || active.reason }}</p>
      <el-select v-model="outcome" placeholder="请选择实际处理结果" aria-label="处理结果" :disabled="!!resolvingId">
        <el-option v-for="(label, code) in outcomes" :key="code" :label="label" :value="code" />
      </el-select>
      <p>提交后将记录处理人和时间，并关闭工单。</p>
      <template #footer>
        <el-button :disabled="!!resolvingId" @click="dialog=false">暂不处理</el-button>
        <el-button type="primary" :loading="!!resolvingId" :disabled="!outcome" @click="resolve">确认已处理</el-button>
      </template>
    </el-dialog>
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
