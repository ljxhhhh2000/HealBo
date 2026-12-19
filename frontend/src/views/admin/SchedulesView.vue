<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElDatePicker,
  ElForm,
  ElFormItem,
  ElInputNumber,
  ElMessage,
  ElOption,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  ElTimePicker,
  type FormInstance,
  type FormRules
} from 'element-plus'
import { api } from '../../api/http'

interface Doctor {
  id: number
  name: string
  title: string | null
  active: boolean
}

interface Schedule {
  id: number
  doctorId: number
  workDate: string
  startTime: string
  endTime: string
  capacity: number
  bookedCount: number
  status: 'OPEN' | 'FULL' | 'CLOSED'
}

interface ScheduleForm {
  doctorId: number | undefined
  workDate: string
  startTime: string
  endTime: string
  capacity: number
}

const doctors = ref<Doctor[]>([])
const schedules = ref<Schedule[]>([])
const loading = ref(false)
const submitting = ref(false)
const closingScheduleId = ref<number | null>(null)
const errorMessage = ref('')
const formRef = ref<FormInstance>()

function localDate(date = new Date()) {
  const offset = date.getTimezoneOffset()
  return new Date(date.getTime() - offset * 60_000).toISOString().slice(0, 10)
}

const form = reactive<ScheduleForm>({
  doctorId: undefined,
  workDate: localDate(),
  startTime: '09:00',
  endTime: '10:00',
  capacity: 5
})

const rules: FormRules = {
  doctorId: [{ required: true, message: '请选择医生', trigger: 'change' }],
  workDate: [{ required: true, message: '请选择排班日期', trigger: 'change' }],
  startTime: [{ required: true, message: '请选择开始时间', trigger: 'change' }],
  endTime: [
    { required: true, message: '请选择结束时间', trigger: 'change' },
    {
      validator: (_rule, _value, callback) => {
        if (!form.startTime || !form.endTime || form.endTime <= form.startTime) {
          callback(new Error('结束时间必须晚于开始时间'))
          return
        }
        callback()
      },
      trigger: 'change'
    }
  ],
  capacity: [
    { required: true, message: '请输入总名额', trigger: 'blur' },
    { type: 'number', min: 1, message: '总名额必须大于 0', trigger: 'blur' }
  ]
}

const statusLabels: Record<Schedule['status'], string> = {
  OPEN: '开放',
  FULL: '已满',
  CLOSED: '停诊'
}

const statusTypes: Record<Schedule['status'], 'success' | 'warning' | 'info'> = {
  OPEN: 'success',
  FULL: 'warning',
  CLOSED: 'info'
}

const doctorNames = computed(
  () => new Map(doctors.value.map((doctor) => [doctor.id, doctor.name]))
)

function doctorName(doctorId: number) {
  return doctorNames.value.get(doctorId) ?? `医生 #${doctorId}`
}

function isPastDate(date: Date) {
  return localDate(date) < localDate()
}

function statusLabel(status: string) {
  return statusLabels[status as Schedule['status']] ?? status
}

function statusType(status: string): 'success' | 'warning' | 'info' {
  return statusTypes[status as Schedule['status']] ?? 'info'
}

function displayTime(value: string) {
  return value.slice(0, 5)
}

function validateContext() {
  if (form.doctorId === undefined || !form.workDate) {
    errorMessage.value = '请先选择医生和排班日期'
    return false
  }
  return true
}

async function loadDoctors() {
  try {
    doctors.value = await api<Doctor[]>('/admin/doctors')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '医生列表加载失败，请稍后重试'
  }
}

let queryVersion = 0
watch([() => form.doctorId, () => form.workDate], () => {
  queryVersion++
  schedules.value = []
  loading.value = false
  errorMessage.value = ''
}, { flush:'sync' })

async function loadSchedules() {
  if (!validateContext()) return
  const version = ++queryVersion
  loading.value = true
  errorMessage.value = ''
  try {
    const query = new URLSearchParams({
      doctorId: String(form.doctorId),
      date: form.workDate
    })
    const result = await api<Schedule[]>(`/admin/schedules?${query.toString()}`)
    if (version === queryVersion) schedules.value = result
  } catch (error) {
    if (version !== queryVersion) return
    errorMessage.value = error instanceof Error ? error.message : '排班列表加载失败，请稍后重试'
  } finally {
    if (version === queryVersion) loading.value = false
  }
}

async function createSchedule() {
  if (!formRef.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  if (!validateContext()) return

  submitting.value = true
  errorMessage.value = ''
  try {
    await api<Schedule>('/admin/schedules', {
      method: 'POST',
      body: JSON.stringify({
        doctorId: form.doctorId,
        workDate: form.workDate,
        startTime: form.startTime,
        endTime: form.endTime,
        capacity: form.capacity
      })
    })
    ElMessage.success('排班创建成功')
    formRef.value.clearValidate()
    await loadSchedules()
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '排班创建失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

async function closeSchedule(schedule: Schedule) {
  if (closingScheduleId.value !== null || loading.value || schedule.doctorId !== form.doctorId || schedule.workDate !== form.workDate) return
  if (!window.confirm('确认停诊？' + doctorName(schedule.doctorId) + ' · ' + schedule.workDate + ' ' + schedule.startTime + '–' + schedule.endTime
    + '，已有 ' + schedule.bookedCount + ' 人预约。停诊后请联系已预约患者。')) return
  closingScheduleId.value = schedule.id
  errorMessage.value = ''
  try {
    const closed = await api<Schedule>(`/admin/schedules/${schedule.id}/close`, { method: 'POST' })
    const index = schedules.value.findIndex((item) => item.id === closed.id)
    if (index >= 0) schedules.value[index] = closed
    ElMessage.success('排班已停诊，已有确认预约仍保留')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '停诊失败，请稍后重试'
  } finally {
    closingScheduleId.value = null
  }
}

onMounted(loadDoctors)
</script>

<template>
  <section class="admin-page" aria-labelledby="schedules-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">预约基础数据</p>
        <h1 id="schedules-title">排班管理</h1>
        <p class="page-description">维护医生号源日期、时段、总名额和已占名额。停诊后已有确认预约仍保留，但不能预览或新增预约。</p>
      </div>
      <el-button :loading="loading" @click="loadSchedules">刷新排班</el-button>
    </header>

    <el-alert
      v-if="errorMessage"
      class="error-alert"
      :title="errorMessage"
      type="error"
      show-icon
      :closable="false"
    />

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="card-heading">
          <strong>新增排班</strong>
          <span>总名额必须大于 0，结束时间必须晚于开始时间</span>
        </div>
      </template>
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        class="create-form"
        @submit.prevent="createSchedule"
      >
        <div class="form-fields">
          <el-form-item label="医生" prop="doctorId">
            <el-select
              v-model="form.doctorId"
              filterable
              placeholder="请选择启用医生"
              :loading="loading && doctors.length === 0"
            >
              <el-option
                v-for="doctor in doctors.filter((item) => item.active)"
                :key="doctor.id"
                :label="`${doctor.name}${doctor.title ? ` · ${doctor.title}` : ''}`"
                :value="doctor.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="排班日期" prop="workDate">
            <el-date-picker
              v-model="form.workDate"
              type="date"
              value-format="YYYY-MM-DD"
              format="YYYY-MM-DD"
              placeholder="请选择今天或未来日期"
              :disabled-date="isPastDate"
            />
          </el-form-item>
          <el-form-item label="开始时间" prop="startTime">
            <el-time-picker
              v-model="form.startTime"
              type="time"
              value-format="HH:mm"
              format="HH:mm"
              placeholder="请选择开始时间"
            />
          </el-form-item>
          <el-form-item label="结束时间" prop="endTime">
            <el-time-picker
              v-model="form.endTime"
              type="time"
              value-format="HH:mm"
              format="HH:mm"
              placeholder="请选择结束时间"
            />
          </el-form-item>
          <el-form-item label="总名额" prop="capacity">
            <el-input-number
              v-model="form.capacity"
              :min="1"
              :precision="0"
              :step="1"
              placeholder="请输入总名额"
            />
          </el-form-item>
        </div>
        <div class="form-actions">
          <el-button :disabled="form.doctorId === undefined" @click="loadSchedules">
            查询排班
          </el-button>
          <el-button
            type="primary"
            native-type="button"
            :loading="submitting"
            @click="createSchedule"
          >
            创建排班
          </el-button>
        </div>
      </el-form>
    </el-card>

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="card-heading">
          <strong>排班列表</strong>
          <span>{{ form.doctorId ? doctorName(form.doctorId) : '请选择医生' }} · {{ form.workDate }}</span>
        </div>
      </template>
      <el-table v-loading="loading" :data="schedules" empty-text="暂无排班，请调整查询条件" stripe>
        <el-table-column prop="id" label="编号" width="90" />
        <el-table-column label="医生" min-width="140">
          <template #default="{ row }">{{ doctorName(row.doctorId) }}</template>
        </el-table-column>
        <el-table-column label="日期" min-width="130">
          <template #default="{ row }">{{ row.workDate }}</template>
        </el-table-column>
        <el-table-column label="时段" min-width="150">
          <template #default="{ row }">
            {{ displayTime(row.startTime) }} - {{ displayTime(row.endTime) }}
          </template>
        </el-table-column>
        <el-table-column label="总名额" width="100">
          <template #default="{ row }">{{ row.capacity }}</template>
        </el-table-column>
        <el-table-column label="已占名额" width="110">
          <template #default="{ row }">{{ row.bookedCount }}</template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button
              v-if="row.status !== 'CLOSED'"
              size="small"
              :loading="closingScheduleId === row.id"
              @click="closeSchedule(row as Schedule)"
            >
              停诊
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </section>
</template>

<style scoped>
.admin-page {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.page-heading,
.card-heading,
.form-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.eyebrow {
  margin: 0 0 6px;
  color: #1f6feb;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.08em;
}

h1 {
  margin: 0;
  color: #172033;
  font-size: 24px;
}

.page-description {
  margin: 8px 0 0;
  color: #667085;
  font-size: 14px;
}

.error-alert {
  margin: 0;
}

.admin-card {
  border-radius: 10px;
}

.card-heading span {
  color: #667085;
  font-size: 13px;
}

.form-fields {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.form-actions {
  justify-content: flex-end;
  margin-top: 8px;
}

@media (max-width: 1280px) {
  .form-fields {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .form-fields {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
