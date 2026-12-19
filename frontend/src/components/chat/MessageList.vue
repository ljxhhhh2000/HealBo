<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { latestAnswerSources } from '../../utils/chat'
import type { ChatMessage } from '../../types/ai'
const emit = defineEmits<{ earlier: [], suggest: [text: string] }>()
const unread = ref(false)
const atBottom = ref(true)
function trackPosition() {
  const area = scrollArea.value
  if (!area) return
  atBottom.value = area.scrollHeight - area.scrollTop - area.clientHeight < 80
  if (atBottom.value) unread.value = false
}
function scrollDown() {
  if (scrollArea.value) scrollArea.value.scrollTop = scrollArea.value.scrollHeight
  unread.value = false
}

const props = defineProps<{
  messages: ChatMessage[]
  hasEarlier?: boolean
  fetching?: boolean
  loading?: boolean
  sending?: boolean
}>()
const scrollArea = ref<HTMLElement>()

watch(() => [props.messages.length, props.messages[0]?.id] as const, async ([size], [previous, priorFirstId]) => {
  const area = scrollArea.value
  if (area && previous && size > previous && props.messages[size - previous]?.id === priorFirstId) {
    const offset = area.scrollHeight - area.scrollTop
    await nextTick()
    area.scrollTop = area.scrollHeight - offset
    return
  }
  const follow = !previous || atBottom.value
  await nextTick()
  if (follow) scrollDown()
  else if (size > previous) unread.value = true
})

function formatTime(value: string) {
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleTimeString('zh-CN', {
    hour: '2-digit', minute: '2-digit'
  })
}
</script>

<template>
  <section ref="scrollArea" @scroll="trackPosition" class="message-list" aria-label="对话消息" aria-live="polite">
    <div v-if="loading" class="loading-messages">正在加载对话…</div>
    <div v-else-if="!messages.length" class="empty-state">
      <div class="symbol" aria-hidden="true">
        <svg width="42" height="42" viewBox="0 0 48 48" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linejoin="round" stroke-linecap="round">
          <path d="M7 26v-9a10 10 0 0110-10h14a10 10 0 0110 10v11a10 10 0 01-10 10H20l-10 6 1-8"/>
          <path d="M4 24h12l4-9 6 15 4-8h6"/>
        </svg>
      </div>
      <h2>今天想咨询什么？</h2>
      <p>可以描述身体不适，或了解就医流程。已知道科室时可直接预约。</p>
      <div class="suggestions">
        <button @click="emit('suggest','我想咨询挂什么科，我的主要症状是')">帮我选科室</button>
        <button @click="emit('suggest','第一次去门诊，一般需要做哪些准备？')">初次就诊准备</button>
        <a href="/booking">查看号源 →</a>
      </div>
    </div>
    <button v-if="hasEarlier" class="earlier" :disabled="fetching || sending" @click="emit('earlier')">
      {{ fetching ? '加载中…' : '加载更早的消息' }}
    </button>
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
      <a v-if="message.metadata?.appointmentId" href="/appointments">查看我的预约 →</a>
      <details v-if="latestAnswerSources([message]).length">
        <summary>查看参考资料 · {{ latestAnswerSources([message]).length }}</summary>
        <p v-for="(source,index) in latestAnswerSources([message])" :key="index">[{{ index+1 }}] {{ source.title }} · 第 {{ source.version }} 版</p>
      </details>
    </article>
    <div v-if="sending" class="pending-message" role="status">健康助手正在回复…</div>
    <button v-if="unread" class="unread" @click="scrollDown">查看新回复 ↓</button>
  </section>
</template>

<style scoped>
.message-list {
  min-height: 0;
  flex: 1;
  overflow-y: auto;
  padding: 24px 28px;
  width:100%; max-width:870px; margin:0 auto;
}

.earlier { display:block; margin:0 auto 16px; padding:8px; background:transparent; color:var(--accent,#087e78); border:none }
.message-list { overflow-anchor:none }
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
  max-width: 90%;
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
  font-size: 16px;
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
.symbol { margin:0 auto; color:#087e78; border:1px solid #ceede5; background:#e8f8f3; border-radius:24px; display:grid; place-items:center; width:78px; height:78px; transform:rotate(-4deg) }
h2 { font-size:clamp(23px,2.25vw,32px); margin:24px 0 12px; letter-spacing:.03em }
.empty-state p { color:var(--muted); font-size:15px }
.suggestions { display:flex; flex-wrap:wrap; justify-content:center; gap:10px; margin:24px 0 8px }
.suggestions button,.suggestions a,.unread { padding:10px 14px; font-size:14px; color:#145e61; border:1px solid #cfe4e3; background:#f8fcfb; border-radius:24px }
.suggestions > :hover { background:#e5f5f1 }
.user-message .message-bubble { color:#104541; background:#e0f4ee; border:none }
.assistant-message .message-bubble { border:0; background:#f4f7fa }
details { color:#426673; font-size:14px; padding:6px; overflow-wrap:anywhere }
summary { cursor:pointer }
.unread { position:sticky; bottom:0; left:40%; box-shadow:0 5px 16px #132a4014 }
</style>
