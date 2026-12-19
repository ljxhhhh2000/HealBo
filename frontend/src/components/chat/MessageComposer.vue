<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElButton, ElInput } from 'element-plus'

const props = withDefaults(defineProps<{
  modelValue: string
  disabled?: boolean
  sending?: boolean
}>(), {
  disabled: false,
  sending: false
})
const emit = defineEmits<{
  'update:modelValue': [value: string]
  submit: []
}>()
const textarea = ref<InstanceType<typeof ElInput>>()
const canSubmit = computed(() => !props.disabled && !props.sending && props.modelValue.trim().length > 0)

defineExpose({ focus: () => textarea.value?.focus?.() })
function submit() {
  if (!canSubmit.value) return
  emit('submit')
  textarea.value?.focus?.()
}

function handleKeydown(event: Event | KeyboardEvent) {
  if (!(event instanceof KeyboardEvent)) return
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    submit()
  }
}
</script>

<template>
  <form class="message-composer" @submit.prevent="submit">
    <el-input
      ref="textarea"
      :model-value="modelValue"
      type="textarea"
      :rows="3"
      :disabled="disabled || sending"
      maxlength="4000"
      show-word-limit
      resize="none"
      placeholder="描述您的问题，Enter 发送，Shift + Enter 换行"
      aria-label="消息内容"
      @update:model-value="emit('update:modelValue', $event)"
      @keydown="handleKeydown"
    />
    <div class="composer-footer">
      <p>AI 回复仅供参考，不能替代医生诊断。请勿输入个人身份信息。</p>
      <el-button type="primary" native-type="submit" :disabled="!canSubmit" :loading="sending">
        {{ sending ? '发送中' : '发送' }}
      </el-button>
    </div>
  </form>
</template>

<style scoped>
.message-composer {
  width:min(100%, 870px);
  margin:0 auto;
  padding:12px clamp(14px, 2.4vw, 32px) 20px;
  background: #fff;
}

.composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  margin-top: 10px;
}

.composer-footer p {
  margin: 0;
  color: #5e7281;
  font-size: 12px;
  line-height: 1.5;
}

:deep(.el-textarea__inner) {
  border-radius: 16px;
  font-size:16px;
  line-height:1.6;
  padding: 14px 18px 22px;
  box-shadow:0 0 0 1px #bed5d6 inset,0 5px 22px #1d62660c;
}
:deep(.el-textarea__inner:focus) {
  box-shadow:0 0 0 2px #12847b inset;
}
</style>
