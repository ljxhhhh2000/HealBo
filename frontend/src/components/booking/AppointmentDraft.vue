<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import type { Appointment, AppointmentPreview } from '../../types/booking'

const props = withDefaults(defineProps<{
  preview: AppointmentPreview | null
  appointment?: Appointment | null
  loading?: boolean
  error?: string
}>(), {
  appointment: null,
  loading: false,
  error: ''
})

const emit = defineEmits<{
  confirm: [previewToken: string, idempotencyKey: string]
}>()

const submitting = ref(false)
const idempotencyKey = ref('')
const now = ref(Date.now())
const maxTimerDelay = 2_147_483_647
let expiryTimer: ReturnType<typeof setTimeout> | undefined
const expired = computed(() => !props.preview || Date.parse(props.preview.expiresAt) <= now.value)
const schedule = computed(() => props.preview?.schedule ?? props.appointment?.schedule ?? null)

function clearExpiryTimer() {
  if (expiryTimer !== undefined) clearTimeout(expiryTimer)
  expiryTimer = undefined
}

function scheduleExpiry() {
  if (!props.preview) return
  const delay = Date.parse(props.preview.expiresAt) - now.value
  if (!Number.isFinite(delay) || delay <= 0) return
  expiryTimer = setTimeout(() => {
    now.value = Date.now()
    if (!expired.value) scheduleExpiry()
  }, Math.min(delay, maxTimerDelay))
}

watch(() => props.preview?.expiresAt, () => {
  clearExpiryTimer()
  now.value = Date.now()
  scheduleExpiry()
}, { immediate: true })

onBeforeUnmount(clearExpiryTimer)

watch(() => props.preview?.previewToken, () => {
  idempotencyKey.value = ''
  submitting.value = false
})

function confirmAppointment() {
  const preview = props.preview
  if (!preview || props.loading || submitting.value || expired.value) return
  if (!idempotencyKey.value) idempotencyKey.value = crypto.randomUUID()
  submitting.value = true
  try {
    emit('confirm', preview.previewToken, idempotencyKey.value)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <section v-if="appointment" class="appointment-result" aria-labelledby="appointment-result-title">
    <p class="booking-eyebrow">预约结果</p>
    <h3 id="appointment-result-title">预约已确认</h3>
    <p class="appointment-number">{{ appointment.appointmentNo }}</p>
    <dl class="appointment-details">
      <div><dt>预约编号</dt><dd>{{ appointment.appointmentNo }}</dd></div>
      <div><dt>就诊时间</dt><dd>{{ appointment.startsAt }}</dd></div>
      <div><dt>门诊时段</dt><dd>{{ schedule?.workDate }} {{ schedule?.startTime }} - {{ schedule?.endTime }}</dd></div>
      <div><dt>医生</dt><dd>医生 #{{ schedule?.doctorId }}</dd></div>
      <div><dt>状态</dt><dd>已确认</dd></div>
    </dl>
    <p class="result-note">预约已写入您的预约记录。请按就诊时间提前到院，无需在线支付。</p>
  </section>

  <section v-else-if="preview" class="appointment-draft" aria-labelledby="appointment-draft-title">
    <div class="draft-heading">
      <div>
        <p class="booking-eyebrow">待患者确认</p>
        <h3 id="appointment-draft-title">预约草案</h3>
      </div>
      <span class="draft-badge">尚未提交</span>
    </div>

    <p class="draft-explanation">请核对以下信息。只有点击“确认并提交预约”后才会创建预约。</p>
    <dl class="appointment-details">
      <div><dt>就诊日期</dt><dd>{{ preview.schedule.workDate }}</dd></div>
      <div><dt>就诊时段</dt><dd>{{ preview.schedule.startTime }} - {{ preview.schedule.endTime }}</dd></div>
      <div><dt>医生</dt><dd>医生 #{{ preview.schedule.doctorId }}</dd></div>
      <div><dt>排班</dt><dd>排班 #{{ preview.schedule.id }}</dd></div>
      <div><dt>号源</dt><dd>已预约 {{ preview.schedule.bookedCount }} / {{ preview.schedule.capacity }}</dd></div>
      <div><dt>患者</dt><dd>{{ preview.patientId }}</dd></div>
      <div><dt>草案有效期</dt><dd>{{ preview.expiresAt }}</dd></div>
    </dl>

    <p v-if="expired" class="expired-note" role="alert">预览已过期，请重新选择号源。</p>
    <p v-if="error" class="booking-error" role="alert">{{ error }}</p>
    <button
      class="confirm-button"
      type="button"
      :disabled="loading || submitting || expired"
      @click="confirmAppointment"
    >
      {{ loading || submitting ? '正在提交预约…' : '确认并提交预约' }}
    </button>
    <p class="confirmation-note">提交使用服务器签发的预览令牌；本页面不收取费用。</p>
  </section>
</template>

<style scoped>
.appointment-draft,
.appointment-result {
  display: flex;
  flex-direction: column;
  gap: 13px;
  padding: 18px;
  border: 1px solid #b9d2fb;
  border-radius: 10px;
  background: #f7faff;
}

.appointment-result {
  border-color: #b7dfc5;
  background: #f5fbf7;
}

.booking-eyebrow {
  margin: 0 0 4px;
  color: #1f6feb;
  font-size: 10px;
  font-weight: 600;
  letter-spacing: .08em;
}

h3 {
  margin: 0;
  color: #172033;
  font-size: 15px;
}

.draft-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}

.draft-badge {
  padding: 4px 7px;
  border-radius: 10px;
  background: #fff3d6;
  color: #946200;
  font-size: 10px;
  white-space: nowrap;
}

.draft-explanation,
.confirmation-note,
.result-note,
.expired-note,
.booking-error {
  margin: 0;
  font-size: 11px;
  line-height: 1.6;
}

.draft-explanation,
.confirmation-note,
.result-note {
  color: #667085;
}

.appointment-details {
  display: grid;
  gap: 9px;
  margin: 0;
  padding: 12px 0;
  border-top: 1px solid #e4e9f2;
  border-bottom: 1px solid #e4e9f2;
}

.appointment-details div {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

dt {
  flex: 0 0 auto;
  color: #667085;
  font-size: 11px;
}

dd {
  min-width: 0;
  margin: 0;
  color: #25324a;
  font-size: 11px;
  text-align: right;
  overflow-wrap: anywhere;
}

.confirm-button {
  min-height: 38px;
  border: 1px solid #1f6feb;
  border-radius: 6px;
  background: #1f6feb;
  color: #fff;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}

.confirm-button:disabled {
  border-color: #d7deea;
  background: #e9edf4;
  color: #98a2b3;
  cursor: not-allowed;
}

.booking-error,
.expired-note {
  padding: 9px;
  border-radius: 6px;
  background: #fff1f0;
  color: #b42318;
}

.appointment-number {
  margin: 0;
  color: #287a46;
  font-size: 20px;
  font-weight: 700;
  letter-spacing: .04em;
}
</style>
