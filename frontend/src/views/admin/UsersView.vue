<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import {
  ElAlert,
  ElButton,
  ElCard,
  ElForm,
  ElFormItem,
  ElInput,
  ElMessage,
  ElMessageBox,
  ElOption,
  ElSelect,
  ElTable,
  ElTableColumn,
  ElTag,
  type FormInstance,
  type FormRules
} from 'element-plus'
import { validPassword, passwordHint } from '../../utils/account'
import { api } from '../../api/http'
import { normalizeUsername, usernameValidationError } from './username'

type Role = 'PATIENT' | 'ADMIN'

interface TestAccount {
  id: string
  username: string
  roles: Role[]
  enabled: boolean
}

const accounts = ref<TestAccount[]>([])
const loading = ref(false)
const submitting = ref(false)
const disablingId = ref<string | null>(null)
const errorMessage = ref('')
const formRef = ref<FormInstance>()
const form = reactive({
  username: '',
  password: '',
  role: 'ADMIN' as Role
})
const rules: FormRules = {
  username: [
    { required: true, whitespace: true, message: '请输入测试账号邮箱', trigger: 'blur' },
    {
      validator: (_rule, value: string, callback) => {
        const error = usernameValidationError(value)
        callback(error ? new Error(error) : undefined)
      },
      trigger: 'blur'
    }
  ],
  password: [
    { required: true, message: '请输入初始密码', trigger: 'blur' },
    { validator: (_rule, value, callback) => callback(validPassword(value) ? undefined : new Error(passwordHint)), trigger: 'blur' }
  ],
  role: [{ required: true, message: '请选择账号角色', trigger: 'change' }]
}

async function loadAccounts() {
  loading.value = true
  errorMessage.value = ''
  try {
    accounts.value = await api<TestAccount[]>('/admin/accounts')
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '测试账号列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function createAccount() {
  if (!formRef.value || submitting.value) return
  form.username = normalizeUsername(form.username)
  try {
    await formRef.value.validate()
  } catch {
    return
  }

  submitting.value = true
  errorMessage.value = ''
  try {
    await api<TestAccount>('/admin/accounts', {
      method: 'POST',
      body: JSON.stringify({ ...form })
    })
    formRef.value.resetFields()
    ElMessage.success('测试账号创建成功')
    await loadAccounts()
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '测试账号创建失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

async function confirmDisable(account: TestAccount) {
  if (disablingId.value) return
  const action = account.enabled ? '禁用' : '启用'
  try {
    await ElMessageBox.confirm(
      `确定${action}测试账号“${account.username}”吗？`,
      action + '确认',
      {
        confirmButtonText: action,
        cancelButtonText: '取消',
        type: 'warning'
      }
    )
  } catch {
    return
  }

  disablingId.value = account.id
  errorMessage.value = ''
  try {
    await api<TestAccount>(`/admin/accounts/${encodeURIComponent(account.id)}/${account.enabled ? 'disable' : 'enable'}`, {
      method: 'POST'
    })
    ElMessage.success('测试账号已' + action)
    await loadAccounts()
  } catch (error) {
    errorMessage.value = error instanceof Error ? error.message : '账号状态更新失败，请稍后重试'
  } finally {
    disablingId.value = null
  }
}

onMounted(loadAccounts)
</script>

<template>
  <section class="admin-page" aria-labelledby="users-title">
    <header class="page-heading">
      <div>
        <p class="eyebrow">测试环境管理</p>
        <h1 id="users-title">测试账号管理</h1>
        <p class="page-description">创建、查看和禁用合成测试账号，请勿录入真实患者信息。</p>
      </div>
      <el-button :loading="loading" @click="loadAccounts">刷新列表</el-button>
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
        <strong>新增测试账号</strong>
      </template>
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        class="create-form"
        @submit.prevent="createAccount"
      >
        <div class="form-fields">
          <el-form-item label="邮箱" prop="username">
            <el-input
              v-model="form.username"
              name="username"
              placeholder="请输入邮箱"
              autocomplete="off"
            />
          </el-form-item>
          <el-form-item label="初始密码" prop="password">
            <el-input
              v-model="form.password"
              name="password"
              type="password"
              show-password
              :placeholder="passwordHint"
              autocomplete="new-password"
            />
          </el-form-item>
          <el-form-item label="角色" prop="role">
            <el-select v-model="form.role" name="role" placeholder="请选择账号角色">
              <el-option label="患者（PATIENT）" value="PATIENT" />
              <el-option label="管理员（ADMIN）" value="ADMIN" />
            </el-select>
          </el-form-item>
        </div>
        <el-form-item>
          <el-button type="primary" native-type="submit" :loading="submitting">创建测试账号</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <el-card shadow="never" class="admin-card">
      <template #header>
        <div class="card-heading">
          <strong>测试账号列表</strong>
          <span>共 {{ accounts.length }} 个账号</span>
        </div>
      </template>
      <el-table v-loading="loading" :data="accounts" empty-text="暂无测试账号" stripe>
        <el-table-column prop="id" label="账号编号" min-width="220" show-overflow-tooltip />
        <el-table-column prop="username" label="登录账号" min-width="160" />
        <el-table-column label="角色" min-width="140">
          <template #default="{ row }">
            <el-tag v-for="role in row.roles" :key="role" :type="role === 'ADMIN' ? 'warning' : 'info'">
              {{ role }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'">
              {{ row.enabled ? '启用' : '已禁用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="row.roles.includes('PATIENT')"
              type="danger"
              plain
              :loading="disablingId === row.id"
              :disabled="disablingId !== null"
              @click="confirmDisable(row as TestAccount)"
            >
              {{ row.enabled ? '禁用' : '启用' }}
            </el-button>
            <span v-else class="disabled-action">—</span>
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
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.disabled-action {
  color: #98a2b3;
  font-size: 13px;
}

@media (max-width: 1280px) {
  .form-fields {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
