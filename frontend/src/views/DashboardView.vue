<script setup lang="ts">
import { useAuthStore } from '../stores/auth'

const auth = useAuthStore()
</script>

<template>
  <section class="dashboard-view" aria-labelledby="page-title">
    <header class="page-heading">
      <div>
        <p class="greeting">{{ auth.user?.username }}，欢迎回来</p>
        <h1 id="page-title">智能咨询</h1>
      </div>
      <el-tag type="info" effect="plain">桌面工作台</el-tag>
    </header>

    <el-card class="workspace-card" shadow="never">
      <template #header>
        <strong>当前对话</strong>
      </template>
      <el-empty description="暂无对话，智能咨询功能将在后续任务开放">
        <p class="reserved-note">左侧对话区域与右侧业务面板已为后续 AI 和预约功能预留。</p>
      </el-empty>
    </el-card>
  </section>
</template>

<style scoped>
.dashboard-view {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

.page-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.greeting {
  margin: 0 0 8px;
  color: #667085;
}

h1 {
  margin: 0;
  color: #172033;
  font-size: 24px;
}

.workspace-card {
  border-radius: 10px;
}

.reserved-note {
  margin: 4px 0 0;
  color: #98a2b3;
  font-size: 13px;
}
</style>
