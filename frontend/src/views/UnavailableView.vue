<script setup lang="ts">
import { useRoute } from 'vue-router'
const route = useRoute()
const target = String(route.query.redirect ?? '')
</script>
<template>
  <el-result icon="warning" title="暂时无法连接服务" sub-title="请检查网络连接。恢复后可重新打开刚才的页面。">
    <template #extra>
      <el-button type="primary" @click="$router.replace(/^\/(?![\/\\])/.test(target) ? target : '/')">重新连接</el-button>
    </template>
  </el-result>
</template>
