<script setup lang="ts">
import { computed } from 'vue'
import { ElTag } from 'element-plus'
import type { AppointmentStatus } from '../../types/booking'

const props = defineProps<{ status: AppointmentStatus }>()
const label = computed(() => props.status === 'CANCELLED' ? '已取消' : '已确认')
const tagType = computed(() => props.status === 'CANCELLED' ? 'info' : 'success')
</script>

<template>
  <el-tag :type="tagType" disable-transitions>{{ label }}</el-tag>
</template>
