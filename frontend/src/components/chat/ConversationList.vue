<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElButton, ElDropdown, ElDropdownItem, ElDropdownMenu, ElInput } from 'element-plus'
import type { Conversation } from '../../types/ai'
const props = defineProps<{
  conversations: Conversation[]
  selectedId: string | null
  disabled?: boolean
  loading?: boolean
  creating?: boolean
  more?: boolean
  fetching?: boolean
}>()
const emit = defineEmits<{
  create: []
  fetch: [all: boolean]
  select: [id: string]
  manage: [action: string, item: Conversation]
}>()
const query = ref('')
const filtered = computed(() => props.conversations.filter(item =>
  item.title?.toLowerCase().includes(query.value.trim().toLowerCase()) || !query.value.trim()))
const time = new Intl.DateTimeFormat('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit' })
function groupLabel(value: string) {
  const date = new Date(value)
  const today = new Date()
  today.setHours(0,0,0,0)
  if (date >= today) return '今天'
  today.setDate(today.getDate()-6)
  return date >= today ? '近七天' : '更早'
}
</script>

<template>
  <aside class="conversation-list" aria-label="对话列表">
    <el-button type="primary" size="large" :disabled="disabled" :loading="creating" @click="query='';emit('create')">
      <svg viewBox="0 0 20 20" width="18" height="18" aria-hidden="true"><path stroke="currentColor" stroke-width="2" d="M10 3v14M3 10h14" /></svg>新建对话
    </el-button>
    <el-input :disabled="disabled" v-model="query" clearable placeholder="查找对话" aria-label="查找对话" />
    <div class="rows" v-loading="loading">
      <template v-for="(item,i) in filtered" :key="item.id">
        <h3 v-if="!i || groupLabel(item.updatedAt)!==groupLabel(filtered[i-1].updatedAt)">{{groupLabel(item.updatedAt)}}</h3>
        <div class="row" :class="{current:item.id===selectedId}">
          <button class="conversation-item" :class="{active:item.id===selectedId}" :disabled="disabled"
            :aria-pressed="item.id===selectedId" @click="emit('select',item.id)">
            <strong>{{ item.title || '新对话' }}</strong>
            <time :datetime="item.updatedAt">{{ time.format(new Date(item.updatedAt)) }}</time>
          </button>
          <el-dropdown trigger="click" :disabled="disabled" @command="emit('manage',$event,item)">
            <button class="more" :aria-label="'管理对话 '+item.title" :disabled="disabled">•••</button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="rename">重命名</el-dropdown-item>
                <el-dropdown-item command="delete" divided>删除对话</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </template>
      <el-button v-if="more" text type="primary" :loading="fetching" :disabled="disabled" @click="emit('fetch', !!query.trim())">
        {{ query.trim() ? '搜索全部对话' : '加载更早的对话' }}
      </el-button>
      <p v-if="!loading && !filtered.length && !more">{{ query ? '没有匹配的对话' : '发送消息后，对话会保存在这里。' }}</p>
    </div>
  </aside>
</template>

<style scoped>
.conversation-list { background:#f6f9fa; border-right:1px solid var(--line); padding:22px 16px 0; display:flex; flex-direction:column; gap:14px; min-height:0 }
.rows { overflow:auto; flex:1; padding:3px 3px 16px }
h3,p { font-size:13px; font-weight:500; color:var(--muted); margin:14px 8px 7px; line-height:1.8 }
.row { display:flex; align-items:center; padding-right:4px; border-radius:11px; margin:4px 0 }
.row:hover { background:#edf2f4 }
.row.current { background:#def2ed }
button:not(.el-button) { background:transparent; border:none; color:var(--ink); border-radius:8px }
.conversation-item { flex:1; min-width:0; padding:12px; text-align:left }
strong { display:block; overflow:hidden; white-space:nowrap; text-overflow:ellipsis; font-size:14px; font-weight:550 }
.active strong { color:#006962 }
time { display:block; color:#546b77; font-size:12px; margin-top:6px }
.more { color:#536b78; height:34px; width:34px; font-size:13px }
.more:hover { background:white }
svg { margin-right:7px }
</style>
