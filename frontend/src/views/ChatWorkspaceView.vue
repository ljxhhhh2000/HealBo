<script setup lang="ts">
import { computed, onMounted, ref, nextTick } from 'vue'
import { ElAlert, ElMessageBox, ElMessage } from 'element-plus'
import {
  createConversation, renameConversation, removeConversation, restoreConversation,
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
import type { ChatMessage, Conversation, Department, TriageResponse, TriageResult } from '../types/ai'
import type { Appointment, AppointmentPreview, BookingSchedule } from '../types/booking'
const props = defineProps<{ standalone?: boolean }>()
const historicalTime = ref('')
const listFailed = ref(false)

const conversations = ref<Conversation[]>([])
const messages = ref<ChatMessage[]>([])
const doctors = ref<{ id:number, name:string, title?:string }[]>([])
const clinicToday = ref('')
const clinicZone = ref('Asia/Shanghai')
const departments = ref<Department[]>([])
const departmentsUnavailable = ref(false)
const selectedId = ref<string | null>(null)
const triageResult = ref<TriageResult | null>(null)
const handoffMessage = ref('')
const draft = ref('')
const loadingList = ref(false)
const moreConversations = ref(false)
const fetchingChats = ref(false)
const hasEarlier = ref(false)
const fetchingEarlier = ref(false)
const loadingConversation = ref(false)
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
const bookingEmergency = computed(
  () => triageResult.value?.requiresEmergencyCare === true || triageResult.value?.urgency === 'EMERGENCY'
)

function messageFor(error: unknown, fallback: string) {
  return error instanceof Error ? error.message : fallback
}

async function refreshConversations() {
  loadingList.value = true
  listFailed.value = false
  errorMessage.value = ''
  try {
    conversations.value = [...await listConversations({})]
    moreConversations.value = conversations.value.length === 50
  } catch (error) {
    listFailed.value = true
    errorMessage.value = messageFor(error, '对话列表加载失败')
  } finally {
    loadingList.value = false
  }
}

async function fetchChats(all: boolean) {
  if (busy.value || fetchingChats.value) return
  fetchingChats.value = true
  try {
    const cursor = conversations.value[conversations.value.length - 1]?.id
    const page = await listConversations(all ? undefined : { before: cursor })
    const known = new Set(conversations.value.map(item => item.id))
    conversations.value.push(...page.filter(item => !known.has(item.id)))
    moreConversations.value = !all && page.length === 50
  } catch {
    ElMessage.error('对话列表加载失败，请重试')
  } finally {
    fetchingChats.value = false
  }
}

async function fetchEarlier() {
  const id = selectedId.value
  if (!id || fetchingEarlier.value || !messages.value.length) return
  const version = readVersion
  fetchingEarlier.value = true
  try {
    const page = await loadConversation(id, { before: messages.value[0].id })
    if (version !== readVersion) return
    messages.value = [...page.messages, ...messages.value]
    hasEarlier.value = !!page.hasEarlier
  } catch {
    if (version === readVersion) ElMessage.error('更早的消息加载失败，请重试')
  } finally {
    if (version === readVersion) fetchingEarlier.value = false
  }
}

const composer = ref<InstanceType<typeof MessageComposer>>()
const drafts = new Map<string, string>()
// Keep only the selection in this page. Never restore or auto-submit an old token.
const selections = new Map<string, BookingSchedule>()
const previousSelection = ref<BookingSchedule | null>(null)
const failedRead = ref(false)
const syncFailed = ref(false)
const managing = ref(false)
const removed = ref<Conversation | null>(null)
const historyOpen = ref(false)
const detailsOpen = ref(false)
const busy = computed(() => sending.value || bookingSubmitting.value || managing.value || loadingList.value || fetchingChats.value)
let readVersion = 0

function changeContext(id: string | null) {
  readVersion++
  if (selectedId.value && appointmentPreview.value) {
    selections.set(selectedId.value, appointmentPreview.value.schedule)
  }
  drafts.set(selectedId.value ?? '', draft.value)
  selectedId.value = id
  draft.value = drafts.get(id ?? '') ?? ''
  historicalTime.value = ''
  triageResult.value = null
  handoffMessage.value = ''
  resetBookingState()
  messages.value = []
  hasEarlier.value = fetchingEarlier.value = false
  errorMessage.value = ''
  failedRead.value = syncFailed.value = loadingConversation.value = false
  historyOpen.value = detailsOpen.value = false
}

async function selectConversation(id: string) {
  if (sending.value || bookingSubmitting.value) return
  if (selectedId.value === id && !failedRead.value && !syncFailed.value) {
    historyOpen.value = false
    return
  }
  const syncing = syncFailed.value && id === selectedId.value
  if (!syncing) changeContext(id)
  const version = ++readVersion
  loadingConversation.value = true
  try {
    const session = await loadConversation(id, {})
    if (version !== readVersion) return
    messages.value = [...session.messages]
    hasEarlier.value = !!session.hasEarlier
    syncFailed.value = false
    errorMessage.value = ''
    const last = [...session.messages].reverse().find(item => item.metadata?.triage) ?? session.lastTriage
    const snapshot = last?.metadata.triage as TriageResponse | undefined
    if (snapshot?.result && !syncing) {
      triageResult.value = snapshot.result
      handoffMessage.value = snapshot.handoffMessage ?? ''
      bookingDepartmentId.value = snapshot.result.departmentIds[0] ?? null
      historicalTime.value = new Date(last!.createdAt).toLocaleString('zh-CN')
      if (!bookingEmergency.value) previousSelection.value = selections.get(id) ?? null
    }
  } catch (error) {
    if (version !== readVersion) return
    failedRead.value = !syncing
    errorMessage.value = syncing ? '消息已发送，历史同步失败' : messageFor(error, '对话加载失败')
  } finally {
    if (version === readVersion) loadingConversation.value = false
  }
}

function startConversation() {
  if (busy.value) return
  changeContext(null)
  nextTick(() => composer.value?.focus())
}

async function manage(action: string, item: Conversation) {
  if (busy.value) return
  managing.value = true
  try {
    if (action === 'rename') {
      const { value } = await ElMessageBox.prompt('建议使用简短标题，避免填写身份信息。', '重命名对话', {
        inputValue: item.title ?? '', inputPattern: /^.{1,60}$/u,
        inputValidator: value => Boolean(value.trim()) || '请输入标题',
        inputErrorMessage: '请填写 1 至 60 个字符', confirmButtonText: '保存', cancelButtonText: '取消'
      })
      Object.assign(item, await renameConversation(item.id, value.trim()))
      conversations.value = [item, ...conversations.value.filter(c => c.id !== item.id)]
    } else if (action === 'delete') {
      await ElMessageBox.confirm('从列表移除后，记录仍保留在服务器。本页可撤销最近一次删除，已确认的预约不受影响。',
        '删除对话“' + item.title + '”？', { confirmButtonText: '删除对话', cancelButtonText: '保留', type: 'warning' })
      await removeConversation(item.id)
      const index = conversations.value.findIndex(c => c.id === item.id)
      conversations.value = conversations.value.filter(c => c.id !== item.id)
      removed.value = item
      if (selectedId.value === item.id) {
        const next = conversations.value[index] ?? conversations.value[index - 1]
        if (next) await selectConversation(next.id)
        else changeContext(null)
      }
    } else if (action === 'undo') {
      await restoreConversation(item.id)
      removed.value = null
      conversations.value = [...conversations.value.filter(c => c.id !== item.id), item]
        .sort((a,b) => b.updatedAt.localeCompare(a.updatedAt))
      if (!selectedId.value && !draft.value) await selectConversation(item.id)
    }
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(messageFor(error,'未完成操作，请重试'))
  } finally {
    managing.value = false
  }
}

async function submitMessage() {
  const content = draft.value.trim()
  if (!content || busy.value || loadingConversation.value || failedRead.value) return
  sending.value = true
  errorMessage.value = ''
  try {
    if (!selectedId.value) {
      const title = '咨询 · ' + new Date().toLocaleString('zh-CN', {month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit',second:'2-digit'})
      const created = await createConversation(title)
      selectedId.value = created.id
      drafts.delete('')
      conversations.value.unshift(created)
    }
    const conversationId = selectedId.value
    const response = await sendMessage(conversationId, content)
    draft.value = ''
    if (selectedId.value !== conversationId) return
    if (response.triage) {
      historicalTime.value = ''
      selections.delete(conversationId)
      resetBookingState()
      triageResult.value = response.triage.result
      handoffMessage.value = response.triage.handoffMessage ?? ''
      bookingDepartmentId.value = response.triage.result.requiresEmergencyCare
        ? null
        : response.triage.result.departmentIds[0] ?? null
    }
    // Commit the acknowledged reply before any optional history sync.
    const reply: ChatMessage = {
      id: response.traceId || crypto.randomUUID(), conversationId, role: 'ASSISTANT',
      content: response.answer, createdAt: new Date().toISOString(),
      metadata: { sources: response.sources, triage: response.triage }
    }
    messages.value.push(...(response.exchange ?? [reply]))
    if (!response.exchange) {
      try {
        messages.value = (await loadConversation(conversationId)).messages
        hasEarlier.value = false
      } catch {
        syncFailed.value = true
        errorMessage.value = '消息已发送，历史同步失败'
      }
    }
    const updated = selectedConversation.value
    if (updated) {
      updated.updatedAt = new Date().toISOString()
      conversations.value = [updated, ...conversations.value.filter(c => c.id !== updated.id)]
    }
  } catch (error) {
    errorMessage.value = messageFor(error, '消息发送失败')
  } finally {
    sending.value = false
    nextTick(() => composer.value?.focus())
  }
}

function resetBookingState() {
  previousSelection.value = null
  bookingRequestVersion += 1
  bookingDepartmentId.value = null
  appointmentPreview.value = null
  confirmedAppointment.value = null
  bookingLoading.value = false
  bookingSubmitting.value = false
  bookingError.value = ''
}

async function selectSchedule(schedule: BookingSchedule | null) {
  if (bookingSubmitting.value || sending.value) return
  previousSelection.value = null
  if (selectedId.value) selections.delete(selectedId.value)
  const version = ++bookingRequestVersion
  const conversationId = selectedId.value
  appointmentPreview.value = null
  confirmedAppointment.value = null
  bookingError.value = ''
  bookingLoading.value = false
  if (!schedule || (!props.standalone && !conversationId) || bookingEmergency.value) return

  bookingLoading.value = true
  try {
    const preview = await createAppointmentPreview(schedule.id)
    if (version !== bookingRequestVersion || selectedId.value !== conversationId || bookingEmergency.value) return
    appointmentPreview.value = preview
    await nextTick()
    document.querySelector('.appointment-draft')?.scrollIntoView?.({block:'nearest'})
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
  if (!preview || sending.value || managing.value || (!props.standalone && !conversationId) || bookingSubmitting.value || bookingEmergency.value) return
  if (preview.previewToken !== previewToken || !idempotencyKey) return

  const version = bookingRequestVersion
  bookingSubmitting.value = true
  bookingError.value = ''
  try {
    const appointment = await createAppointment(previewToken, idempotencyKey, conversationId ?? undefined)
    if (version !== bookingRequestVersion || selectedId.value !== conversationId || bookingEmergency.value) return
    confirmedAppointment.value = appointment
    appointmentPreview.value = null
    if (conversationId) messages.value.push({
      id:'receipt-' + appointment.id, conversationId, role:'SYSTEM', createdAt:appointment.createdAt,
      content:'预约已确认 · ' + appointment.appointmentNo + '。最新状态请查看「我的预约」。',
      metadata:{appointmentId:appointment.id}
    })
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
  void api<typeof doctors.value>('/doctors').then(data => { doctors.value = data }).catch(() => {})
  void api<{today:string,timeZone:string}>('/schedules/calendar').then(data => {
    if (data.today) { clinicToday.value = data.today; clinicZone.value = data.timeZone }
  }).catch(() => {})
  if (props.standalone) return
  await refreshConversations()
  if (conversations.value[0]) await selectConversation(conversations.value[0].id)
})
</script>

<template>
  <section @keydown.esc="historyOpen=detailsOpen=false" class="chat-workspace" :class="{ booking: standalone, split: triageResult, 'show-list':historyOpen, 'show-details':detailsOpen }">
    <ConversationList v-if="!standalone"
      :conversations="conversations" :selected-id="selectedId" :loading="loadingList" :disabled="busy"
      :more="moreConversations" :fetching="fetchingChats" @fetch="fetchChats"
      @select="selectConversation" @create="startConversation" @manage="manage" />
    <div v-if="!standalone" class="chat-main">
      <header class="chat-heading">
        <button class="show-history" @click="historyOpen = !historyOpen">☰ 对话</button>
        <h1>{{ selectedConversation?.title || '智能咨询' }}</h1>
        <button v-if="triageResult" class="show-panel" @click="detailsOpen = !detailsOpen">分诊与预约</button>
        <a v-else href="/booking">直接挂号 →</a>
      </header>
      <div v-if="removed" class="undo" role="status">
        已移除对话 <button :disabled="busy" @click="manage('undo', removed)">撤销删除</button>
      </div>
      <div v-if="departmentsUnavailable && !triageResult" class="notice">
        科室信息暂时不可用，仍可继续咨询。<button @click="loadDepartments">重试</button>
      </div>
      <div v-if="errorMessage" class="notice" role="alert">
        {{ errorMessage }}
        <button v-if="selectedId && (failedRead || syncFailed)" :disabled="loadingConversation" @click="selectConversation(selectedId)">重新同步</button>
        <button v-else-if="listFailed" @click="refreshConversations">重试</button>
      </div>
      <el-alert v-if="bookingEmergency" type="error" :closable="false" show-icon
        title="请立即拨打 120 或前往急诊，请勿等待在线回复。" />
      <MessageList v-if="!failedRead" :key="selectedId || 'new'" :messages="messages" :loading="loadingConversation" :sending="sending"
        :has-earlier="hasEarlier" :fetching="fetchingEarlier" @earlier="fetchEarlier"
        @suggest="draft = draft.trim() ? draft + '\n' + $event : $event; composer?.focus()" />
      <MessageComposer ref="composer" v-model="draft"
        :disabled="loadingConversation || failedRead || bookingSubmitting || managing || loadingList"
        :sending="sending" @submit="submitMessage" />
    </div>
    <button v-if="historyOpen || detailsOpen" class="shade" aria-label="关闭侧栏" @click="historyOpen=detailsOpen=false"></button>
    <aside v-if="standalone || triageResult" class="insights-panel" aria-label="分诊预约与资料来源">
      <header class="insights-heading">
        <div>
          <h2>{{ standalone ? '预约挂号' : '分诊与预约' }}</h2>
          <p v-if="standalone">选择科室和日期，核对医生和就诊时间后确认预约。</p>
          <p v-else-if="historicalTime">上次建议 · {{ historicalTime }}</p>
        </div>
        <button v-if="!standalone" class="show-panel" @click="detailsOpen=false">返回咨询</button>
        <a v-else href="/appointments">我的预约 →</a>
      </header>
      <div class="insights-content">
        <div v-if="departmentsUnavailable" class="notice">科室信息暂时不可用 <button @click="loadDepartments">重试</button></div>
        <TriagePanel v-if="triageResult" :result="triageResult" :departments="departments" :handoff-message="handoffMessage || undefined" />
        <section v-if="!bookingEmergency" class="booking-section" aria-label="预约操作">
          <div v-if="previousSelection" class="undo">
            上次选择了 {{ previousSelection.workDate }} {{ previousSelection.startTime }} {{ previousSelection.doctorName }}，尚未提交。
            <button :disabled="sending || managing" @click="selectSchedule(previousSelection)">重新核对号源</button>
          </div>
          <SchedulePicker :today="clinicToday" :doctors="doctors" v-model:department-id="bookingDepartmentId" :departments="departments"
            :disabled="sending || managing || bookingLoading || bookingSubmitting" @select="selectSchedule" />
          <p v-if="bookingLoading" role="status">正在生成预约草案…</p>
          <el-alert class="booking-error-alert" v-if="bookingError" :title="bookingError" type="error" show-icon :closable="false" />
          <AppointmentDraft :time-zone="clinicZone" v-if="appointmentPreview || confirmedAppointment"
            :preview="appointmentPreview" :appointment="confirmedAppointment" :loading="bookingSubmitting" :disabled="sending || managing"
            @renew="selectSchedule" @confirm="confirmAppointment" />
          <a v-if="confirmedAppointment" href="/appointments">查看我的预约 →</a>
        </section>
      </div>
    </aside>
  </section>
</template>

<style scoped>
.chat-workspace { height:100%; display:grid; grid-template-columns:clamp(228px,20vw,290px) minmax(0,1fr); background:white; position:relative; overflow:hidden }
.chat-workspace.split { grid-template-columns:clamp(228px,19vw,290px) minmax(0,1fr) clamp(344px,27vw,410px) }
.chat-main,.insights-panel { min-height:0; min-width:0; display:flex; flex-direction:column; background:white }
.chat-heading,.insights-heading { display:flex; flex:none; justify-content:space-between; align-items:center; min-height:72px; gap:12px; padding:14px 24px; border-bottom:1px solid var(--line) }
h1,h2 { font-size:18px; margin:0; overflow:hidden; white-space:nowrap; text-overflow:ellipsis }
.insights-heading p { font-size:13px; margin:6px 0 0; color:var(--muted) }
a,button { font-size:14px; white-space:nowrap }
button { color:var(--el-color-primary); background:transparent; border:0; padding:6px }
.insights-panel { border-left:1px solid var(--line); background:#f7fafb }
.insights-content { padding:18px; overflow-y:auto; min-height:0 }
.booking-section { display:grid; gap:14px; margin-top:18px }
.notice,.undo { font-size:14px; padding:10px 20px; background:#fff4ec; color:#913b15; overflow-wrap:anywhere }
.undo { background:#e9f7f4; color:#105b56 }
.booking { display:block; padding:clamp(12px,3vw,36px); background:#f4f7fa; overflow:auto }
.booking .insights-panel { max-width:940px; margin:auto; background:#fff; border:1px solid var(--line); border-radius:18px; box-shadow:0 6px 30px #123a4610 }
.booking .insights-heading { padding:26px 28px }
.booking :deep(.schedule-picker .booking-eyebrow) { display:none }
.booking h2 { font-size:24px }
.booking .booking-section { margin:0 }
.booking :deep(.schedule-filters) { display:grid; grid-template-columns:repeat(auto-fit,minmax(200px,1fr)) }
.booking :deep(.schedule-list) { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(280px,100%),1fr)) }
.show-history,.show-panel,.shade { display:none }
@media(max-width:1150px){
  .chat-workspace.split { grid-template-columns:230px minmax(0,1fr) }
  .show-panel { display:block }
  .split .insights-panel { display:none; position:absolute; inset:0 0 0 auto; width:min(420px,94%); z-index:4 }
  .split.show-details .insights-panel { display:flex }
  .show-details .shade { display:block }
  .shade { position:absolute; inset:0; z-index:3; background:#10283e52 }
}
@media(max-width:840px){
  .chat-workspace,.chat-workspace.split { grid-template-columns:minmax(0,1fr) }
  .show-history,.show-list .shade { display:block }
  .conversation-list { display:none; position:absolute; inset:0 auto 0 0; width:min(290px,90%); z-index:4 }
  .show-list .conversation-list { display:flex }
  .chat-heading { padding:10px; min-height:54px }
}
</style>
