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

function submit() {
  if (!canSubmit.value) return
  emit('submit')
  textarea.value?.focus()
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
      placeholder="描述您的症状或健康问题，Enter 发送，Shift + Enter 换行"
      aria-label="消息内容"
      @update:model-value="emit('update:modelValue', $event)"
      @keydown="handleKeydown"
    />
    <div class="composer-footer">
      <p>AI 回复仅供就医参考，不能替代医生诊断。请勿填写真实患者信息。</p>
      <el-button type="primary" native-type="submit" :disabled="!canSubmit" :loading="sending">
        {{ sending ? '发送中' : '发送' }}
      </el-button>
    </div>
  </form>
</template>

<style scoped>
.message-composer {
  padding: 16px 24px 20px;
  border-top: 1px solid #e4e9f2;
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
  color: #98a2b3;
  font-size: 12px;
  line-height: 1.5;
}

:deep(.el-textarea__inner) {
  border-radius: 10px;
  padding: 12px 14px;
}
</style>
