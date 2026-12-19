<script setup lang="ts">
import { nextTick, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { passwordHint, validPassword } from '../utils/account'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const loading = ref(false)
const loginForm = reactive({
  username: '',
  password: ''
})

const registering = ref(false)
const phone = ref(false)
const recovery = ref(false)
const accountInput = ref<{ focus(): void }>()

async function switchForm(method: boolean) {
  if (method) phone.value = !phone.value
  else registering.value = !registering.value
  loginForm.username = ''
  loginForm.password = ''
  recovery.value = false
  await nextTick()
  accountInput.value?.focus()
}

async function handleSubmit() {
  if (loading.value) return

  loading.value = true
  try {
    if (registering.value && !validPassword(loginForm.password)) {
      ElMessage.error(passwordHint)
      return
    }
    await auth.login((phone.value ? '+86' : '') + loginForm.username, loginForm.password, registering.value)
    const requestedRedirect = route.query.redirect
    const redirect = typeof requestedRedirect === 'string'
      && requestedRedirect.startsWith('/')
      && !requestedRedirect.startsWith('//')
      && !requestedRedirect.includes(String.fromCharCode(92))
      && !!router.resolve(requestedRedirect).name && router.resolve(requestedRedirect).name !== 'login'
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
      <div class="brand-mark"><svg width="30" height="30" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linejoin="round" stroke-linecap="round"><path d="M2 12h5l3-8 4 16 3-8h5"/></svg></div>
      <p class="eyebrow">智医宝 · HEALBO</p>
      <h1 id="login-title">{{ registering ? '患者注册' : '登录 Healbo' }}</h1>
      <p class="login-intro">{{ registering ? passwordHint : '使用邮箱或手机号登录。' }}</p>

      <el-form
        :model="loginForm"
        label-position="top"
        class="login-form"
        @submit.prevent="handleSubmit"
      >
        <el-form-item :label="phone ? '手机号' : '邮箱'" prop="username">
          <el-input
            v-model="loginForm.username"
            name="username"
            autocomplete="username"
            ref="accountInput" required
            :type="phone ? 'tel' : 'email'"
            :pattern="phone ? '[0-9]{11}' : undefined"
            :maxlength="phone ? 11 : 254"
          ><template v-if="phone" #prepend>+86</template></el-input>
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input
            v-model="loginForm.password"
            name="password"
            type="password"
            :autocomplete="registering ? 'new-password' : 'current-password'" required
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
          {{ registering ? '注册并登录' : '登录' }}
        </el-button>
      </el-form>
      <div class="actions">
        <el-button link :disabled="loading" @click="switchForm(true)">切换{{ phone ? '邮箱' : '手机号' }}{{ registering ? '注册' : '登录' }}</el-button>
        <el-button link :disabled="loading" @click="switchForm(false)">{{ registering ? '返回登录' : '患者注册' }}</el-button>
        <el-button v-if="!registering" link @click="recovery = true">忘记密码</el-button>
      </div>
      <p v-if="recovery" role="status">如需找回密码，请联系院方工作人员</p>
    </section>
  </main>
</template>

<style scoped>
.login-page {
  display: grid;
  padding:24px 14px;
  min-height: 100vh;
  place-items: center;
  background:radial-gradient(ellipse at 20% 5%,#def5ef,transparent 60%),#f4f7fb;
}

.login-panel {
  width:min(100%,448px);
  padding:clamp(22px,4vw,42px);
  border: 1px solid #e4e9f2;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 16px 48px rgb(31 45 61 / 8%);
}

.login-form :deep(.el-input__wrapper) { min-height:42px }
.actions { display: flex; flex-wrap:wrap; gap:5px; justify-content: space-between; margin-top: 16px; }
.brand-mark {
  display: grid;
  width: 44px;
  height: 44px;
  place-items: center;
  border-radius: 10px;
  background: #087e78;
  color: #fff;
  font-size: 24px;
  font-weight: 700;
}

.eyebrow {
  margin: 24px 0 8px;
  color: #087e78;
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
