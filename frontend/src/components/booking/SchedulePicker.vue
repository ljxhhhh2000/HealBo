<script setup lang="ts">
import { ref, watch } from 'vue'
import { listBookableSchedules } from '../../api/booking'
import type { Department } from '../../types/ai'
import type { BookingSchedule } from '../../types/booking'

const props = withDefaults(defineProps<{
  departments: Department[]
  departmentId?: number | null
  disabled?: boolean
}>(), {
  departmentId: null,
  disabled: false
})

const departmentId = defineModel<number | null>('departmentId', { default: null })
const emit = defineEmits<{
  select: [schedule: BookingSchedule | null]
}>()

const workDate = ref(localToday())
const schedules = ref<BookingSchedule[]>([])
const loading = ref(false)
const errorMessage = ref('')
let queryVersion = 0

const remaining = (schedule: BookingSchedule) => schedule.capacity - schedule.bookedCount

function localToday() {
  const today = new Date()
  const offset = today.getTimezoneOffset() * 60_000
  return new Date(today.getTime() - offset).toISOString().slice(0, 10)
}

function clearSchedules() {
  queryVersion += 1
  loading.value = false
  schedules.value = []
  errorMessage.value = ''
  emit('select', null)
}

watch(departmentId, clearSchedules)
watch(workDate, clearSchedules)

async function querySchedules() {
  const selectedDepartmentId = departmentId.value
  if (!selectedDepartmentId) {
    errorMessage.value = '请先选择科室'
    return
  }
  if (!workDate.value) {
    errorMessage.value = '请选择就诊日期'
    return
  }

  const version = ++queryVersion
  loading.value = true
  errorMessage.value = ''
  schedules.value = []
  emit('select', null)
  try {
    const result = await listBookableSchedules(selectedDepartmentId, workDate.value)
    if (version !== queryVersion) return
    schedules.value = result
  } catch (error) {
    if (version !== queryVersion) return
    errorMessage.value = error instanceof Error ? error.message : '号源查询失败，请稍后重试'
  } finally {
    if (version === queryVersion) loading.value = false
  }
}

function selectSchedule(schedule: BookingSchedule) {
  if (!props.disabled && !loading.value) emit('select', schedule)
}
</script>

<template>
  <section class="schedule-picker" aria-labelledby="schedule-picker-title">
    <div class="booking-section-heading">
      <div>
        <p class="booking-eyebrow">预约挂号</p>
        <h3 id="schedule-picker-title">选择号源</h3>
      </div>
      <span class="safe-label">仅查询，不占号</span>
    </div>

    <div class="schedule-filters">
      <label>
        <span>预约科室</span>
        <select v-model="departmentId" aria-label="预约科室" :disabled="disabled">
          <option :value="null" disabled>请选择科室</option>
          <option v-for="department in departments" :key="department.id" :value="department.id">
            {{ department.name }}
          </option>
        </select>
      </label>
      <label>
        <span>就诊日期</span>
        <input v-model="workDate" type="date" aria-label="就诊日期" :disabled="disabled" />
      </label>
    </div>

    <button
      class="query-button"
      type="button"
      :disabled="disabled || loading"
      @click="querySchedules"
    >
      {{ loading ? '正在查询号源…' : '查询号源' }}
    </button>

    <p v-if="errorMessage" class="booking-error" role="alert">{{ errorMessage }}</p>
    <div v-else-if="!loading && schedules.length === 0" class="schedule-empty">
      暂无已查询号源。请选择科室和日期后查询。
    </div>

    <ul v-if="schedules.length" class="schedule-list" aria-label="可预约号源">
      <li v-for="schedule in schedules" :key="schedule.id">
        <div class="schedule-copy">
          <strong>{{ schedule.startTime }} - {{ schedule.endTime }}</strong>
          <span>医生 #{{ schedule.doctorId }} · 排班 #{{ schedule.id }}</span>
          <small>已预约 {{ schedule.bookedCount }} / {{ schedule.capacity }} · 剩余 {{ remaining(schedule) }} 个号源</small>
        </div>
        <button
          type="button"
          :disabled="disabled || loading || remaining(schedule) <= 0"
          :aria-label="`选择 ${schedule.startTime} 号源`"
          @click="selectSchedule(schedule)"
        >
          选择
        </button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.schedule-picker {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding: 18px;
  border: 1px solid #e4e9f2;
  border-radius: 10px;
  background: #fafbfd;
}

.booking-section-heading,
.schedule-copy {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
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

.safe-label {
  padding: 4px 7px;
  border-radius: 10px;
  background: #eef7f0;
  color: #287a46;
  font-size: 10px;
  white-space: nowrap;
}

.schedule-filters {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 10px;
}

.schedule-filters label {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: 6px;
  color: #667085;
  font-size: 11px;
}

select,
input {
  width: 100%;
  min-width: 0;
  height: 34px;
  padding: 0 8px;
  border: 1px solid #d7deea;
  border-radius: 6px;
  background: #fff;
  color: #25324a;
  font-size: 12px;
}

button {
  min-height: 34px;
  padding: 0 12px;
  border: 1px solid #1f6feb;
  border-radius: 6px;
  background: #1f6feb;
  color: #fff;
  font-size: 12px;
  cursor: pointer;
}

button:disabled {
  border-color: #d7deea;
  background: #e9edf4;
  color: #98a2b3;
  cursor: not-allowed;
}

.query-button {
  width: 100%;
}

.booking-error,
.schedule-empty {
  margin: 0;
  padding: 10px;
  border-radius: 6px;
  background: #fff1f0;
  color: #b42318;
  font-size: 12px;
  line-height: 1.5;
}

.schedule-empty {
  background: #f2f4f7;
  color: #667085;
}

.schedule-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.schedule-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 11px;
  border: 1px solid #e4e9f2;
  border-radius: 7px;
  background: #fff;
}

.schedule-copy {
  min-width: 0;
  flex: 1;
  flex-direction: column;
  gap: 4px;
}

.schedule-copy strong {
  color: #172033;
  font-size: 13px;
}

.schedule-copy span,
.schedule-copy small {
  color: #667085;
  font-size: 10px;
  overflow-wrap: anywhere;
}

.schedule-copy small {
  color: #287a46;
}

.schedule-list button {
  flex: 0 0 auto;
  border-color: #b9d2fb;
  background: #eef5ff;
  color: #1f6feb;
}
</style>
