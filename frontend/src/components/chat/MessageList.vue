<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { ElEmpty } from 'element-plus'
import type { ChatMessage } from '../../types/ai'

const props = defineProps<{
  messages: ChatMessage[]
  loading?: boolean
  sending?: boolean
}>()
const scrollArea = ref<HTMLElement>()

watch(
  () => [props.messages.length, props.sending],
  async () => {
    await nextTick()
    if (scrollArea.value) scrollArea.value.scrollTop = scrollArea.value.scrollHeight
  }
)

function formatTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleTimeString('zh-CN', {
    hour: '2-digit', minute: '2-digit'
  })
}
</script>

<template>
  <section ref="scrollArea" class="message-list" aria-label="对话消息" aria-live="polite">
    <div v-if="loading" class="loading-messages">正在加载对话…</div>
    <div v-else-if="!messages.length" class="empty-state">
      <el-empty description="开始您的健康咨询" :image-size="88" />
      <p>请描述症状、持续时间或希望了解的科室。请勿填写真实姓名等敏感信息。</p>
    </div>
    <article
      v-for="message in messages"
      :key="message.id"
      class="message-row"
      :class="message.role === 'USER' ? 'user-message' : 'assistant-message'"
    >
      <div class="message-meta">
        <span>{{ message.role === 'USER' ? '我' : message.role === 'SYSTEM' ? '系统' : '健康助手' }}</span>
        <time :datetime="message.createdAt">{{ formatTime(message.createdAt) }}</time>
      </div>
      <div class="message-bubble">{{ message.content }}</div>
    </article>
    <div v-if="sending" class="pending-message" role="status">健康助手正在回复…</div>
  </section>
</template>

<style scoped>
.message-list {
  min-height: 0;
  flex: 1;
  overflow-y: auto;
  padding: 24px 28px;
  scroll-behavior: smooth;
}

.loading-messages,
.pending-message {
  padding: 12px 16px;
  border-radius: 8px;
  background: #fff;
  color: #667085;
  font-size: 13px;
}

.empty-state {
  display: grid;
  min-height: 100%;
  place-content: center;
  text-align: center;
}

.empty-state p {
  max-width: 440px;
  margin: 0 auto;
  color: #667085;
  font-size: 13px;
  line-height: 1.7;
}

.message-row {
  display: flex;
  max-width: 78%;
  flex-direction: column;
  gap: 7px;
  margin-bottom: 20px;
}

.user-message {
  align-items: flex-end;
  margin-left: auto;
}

.assistant-message {
  align-items: flex-start;
  margin-right: auto;
}

.message-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  color: #667085;
  font-size: 12px;
}

.message-bubble {
  padding: 12px 16px;
  border: 1px solid #e4e9f2;
  border-radius: 4px 14px 14px 14px;
  background: #fff;
  color: #25324a;
  font-size: 14px;
  line-height: 1.75;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.user-message .message-bubble {
  border-color: #1f6feb;
  border-radius: 14px 4px 14px 14px;
  background: #1f6feb;
  color: #fff;
}

.pending-message {
  width: fit-content;
}
</style>
