<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElAlert, ElEmpty, ElMessage } from 'element-plus'
import {
  createConversation,
  evaluateTriage,
  listConversations,
  loadConversation,
  sendMessage
} from '../api/ai'
import { api } from '../api/http'
import { createAppointment, createAppointmentPreview } from '../api/booking'
import AppointmentDraft from '../components/booking/AppointmentDraft.vue'
import SchedulePicker from '../components/booking/SchedulePicker.vue'
import ConversationList from '../components/chat/ConversationList.vue'
import MessageComposer from '../components/chat/MessageComposer.vue'
import MessageList from '../components/chat/MessageList.vue'
import TriagePanel from '../components/chat/TriagePanel.vue'
import type { ChatMessage, Conversation, Department, TriageResult } from '../types/ai'
import type { Appointment, AppointmentPreview, BookingSchedule } from '../types/booking'
import { latestAnswerSources } from '../utils/chat'

const conversations = ref<Conversation[]>([])
const messages = ref<ChatMessage[]>([])
const departments = ref<Department[]>([])
const departmentsUnavailable = ref(false)
const selectedId = ref<string | null>(null)
const triageResult = ref<TriageResult | null>(null)
const handoffMessage = ref('')
const draft = ref('')
const loadingList = ref(false)
const loadingConversation = ref(false)
const creating = ref(false)
const sending = ref(false)
const errorMessage = ref('')
const bookingDepartmentId = ref<number | null>(null)
const appointmentPreview = ref<AppointmentPreview | null>(null)
const confirmedAppointment = ref<Appointment | null>(null)
const bookingLoading = ref(false)
const bookingSubmitting = ref(false)
const bookingError = ref('')
let bookingRequestVersion = 0

const selectedConversation = computed(
  () => conversations.value.find((conversation) => conversation.id === selectedId.value) ?? null
)
const sources = computed(() => latestAnswerSources(messages.value))
const bookingEmergency = computed(
  () => triageResult.value?.requiresEmergencyCare === true || triageResult.value?.urgency === 'EMERGENCY'
)

function messageFor(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback
}

async function refreshConversations() {
  loadingList.value = true
  try {
    conversations.value = await listConversations()
  } catch (error) {
    errorMessage.value = messageFor(error, '对话列表加载失败')
  } finally {
    loadingList.value = false
  }
}

async function selectConversation(id: string) {
  if (sending.value || bookingSubmitting.value || loadingConversation.value || selectedId.value === id) return
  selectedId.value = id
  triageResult.value = null
  handoffMessage.value = ''
  resetBookingState()
  messages.value = []
  errorMessage.value = ''
  loadingConversation.value = true
  try {
    const session = await loadConversation(id)
    if (selectedId.value === id) messages.value = session.messages
  } catch (error) {
    errorMessage.value = messageFor(error, '对话加载失败')
  } finally {
    loadingConversation.value = false
  }
}

async function startConversation() {
  if (creating.value || sending.value || bookingSubmitting.value) return
  creating.value = true
  errorMessage.value = ''
  try {
    const conversation = await createConversation()
    conversations.value = [conversation, ...conversations.value]
    await selectConversation(conversation.id)
  } catch (error) {
    errorMessage.value = messageFor(error, '新建对话失败')
    ElMessage.error(errorMessage.value)
  } finally {
    creating.value = false
  }
}

async function submitMessage() {
  const conversationId = selectedId.value
  const content = draft.value.trim()
  if (!conversationId || !content || sending.value || bookingSubmitting.value) return

  sending.value = true
  errorMessage.value = ''
  triageResult.value = null
  handoffMessage.value = ''
  resetBookingState()
  try {
    await sendMessage(conversationId, content)
    draft.value = ''
    const session = await loadConversation(conversationId)
    if (selectedId.value === conversationId) messages.value = session.messages

    const response = await evaluateTriage(content, conversationId)
    if (selectedId.value === conversationId) {
      triageResult.value = response.result
      handoffMessage.value = response.handoffMessage ?? ''
      bookingDepartmentId.value = response.result.requiresEmergencyCare
        ? null
        : response.result.departmentIds[0] ?? null
    }
    await refreshConversations()
  } catch (error) {
    errorMessage.value = messageFor(error, '消息发送或分诊失败')
    ElMessage.error(errorMessage.value)
  } finally {
    sending.value = false
  }
}

function resetBookingState() {
  bookingRequestVersion += 1
  bookingDepartmentId.value = null
  appointmentPreview.value = null
  confirmedAppointment.value = null
  bookingLoading.value = false
  bookingSubmitting.value = false
  bookingError.value = ''
}

async function selectSchedule(schedule: BookingSchedule | null) {
  if (bookingSubmitting.value) return
  const version = ++bookingRequestVersion
  const conversationId = selectedId.value
  appointmentPreview.value = null
  confirmedAppointment.value = null
  bookingError.value = ''
  if (!schedule || !conversationId || bookingEmergency.value) return

  bookingLoading.value = true
  try {
    const preview = await createAppointmentPreview(schedule.id)
    if (version !== bookingRequestVersion || selectedId.value !== conversationId || bookingEmergency.value) return
    appointmentPreview.value = preview
  } catch (error) {
    if (version !== bookingRequestVersion || selectedId.value !== conversationId || bookingEmergency.value) return
    bookingError.value = messageFor(error, '预约草案创建失败，请稍后重试')
  } finally {
    if (version === bookingRequestVersion) bookingLoading.value = false
  }
}

async function confirmAppointment(previewToken: string, idempotencyKey: string) {
  const preview = appointmentPreview.value
  const conversationId = selectedId.value
  if (!preview || !conversationId || bookingSubmitting.value || bookingEmergency.value) return
  if (preview.previewToken !== previewToken || !idempotencyKey) return

  const version = bookingRequestVersion
  bookingSubmitting.value = true
  bookingError.value = ''
  try {
    const appointment = await createAppointment(previewToken, idempotencyKey)
    if (version !== bookingRequestVersion || selectedId.value !== conversationId || bookingEmergency.value) return
    confirmedAppointment.value = appointment
    appointmentPreview.value = null
    ElMessage.success('预约已确认')
  } catch (error) {
    if (version !== bookingRequestVersion || selectedId.value !== conversationId || bookingEmergency.value) return
    bookingError.value = messageFor(error, '预约提交失败，请稍后重试')
  } finally {
    if (version === bookingRequestVersion) bookingSubmitting.value = false
  }
}

async function loadDepartments() {
  try {
    departments.value = await api<Department[]>('/departments')
    departmentsUnavailable.value = false
  } catch {
    departments.value = []
    departmentsUnavailable.value = true
  }
}

onMounted(async () => {
  void loadDepartments()
  await refreshConversations()
  if (conversations.value[0]) await selectConversation(conversations.value[0].id)
})
</script>

<template>
  <section class="chat-workspace" aria-label="桌面健康咨询工作台">
    <ConversationList
      :conversations="conversations"
      :selected-id="selectedId"
      :loading="loadingList"
      :creating="creating"
      :disabled="bookingSubmitting"
      @select="selectConversation"
      @create="startConversation"
    />

    <main class="chat-main">
      <header class="chat-heading">
        <div>
          <p class="eyebrow">AI 健康咨询</p>
          <h1>{{ selectedConversation?.title || '新对话' }}</h1>
        </div>
        <span class="desktop-label">桌面工作台</span>
      </header>

      <el-alert
        v-if="errorMessage"
        class="workspace-error"
        :title="errorMessage"
        type="error"
        show-icon
        :closable="false"
      />

      <MessageList :messages="messages" :loading="loadingConversation" :sending="sending" />
      <MessageComposer
        v-model="draft"
        :disabled="!selectedId || loadingConversation || bookingSubmitting"
        :sending="sending"
        @submit="submitMessage"
      />
      <p v-if="!selectedId" class="new-conversation-hint">请先新建对话，再描述您的症状。</p>
    </main>

    <aside class="insights-panel" aria-label="分诊预约与资料来源">
      <header class="insights-heading">
        <div>
          <p class="eyebrow">本次咨询</p>
          <h2>分诊与预约</h2>
        </div>
      </header>
      <div class="insights-content">
        <el-alert
          v-if="departmentsUnavailable"
          class="department-unavailable"
          title="科室信息暂时不可用，分诊结果将仅显示科室编号。"
          type="warning"
          show-icon
          :closable="false"
        />
        <TriagePanel
          :result="triageResult"
          :departments="departments"
          :handoff-message="handoffMessage || undefined"
        />

        <section v-if="triageResult && !bookingEmergency" class="booking-section" aria-label="预约操作">
          <SchedulePicker
            v-model:department-id="bookingDepartmentId"
            :departments="departments"
            :disabled="sending || bookingLoading || bookingSubmitting"
            @select="selectSchedule"
          />
          <p v-if="bookingLoading" class="booking-status" role="status">正在生成预约草案…</p>
          <el-alert
            v-if="bookingError"
            class="booking-error-alert"
            :title="bookingError"
            type="error"
            show-icon
            :closable="false"
          />
          <AppointmentDraft
            v-if="appointmentPreview || confirmedAppointment"
            :preview="appointmentPreview"
            :appointment="confirmedAppointment"
            :loading="bookingSubmitting"
            :error="bookingError"
            @confirm="confirmAppointment"
          />
        </section>

        <section class="sources-section" aria-labelledby="sources-title">
          <div class="section-heading">
            <h3 id="sources-title">回答来源</h3>
            <span>{{ sources.length }} 条</span>
          </div>
          <ul v-if="sources.length" class="source-list">
            <li v-for="source in sources" :key="source.chunkId">
              <strong>{{ source.title }}</strong>
              <span>版本 {{ source.version }} · 片段 {{ source.chunkId }}</span>
            </li>
          </ul>
          <el-empty v-else description="暂无引用来源" :image-size="54" />
        </section>
      </div>
    </aside>
  </section>
</template>

<style scoped>
.chat-workspace {
  display: grid;
  width: 100%;
  min-width: 1120px;
  height: 100%;
  min-height: 0;
  grid-template-columns: 270px minmax(420px, 1fr) 330px;
  overflow: hidden;
  background: #f5f7fb;
}

.chat-main {
  display: flex;
  min-width: 0;
  min-height: 0;
  flex-direction: column;
}

.chat-heading,
.insights-heading {
  display: flex;
  min-height: 82px;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 16px 24px;
  border-bottom: 1px solid #e4e9f2;
  background: #fff;
}

.chat-heading {
  padding-left: 28px;
}

.eyebrow {
  margin: 0 0 5px;
  color: #1f6feb;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.08em;
}

h1,
h2,
h3 {
  margin: 0;
  color: #172033;
}

h1 {
  font-size: 18px;
}

h2 {
  font-size: 17px;
}

.desktop-label {
  padding: 5px 10px;
  border-radius: 14px;
  background: #eef3fb;
  color: #667085;
  font-size: 12px;
  white-space: nowrap;
}

.workspace-error {
  margin: 14px 24px 0;
}

.department-unavailable {
  margin-bottom: 16px;
}

.new-conversation-hint {
  margin: 0;
  padding: 0 24px 12px;
  background: #fff;
  color: #d09200;
  font-size: 12px;
  text-align: right;
}

.insights-panel {
  display: flex;
  min-height: 0;
  flex-direction: column;
  border-left: 1px solid #e4e9f2;
  background: #fff;
}

.insights-heading {
  flex: 0 0 auto;
}

.insights-content {
  min-height: 0;
  flex: 1;
  overflow-y: auto;
  padding: 20px;
}

.booking-section {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin-top: 24px;
  padding-top: 20px;
  border-top: 1px solid #eef1f6;
}

.booking-status {
  margin: 0;
  color: #667085;
  font-size: 12px;
  text-align: center;
}

.booking-error-alert {
  border-radius: 8px;
}

.sources-section {
  margin-top: 24px;
  padding-top: 20px;
  border-top: 1px solid #eef1f6;
}

.section-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.section-heading h3 {
  font-size: 14px;
}

.section-heading span {
  color: #98a2b3;
  font-size: 12px;
}

.source-list {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.source-list li {
  display: flex;
  flex-direction: column;
  gap: 5px;
  padding: 12px;
  border: 1px solid #e4e9f2;
  border-radius: 8px;
  background: #fafbfd;
}

.source-list strong {
  color: #25324a;
  font-size: 13px;
  overflow-wrap: anywhere;
}

.source-list span {
  color: #98a2b3;
  font-size: 11px;
  overflow-wrap: anywhere;
}
</style>
