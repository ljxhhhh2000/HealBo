<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElButton, ElEmpty, ElMenu, ElMessage } from 'element-plus'
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
const loggingOut = ref(false)
const isAdmin = computed(() => auth.user?.roles.includes('ADMIN') === true)
const fullWidthRoute = computed(
  () => route.name === 'account' || route.name === 'chat' || String(route.name ?? '').startsWith('admin-')
)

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
        <span class="brand-mark">H</span>
        <span>Healbo</span>
      </div>

      <el-menu :default-active="route.path" router class="top-navigation" mode="horizontal">
        <el-menu-item v-if="!isAdmin" index="/chat">智能咨询</el-menu-item>
        <el-menu-item v-if="!isAdmin" index="/booking" disabled>预约挂号</el-menu-item>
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

    <main v-if="fullWidthRoute" class="full-width-route-main">
      <router-view />
    </main>
    <div v-else class="workspace">
      <aside class="conversation-panel" aria-label="对话与快捷入口">
        <div class="panel-title-row">
          <h2>对话</h2>
          <span class="count-badge">0</span>
        </div>
        <el-empty description="暂无对话" :image-size="72" />
        <div class="quick-links">
          <h3>快捷入口</h3>
          <p>科室与医生浏览将在后续任务开放。</p>
        </div>
      </aside>

      <main class="main-panel">
        <router-view />
      </main>

      <aside class="context-panel" aria-label="右侧业务面板">
        <h2>业务面板</h2>
        <p class="panel-subtitle">为分诊与预约预留</p>
        <el-empty description="暂无业务信息" :image-size="88" />
        <div class="reserved-items">
          <span>分诊结果</span>
          <span>推荐号源</span>
          <span>预约草案</span>
          <span>确认操作</span>
        </div>
      </aside>
    </div>
  </div>
</template>

<style scoped>
.desktop-shell {
  display: flex;
  min-width: 1120px;
  height: 100vh;
  flex-direction: column;
  overflow: hidden;
  background: #f5f7fb;
}

.topbar {
  display: flex;
  height: 64px;
  flex: 0 0 64px;
  align-items: center;
  border-bottom: 1px solid #e4e9f2;
  background: #fff;
}

.brand {
  display: flex;
  width: 250px;
  flex: 0 0 250px;
  align-items: center;
  gap: 10px;
  padding: 0 22px;
  color: #172033;
  font-size: 20px;
  font-weight: 700;
}

.brand-mark {
  display: grid;
  width: 32px;
  height: 32px;
  place-items: center;
  border-radius: 8px;
  background: #1f6feb;
  color: #fff;
  font-size: 18px;
}

.top-navigation {
  min-width: 0;
  flex: 1;
  border-bottom: 0;
}

.account-area {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 0 22px;
}

.username {
  max-width: 140px;
  overflow: hidden;
  color: #475467;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.full-width-route-main {
  min-width: 0;
  min-height: 0;
  flex: 1;
  overflow: auto;
}

.full-width-route-main :deep(.admin-page) {
  min-height: 100%;
  padding: 22px;
}

.workspace {
  display: grid;
  min-height: 0;
  flex: 1;
  grid-template-columns: 250px minmax(0, 1fr) 310px;
}

.conversation-panel,
.context-panel,
.main-panel {
  min-height: 0;
  overflow-y: auto;
  padding: 22px;
}

.conversation-panel,
.context-panel {
  background: #fff;
}

.conversation-panel {
  border-right: 1px solid #e4e9f2;
}

.main-panel {
  background: #f5f7fb;
}

.context-panel {
  border-left: 1px solid #e4e9f2;
}

.panel-title-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

h2,
h3 {
  margin: 0;
  color: #172033;
}

h2 {
  font-size: 17px;
}

.count-badge {
  min-width: 24px;
  padding: 2px 8px;
  border-radius: 12px;
  background: #eef3fb;
  color: #667085;
  font-size: 12px;
  text-align: center;
}

.panel-subtitle {
  margin: 8px 0 20px;
  color: #98a2b3;
  font-size: 13px;
}

.quick-links {
  margin-top: 28px;
  padding-top: 20px;
  border-top: 1px solid #eef1f6;
}

.quick-links h3 {
  font-size: 14px;
}

.quick-links p,
.reserved-items {
  color: #98a2b3;
  font-size: 13px;
  line-height: 1.7;
}

.reserved-items {
  display: grid;
  gap: 10px;
  padding: 16px;
  border: 1px dashed #d8e0ec;
  border-radius: 8px;
  background: #fafbfd;
}
</style>
