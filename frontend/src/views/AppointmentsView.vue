<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElAlert, ElButton, ElCard, ElDialog, ElEmpty, ElMessage } from 'element-plus'
import { api } from '../api/http'
import { cancelAppointment, listAppointments } from '../api/booking'
import AppointmentStatusBadge from '../components/booking/AppointmentStatusBadge.vue'
import type { Appointment } from '../types/booking'
import { appointmentStartTime, canCancelAppointment, isPastAppointment } from '../utils/appointmentTime.mjs'

interface Doctor {
  id: number
  departmentId: number
  name: string
  title: string | null
}

interface Department {
  id: number
  name: string
}

const appointments = ref<Appointment[]>([])
const doctors = ref<Doctor[]>([])
const departments = ref<Department[]>([])
const loading = ref(false)
const submitting = ref(false)
const listError = ref('')
const metadataError = ref('')
const cancellationError = ref('')
const dialogVisible = ref(false)
const selectedAppointment = ref<Appointment | null>(null)
const cancellationKey = ref('')
const now = ref(Date.now())
let listVersion = 0
let clockTimer: number | undefined

const doctorNames = computed(() => new Map(doctors.value.map((doctor) => [doctor.id, doctor])))
const departmentNames = computed(() => new Map(departments.value.map((department) => [department.id, department.name])))
const confirmed = computed(() => appointments.value.filter((appointment) => appointment.status === 'CONFIRMED'))
const upcoming = computed(() => confirmed.value
  .filter((appointment) => !isPastAppointment(appointment.startsAt, now.value))
  .sort((left, right) => appointmentStartTime(left.startsAt) - appointmentStartTime(right.startsAt)))
const historical = computed(() => confirmed.value
  .filter((appointment) => isPastAppointment(appointment.startsAt, now.value))
  .sort((left, right) => appointmentStartTime(right.startsAt) - appointmentStartTime(left.startsAt)))
const cancelled = computed(() => appointments.value
  .filter((appointment) => appointment.status === 'CANCELLED')
  .sort((left, right) => (right.cancelledAt ?? right.createdAt).localeCompare(left.cancelledAt ?? left.createdAt)))

function canCancel(appointment: Appointment) {
  return canCancelAppointment(appointment.status, appointment.startsAt, now.value)
}

function doctorName(appointment: Appointment) {
  return appointment.schedule.doctorName ?? doctorNames.value.get(appointment.schedule.doctorId)?.name ?? `医生 #${appointment.schedule.doctorId}`
}

function departmentName(appointment: Appointment) {
  if (appointment.schedule.departmentName) return appointment.schedule.departmentName
  const doctor = doctorNames.value.get(appointment.schedule.doctorId)
  return doctor ? departmentNames.value.get(doctor.departmentId) ?? `科室 #${doctor.departmentId}` : '科室信息暂时不可用'
}

async function loadAppointments() {
  const version = ++listVersion
  loading.value = true
  listError.value = ''
  try {
    const result = await listAppointments()
    if (version === listVersion) appointments.value = result
  } catch (error) {
    if (version !== listVersion) return
    listError.value = error instanceof Error ? error.message : '预约列表加载失败，请稍后重试'
  } finally {
    if (version === listVersion) loading.value = false
  }
}

async function loadMetadata() {
  const [doctorResult, departmentResult] = await Promise.allSettled([
    api<Doctor[]>('/doctors'),
    api<Department[]>('/departments')
  ])
  if (doctorResult.status === 'fulfilled') doctors.value = doctorResult.value
  if (departmentResult.status === 'fulfilled') departments.value = departmentResult.value
  if (doctorResult.status === 'rejected' || departmentResult.status === 'rejected') {
    metadataError.value = '医生和科室信息暂时不可用，预约记录仍可查看'
  }
}

function openCancellation(appointment: Appointment) {
  selectedAppointment.value = appointment
  cancellationKey.value = crypto.randomUUID()
  cancellationError.value = ''
  dialogVisible.value = true
}

function closeCancellation() {
  dialogVisible.value = false
  selectedAppointment.value = null
  cancellationKey.value = ''
  cancellationError.value = ''
}

async function confirmCancellation() {
  const appointment = selectedAppointment.value
  if (!appointment || !cancellationKey.value || submitting.value || !canCancel(appointment)) return

  submitting.value = true
  cancellationError.value = ''
  try {
    const cancelled = await cancelAppointment(appointment.id, cancellationKey.value)
    listVersion++
    appointments.value = appointments.value.map(item => item.id === appointment.id ? cancelled : item)
    closeCancellation()
    ElMessage.success('预约已取消')
    await loadAppointments()
    if (listError.value) listError.value = '预约已取消，列表暂未同步，请稍后刷新'
  } catch (error) {
    cancellationError.value = error instanceof Error ? error.message : '预约取消失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  clockTimer = window.setInterval(() => {
    now.value = Date.now()
  }, 30_000)
  void loadAppointments()
  void loadMetadata()
})

onUnmounted(() => {
  if (clockTimer !== undefined) window.clearInterval(clockTimer)
})
</script>

<template>
  <section class="appointments-page" aria-labelledby="appointments-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">预约管理</p>
        <h1 id="appointments-title">我的预约</h1>
        <p class="page-description">查看即将就诊、历史预约和已取消记录。预约开始后不可取消。</p>
      </div>
      <div><el-button :loading="loading" @click="loadAppointments">刷新预约</el-button>
        <el-button type="primary" @click="$router.push('/booking')">预约挂号</el-button></div>
    </header>

    <el-alert v-if="listError" class="error-alert" :title="listError" type="error" show-icon :closable="false" />
    <el-alert v-if="metadataError" class="error-alert" :title="metadataError" type="warning" show-icon :closable="false" />
    <el-alert v-if="cancellationError" class="error-alert" :title="cancellationError" type="error" show-icon :closable="false" />

    <div v-if="!appointments.length" class="empty-appointments" role="status">
      <p v-if="loading">正在加载预约…</p>
      <el-empty v-else-if="!listError" description="还没有预约。选择科室和日期，就能查看可预约的医生。" :image-size="100">
        <el-button type="primary" plain @click="$router.push('/booking')">查看号源</el-button>
      </el-empty>
    </div>
    <section v-for="group in [
      { key: 'upcoming', title: '即将就诊', items: upcoming },
      { key: 'historical', title: '历史预约', items: historical },
      { key: 'cancelled', title: '已取消预约', items: cancelled }
    ].filter(group => group.items.length)" :key="group.key" class="appointment-section" :aria-labelledby="`${group.key}-title`">
      <div class="section-heading">
        <h2 :id="`${group.key}-title`">{{ group.title }}</h2>
        <span>{{ group.items.length }} 条</span>
      </div>
      <div class="appointment-grid">
        <el-card v-for="appointment in group.items" :key="appointment.id" shadow="never" class="appointment-card">
          <div class="card-topline">
            <strong>{{ doctorName(appointment) }}</strong>
            <AppointmentStatusBadge :status="appointment.status" />
          </div>
          <p class="department">{{ departmentName(appointment) }}</p>
          <p v-if="appointment.schedule.status === 'CLOSED' && group.key === 'upcoming'" class="closed" role="alert">
            该时段已停诊。预约记录已保留，请联系院方确认安排。
          </p>
          <dl class="appointment-details">
            <div><dt>就诊日期</dt><dd>{{ appointment.schedule.workDate }}</dd></div>
            <div><dt>就诊时段</dt><dd>{{ appointment.schedule.startTime }} - {{ appointment.schedule.endTime }}</dd></div>
            <div class="appointment-number"><dt>预约编号</dt><dd>{{ appointment.appointmentNo }}</dd></div>
          </dl>
          <div v-if="canCancel(appointment)" class="card-actions">
            <el-button type="danger" plain @click="openCancellation(appointment)">取消预约</el-button>
          </div>
          <p v-else-if="group.key === 'historical'" class="readonly-note">预约已开始或结束，仅可查看</p>
        </el-card>
      </div>
    </section>

    <el-dialog :close-on-click-modal="!submitting" :close-on-press-escape="!submitting" :show-close="!submitting" v-model="dialogVisible" title="确认取消预约" width="480px" destroy-on-close>
      <template v-if="selectedAppointment">
        <p>确认取消以下预约吗？取消后号源将释放，此操作不可撤销。</p>
        <dl class="confirmation-details">
          <div><dt>医生</dt><dd>{{ doctorName(selectedAppointment) }}</dd></div>
          <div><dt>时间</dt><dd>{{ selectedAppointment.schedule.workDate }} {{ selectedAppointment.schedule.startTime }}</dd></div>
          <div><dt>预约编号</dt><dd>{{ selectedAppointment.appointmentNo }}</dd></div>
        </dl>
        <el-alert v-if="cancellationError" :title="cancellationError" type="error" show-icon :closable="false" />
      </template>
      <template #footer>
        <el-button :disabled="submitting" @click="closeCancellation">保留预约</el-button>
        <el-button type="danger" :loading="submitting" :disabled="!selectedAppointment || !canCancel(selectedAppointment)" @click="confirmCancellation">确认取消预约</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.empty-appointments { text-align:center; padding: 36px 16px; background:#fff; border:1px solid var(--line); border-radius:16px }
.closed { color:#974411; background:#fff3e2; padding:12px; line-height:1.65; border-radius:10px }
.appointments-page { max-width:1180px; margin:auto; padding:clamp(16px,3vw,40px); display: flex; flex-direction: column; gap: 26px; }
.page-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.eyebrow { margin: 0 0 6px; color: #1f6feb; font-size: 12px; font-weight: 600; letter-spacing: .08em; }
h1 { margin: 0; color: #172033; font-size: 24px; }
.page-description { margin: 8px 0 0; color: #667085; font-size: 14px; }
.error-alert { margin: 0; }
.appointment-section { display: flex; flex-direction: column; gap: 12px; }
.section-heading { display: flex; align-items: center; justify-content: space-between; }
.section-heading h2 { margin: 0; color: #172033; font-size: 17px; }
.section-heading span { color: #667085; font-size: 13px; }
.appointment-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 14px; }
.appointment-card { border-radius: 10px; }
.card-topline { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.card-topline strong { color: #172033; font-size: 17px; }
.department { margin: 6px 0 16px; color: #667085; font-size: 13px; }
.appointment-details, .confirmation-details { display: grid; gap: 10px; margin: 0; }
.appointment-details > div, .confirmation-details > div { display: flex; justify-content: space-between; gap: 16px; }
dt { color: #667085; }
dd { margin: 0; color: #172033; text-align: right; overflow-wrap: anywhere; }
.appointment-number { padding-top: 10px; border-top: 1px solid #eef1f6; }
.card-actions { display: flex; justify-content: flex-end; margin-top: 16px; }
.readonly-note { margin: 14px 0 0; color: #98a2b3; font-size: 12px; }
.confirmation-details { margin: 16px 0; }
@media (max-width: 760px) {
  .page-heading { align-items: flex-start; flex-direction: column; }
  .appointment-grid { grid-template-columns: 1fr; }
}
</style>
