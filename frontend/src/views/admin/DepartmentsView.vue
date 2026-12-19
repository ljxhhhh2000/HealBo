<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElForm,
  ElInput,
  ElMessage,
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
  description: string | null
  active: boolean
}

const departments = ref<Department[]>([])
const loading = ref(false)
const submitting = ref(false)
const deactivatingId = ref<number | null>(null)
const errorMessage = ref('')
const formRef = ref<FormInstance>()
const form = reactive({ name: '', description: '' })
const rules: FormRules = {
  name: [{ required: true, whitespace: true, message: '请输入科室名称', trigger: 'blur' }]
}

async function loadDepartments() {
  loading.value = true
  errorMessage.value = ''
  try {
    departments.value = await api<Department[]>('/admin/departments')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '科室列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function createDepartment() {
  if (!formRef.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }

  submitting.value = true
  errorMessage.value = ''
  try {
    await api<Department>('/admin/departments', {
      method: 'POST',
      body: JSON.stringify({ ...form, name: form.name.trim() })
    })
    formRef.value.resetFields()
    ElMessage.success('科室创建成功')
    await loadDepartments()
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '科室创建失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

async function deactivateDepartment(department: Department) {
  const action = department.active ? '停用' : '启用'
  if (!window.confirm('确认' + action + '科室“' + department.name + '”？已有预约记录将保留。')) return
  deactivatingId.value = department.id
  errorMessage.value = ''
  try {
    const updated = await api<Department>(`/admin/departments/${department.id}/${department.active ? 'deactivate' : 'activate'}`, { method: 'POST' })
    const index = departments.value.findIndex((item) => item.id === updated.id)
    if (index >= 0) departments.value[index] = updated
    ElMessage.success('科室已' + action + '，已有确认预约仍保留')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '科室停用失败，请稍后重试'
  } finally {
    deactivatingId.value = null
  }
}

onMounted(loadDepartments)
</script>

<template>
  <section class="admin-page" aria-labelledby="departments-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">医院基础数据</p>
        <h1 id="departments-title">科室管理</h1>
        <p class="page-description">维护可用于智能分诊和预约挂号的科室。停用后不能新增预约，已有确认预约仍保留。</p>
      </div>
      <el-button :loading="loading" @click="loadDepartments">刷新列表</el-button>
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
        <strong>新增科室</strong>
      </template>
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        class="create-form"
        @submit.prevent="createDepartment"
      >
        <div class="form-fields">
          <el-form-item label="科室名称" prop="name">
            <el-input v-model="form.name" name="name" maxlength="100" placeholder="请输入科室名称" />
          </el-form-item>
          <el-form-item label="科室说明" prop="description">
            <el-input
              v-model="form.description"
              name="description"
              type="textarea"
              :rows="3"
              maxlength="500"
              show-word-limit
              placeholder="请输入科室说明"
            />
          </el-form-item>
        </div>
        <el-form-item>
          <el-button type="primary" native-type="submit" :loading="submitting">创建科室</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="card-heading">
          <strong>科室列表</strong>
          <span>共 {{ departments.length }} 个科室</span>
        </div>
      </template>
      <el-table v-loading="loading" :data="departments" empty-text="暂无启用科室" stripe>
        <el-table-column prop="id" label="编号" width="90" />
        <el-table-column prop="name" label="科室名称" min-width="160" />
        <el-table-column prop="description" label="科室说明" min-width="260" show-overflow-tooltip />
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
              @click="deactivateDepartment(row as Department)"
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
  grid-template-columns: minmax(180px, 1fr) minmax(240px, 2fr);
  gap: 16px;
}

@media (max-width: 1280px) {
  .form-fields {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
