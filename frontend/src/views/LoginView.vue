<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, type FormRules } from 'element-plus'
import { api } from '../api/http'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const loading = ref(false)
const loginForm = reactive({
  username: '',
  password: ''
})

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

async function handleSubmit() {
  if (loading.value) return

  loading.value = true
  try {
    await api('/auth/csrf')
    await auth.login(loginForm.username, loginForm.password)
    const requestedRedirect = route.query.redirect
    const redirect = typeof requestedRedirect === 'string'
      && requestedRedirect.startsWith('/')
      && !requestedRedirect.startsWith('//')
      ? requestedRedirect
      : '/'
    await router.replace(redirect)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '登录失败，请稍后重试')
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <main class="login-page">
    <section class="login-panel" aria-labelledby="login-title">
      <div class="brand-mark">H</div>
      <p class="eyebrow">HEALBO DESKTOP</p>
      <h1 id="login-title">登录 Healbo</h1>
      <p class="login-intro">使用测试账号进入桌面工作台。</p>

      <el-form
        :model="loginForm"
        :rules="rules"
        label-position="top"
        class="login-form"
        @submit.prevent="handleSubmit"
      >
        <el-form-item label="用户名" prop="username">
          <el-input
            v-model="loginForm.username"
            name="username"
            autocomplete="username"
            placeholder="请输入用户名"
          />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input
            v-model="loginForm.password"
            name="password"
            type="password"
            autocomplete="current-password"
            placeholder="请输入密码"
            show-password
          />
        </el-form-item>
        <el-button
          type="primary"
          size="large"
          class="login-button"
          native-type="submit"
          :loading="loading"
        >
          登录
        </el-button>
      </el-form>
    </section>
  </main>
</template>

<style scoped>
.login-page {
  display: grid;
  min-width: 960px;
  min-height: 100vh;
  place-items: center;
  background: #f4f7fb;
}

.login-panel {
  width: 420px;
  padding: 40px;
  border: 1px solid #e4e9f2;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 16px 48px rgb(31 45 61 / 8%);
}

.brand-mark {
  display: grid;
  width: 44px;
  height: 44px;
  place-items: center;
  border-radius: 10px;
  background: #1f6feb;
  color: #fff;
  font-size: 24px;
  font-weight: 700;
}

.eyebrow {
  margin: 24px 0 8px;
  color: #1f6feb;
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.12em;
}

h1 {
  margin: 0;
  color: #172033;
  font-size: 28px;
}

.login-intro {
  margin: 12px 0 28px;
  color: #667085;
}

.login-button {
  width: 100%;
  margin-top: 8px;
}
</style>
