<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api/http'
import { useAuthStore, type CurrentUser } from '../stores/auth'
import { passwordHint, validPassword } from '../utils/account'

const auth = useAuthStore()
const contacts = ref<{ email: string | null, phone: string | null }>()
const kind = ref<'email' | 'phone'>('email')
const value = ref('')
const contactPassword = ref('')
const currentPassword = ref('')
const newPassword = ref('')
const busy = ref(false)
const message = ref('')

async function loadContacts() {
  contacts.value = await api('/account/contact')
}
onMounted(async () => {
  if (auth.user?.roles.includes('PATIENT')) {
    try { await loadContacts() } catch (error) { message.value = String(error) }
  }
})

async function save(operation: 'password' | 'bind' | 'unbind') {
  if (busy.value) return
  if (operation === 'password' && !validPassword(newPassword.value)) {
    message.value = passwordHint
    return
  }
  if (operation === 'unbind' && !window.confirm('确定解绑此联系方式？')) return
  const changePassword = operation === 'password'
  const body = changePassword ? { currentPassword: currentPassword.value, newPassword: newPassword.value }
    : { currentPassword: contactPassword.value, kind: kind.value,
        value: operation === 'unbind' ? null : (kind.value === 'phone' ? '+86' : '') + value.value }
  busy.value = true
  try {
    auth.user = await api<CurrentUser>(changePassword ? '/account/password' : '/account/contact', {
      method: 'POST', body: JSON.stringify(body)
    })
    currentPassword.value = newPassword.value = contactPassword.value = value.value = ''
    if (!changePassword) {
      try { await loadContacts() } catch {
        message.value = '已保存，但未能刷新联系方式，请重新加载页面核对'
        return
      }
    }
    message.value = '已保存'
  } catch (error) {
    message.value = error instanceof Error ? error.message : '保存失败'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="settings">
    <h1>账号设置</h1>
    <p role="status">{{ message }}</p>
    <form v-if="contacts" @submit.prevent="save('bind')">
      <h2>登录方式</h2>
      <p>邮箱 · {{ contacts.email || '未绑定' }}</p>
      <p>手机号 · {{ contacts.phone || '未绑定' }}</p>
      <label>联系方式
        <select v-model="kind" @change="value = ''"><option value="email">邮箱</option><option value="phone">手机号</option></select>
      </label>
      <label>{{ kind === 'phone' ? '新手机号（+86）' : '新邮箱' }}
        <input v-model="value" :type="kind === 'phone' ? 'tel' : 'email'" required
          :pattern="kind === 'phone' ? '[0-9]{11}' : undefined" />
      </label>
      <label>当前密码<input v-model="contactPassword" type="password" autocomplete="current-password" required /></label>
      <div>
        <el-button native-type="submit" type="primary" :disabled="busy">保存联系方式</el-button>
        <el-button :disabled="busy || !contactPassword || !contacts.email || !contacts.phone" @click="save('unbind')">解绑所选方式</el-button>
      </div>
    </form>
    <form @submit.prevent="save('password')">
      <h2>修改密码</h2>
      <label>当前密码<input v-model="currentPassword" type="password" autocomplete="current-password" required /></label>
      <label>新密码<input v-model="newPassword" type="password" autocomplete="new-password" required /></label>
      <small>{{ passwordHint }}</small>
      <div><el-button native-type="submit" type="primary" :disabled="busy">保存新密码</el-button></div>
    </form>
  </section>
</template>

<style scoped>
.settings { max-width: 600px; margin: 32px auto; }
form { background: white; padding: 24px; border-radius: 10px; display: grid; gap: 14px; margin-bottom: 20px; }
h2, p { margin: 0; }
label { display: grid; gap: 5px; }
input, select { padding: 8px; border: 1px solid #aeb9c8; border-radius: 4px; }
[role=status] { margin: 12px 0; }
</style>
