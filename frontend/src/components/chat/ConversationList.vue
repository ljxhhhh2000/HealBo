<script setup lang="ts">
import { ElButton, ElEmpty } from 'element-plus'
import type { Conversation } from '../../types/ai'

defineProps<{
  conversations: Conversation[]
  selectedId: string | null
  loading?: boolean
  creating?: boolean
  disabled?: boolean
}>()

defineEmits<{
  select: [id: string]
  create: []
}>()

function formatTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleString('zh-CN', {
    month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit'
  })
}
</script>

<template>
  <section class="conversation-list" aria-label="对话列表">
    <div class="list-heading">
      <div>
        <h2>咨询对话</h2>
        <p>{{ conversations.length }} 个对话</p>
      </div>
      <el-button type="primary" :loading="creating" :disabled="disabled" @click="$emit('create')">新建对话</el-button>
    </div>

    <div v-loading="loading" class="list-body">
      <button
        v-for="conversation in conversations"
        :key="conversation.id"
        type="button"
        class="conversation-item"
        :class="{ active: conversation.id === selectedId }"
        :aria-pressed="conversation.id === selectedId"
        :disabled="disabled"
        @click="$emit('select', conversation.id)"
      >
        <span class="conversation-title">{{ conversation.title || '新对话' }}</span>
        <span class="conversation-time">{{ formatTime(conversation.updatedAt) }}</span>
      </button>
      <el-empty v-if="!loading && !conversations.length" description="暂无对话" :image-size="64">
        <p class="empty-hint">新建对话后开始描述症状。</p>
      </el-empty>
    </div>
  </section>
</template>

<style scoped>
.conversation-list {
  display: flex;
  min-height: 0;
  flex-direction: column;
  background: #fff;
}

.list-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 20px;
  border-bottom: 1px solid #eef1f6;
}

h2 {
  margin: 0;
  color: #172033;
  font-size: 17px;
}

.list-heading p,
.empty-hint {
  margin: 6px 0 0;
  color: #667085;
  font-size: 12px;
}

.list-body {
  min-height: 0;
  flex: 1;
  overflow-y: auto;
  padding: 10px;
}

.conversation-item {
  display: flex;
  width: 100%;
  flex-direction: column;
  gap: 7px;
  padding: 13px 14px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: inherit;
  cursor: pointer;
  font: inherit;
  text-align: left;
}

.conversation-item:hover {
  background: #f5f7fb;
}

.conversation-item.active {
  background: #eaf2ff;
}

.conversation-item:focus-visible {
  outline: 2px solid #1f6feb;
  outline-offset: -2px;
}

.conversation-title {
  overflow: hidden;
  color: #25324a;
  font-size: 14px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conversation-item.active .conversation-title {
  color: #1f6feb;
}

.conversation-time {
  color: #98a2b3;
  font-size: 12px;
}

.empty-hint {
  text-align: center;
}
</style>
