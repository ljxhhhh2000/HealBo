<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElButton, ElMenu, ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const loggingOut = ref(false)
const isAdmin = computed(() => auth.user?.roles.includes('ADMIN') === true)

async function handleLogout() {
  if (loggingOut.value) return

  loggingOut.value = true
  try {
    await auth.logout()
    await router.replace('/login')
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '退出登录失败，请稍后重试')
  } finally {
    loggingOut.value = false
  }
}
</script>

<template>
  <div class="desktop-shell">
    <header class="topbar">
      <div class="brand" aria-label="Healbo">
        <span class="brand-mark" aria-hidden="true"><svg width="25" height="25" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linejoin="round" stroke-linecap="round"><path d="M2 12h5l3-8 4 16 3-8h5"/></svg></span>
        <span>智医宝</span><small>Healbo</small>
      </div>

      <el-menu :default-active="route.path" router class="top-navigation" mode="horizontal">
        <el-menu-item v-if="!isAdmin" index="/chat">智能咨询</el-menu-item>
        <el-menu-item v-if="!isAdmin" index="/booking">预约挂号</el-menu-item>
        <el-menu-item v-if="!isAdmin" index="/appointments">我的预约</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin/departments">科室管理</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin/doctors">医生管理</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin/schedules">排班管理</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin/audit">审计日志</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin/accounts">测试账号</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin/knowledge">知识库</el-menu-item>
        <el-menu-item v-if="isAdmin" index="/admin/handoff-tickets">人工工单</el-menu-item>
      </el-menu>

      <div class="account-area">
        <router-link to="/account">账号设置</router-link>
        <span class="username">{{ auth.user?.username }}</span>
        <el-button link :loading="loggingOut" @click="handleLogout">退出登录</el-button>
      </div>
    </header>

    <main class="route-main" :class="{ admin: isAdmin }">
      <router-view :key="route.path" />
    </main>
  </div>
</template>

<style scoped>
.desktop-shell { height:100dvh; display:flex; flex-direction:column; background:#f4f7fa }
.topbar,.brand,.account-area,.brand-mark { display:flex; align-items:center }
.topbar { padding:0 clamp(14px,2.2vw,40px); gap:24px; background:white; border-bottom:1px solid var(--line); flex:none }
.brand { gap:9px; color:#122f44; font-size:20px; letter-spacing:.03em; font-weight:750; white-space:nowrap }
.brand small { font-size:13px; color:#578080; margin:3px 14px 0 0 }
.brand-mark { background:linear-gradient(140deg,#14aa97,#006d71); border-radius:11px; color:white; width:35px; height:35px; justify-content:center }
.top-navigation { flex:1; min-width:0; border:none; --el-menu-horizontal-height:64px; --el-menu-text-color:#44576b }
.top-navigation :deep(.el-menu-item) { font-weight:550; font-size:15px }
.account-area { gap:14px; font-size:14px; white-space:nowrap }
.username { max-width:132px; overflow:hidden; text-overflow:ellipsis; color:#526477 }
.route-main { flex:1; min-height:0; overflow:auto }
.admin :deep(.admin-page) { min-height:100%; padding:24px }
@media(max-width:1100px){ .username,.brand small {display:none} .topbar{gap:10px} }
@media(max-width:760px){ .topbar{flex-wrap:wrap;padding-top:10px} .top-navigation{order:3;flex-basis:100%;--el-menu-horizontal-height:46px} .account-area{margin-left:auto} }
</style>
