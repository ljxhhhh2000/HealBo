<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElForm,
  ElInput,
  ElMessage,
  ElOption,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  type FormInstance,
  type FormRules
} from 'element-plus'
import { api } from '../../api/http'

interface Department {
  id: number
  name: string
  active: boolean
}

interface Doctor {
  id: number
  departmentId: number
  name: string
  title: string | null
  specialty: string | null
  active: boolean
}

interface CreateDoctorRequest {
  departmentId: number | undefined
  name: string
  title: string
  specialty: string
}

const departments = ref<Department[]>([])
const doctors = ref<Doctor[]>([])
const loading = ref(false)
const submitting = ref(false)
const deactivatingId = ref<number | null>(null)
const errorMessage = ref('')
const formRef = ref<FormInstance>()
const form = reactive<CreateDoctorRequest>({
  departmentId: undefined,
  name: '',
  title: '',
  specialty: ''
})
const rules: FormRules = {
  departmentId: [{ required: true, message: '请选择所属科室', trigger: 'change' }],
  name: [{ required: true, whitespace: true, message: '请输入医生姓名', trigger: 'blur' }]
}
const departmentNames = computed(
  () => new Map(departments.value.map((department) => [department.id, department.name]))
)

function departmentName(departmentId: number) {
  return departmentNames.value.get(departmentId) ?? '未知科室'
}

async function loadData() {
  loading.value = true
  errorMessage.value = ''
  try {
    const [departmentList, doctorList] = await Promise.all([
      api<Department[]>('/admin/departments'),
      api<Doctor[]>('/admin/doctors')
    ])
    departments.value = departmentList
    doctors.value = doctorList
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '医生列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function createDoctor() {
  if (!formRef.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }

  submitting.value = true
  errorMessage.value = ''
  try {
    await api<Doctor>('/admin/doctors', {
      method: 'POST',
      body: JSON.stringify({ ...form, name: form.name.trim() })
    })
    formRef.value.resetFields()
    ElMessage.success('医生创建成功')
    await loadData()
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '医生创建失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

async function deactivateDoctor(doctor: Doctor) {
  const action = doctor.active ? '停用' : '启用'
  if (!window.confirm('确认' + action + '医生“' + doctor.name + '”？已有预约记录将保留。')) return
  deactivatingId.value = doctor.id
  errorMessage.value = ''
  try {
    const updated = await api<Doctor>(`/admin/doctors/${doctor.id}/${doctor.active ? 'deactivate' : 'activate'}`, { method: 'POST' })
    const index = doctors.value.findIndex((item) => item.id === updated.id)
    if (index >= 0) doctors.value[index] = updated
    ElMessage.success('医生已' + action + '，已有确认预约仍保留')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '医生停用失败，请稍后重试'
  } finally {
    deactivatingId.value = null
  }
}

onMounted(loadData)
</script>

<template>
  <section class="admin-page" aria-labelledby="doctors-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">医院基础数据</p>
        <h1 id="doctors-title">医生管理</h1>
        <p class="page-description">维护医生的科室归属、职称和专长信息。停用后不能新增预约，已有确认预约仍保留。</p>
      </div>
      <el-button :loading="loading" @click="loadData">刷新列表</el-button>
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
        <strong>新增医生</strong>
      </template>
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        class="create-form"
        @submit.prevent="createDoctor"
      >
        <div class="form-fields">
          <el-form-item label="所属科室" prop="departmentId">
            <el-select
              v-model="form.departmentId"
              name="departmentId"
              filterable
              placeholder="请选择所属科室"
            >
              <el-option
                v-for="department in departments.filter((item) => item.active)"
                :key="department.id"
                :label="department.name"
                :value="department.id"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="医生姓名" prop="name">
            <el-input v-model="form.name" name="name" maxlength="100" placeholder="请输入医生姓名" />
          </el-form-item>
          <el-form-item label="职称" prop="title">
            <el-input v-model="form.title" name="title" maxlength="100" placeholder="例如：主治医师" />
          </el-form-item>
          <el-form-item label="专长" prop="specialty">
            <el-input
              v-model="form.specialty"
              name="specialty"
              maxlength="255"
              placeholder="例如：心血管内科"
            />
          </el-form-item>
        </div>
        <el-form-item>
          <el-button type="primary" native-type="submit" :loading="submitting">创建医生</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="card-heading">
          <strong>医生列表</strong>
          <span>共 {{ doctors.length }} 名医生</span>
        </div>
      </template>
      <el-table v-loading="loading" :data="doctors" empty-text="暂无启用医生" stripe>
        <el-table-column prop="id" label="编号" width="90" />
        <el-table-column label="所属科室" min-width="150">
          <template #default="{ row }">{{ departmentName(row.departmentId) }}</template>
        </el-table-column>
        <el-table-column prop="name" label="医生姓名" min-width="140" />
        <el-table-column prop="title" label="职称" min-width="140" />
        <el-table-column prop="specialty" label="专长" min-width="180" show-overflow-tooltip />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.active ? 'success' : 'info'">
              {{ row.active ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110">
          <template #default="{ row }">
            <el-button
              :disabled="deactivatingId !== null"
              size="small"
              :loading="deactivatingId === row.id"
              @click="deactivateDoctor(row as Doctor)"
            >
              {{ row.active ? '停用' : '启用' }}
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

.page-heading {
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

.card-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.card-heading span {
  color: #667085;
  font-size: 13px;
}

.form-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

@media (max-width: 1280px) {
  .form-fields {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
