// @vitest-environment jsdom
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  createConversation,
  evaluateTriage,
  listConversations,
  loadConversation,
  sendMessage
} from '../api/ai'
import { api } from '../api/http'
import {
  createAppointment,
  createAppointmentPreview,
  listBookableSchedules
} from '../api/booking'
import AppointmentDraft from '../components/booking/AppointmentDraft.vue'
import SchedulePicker from '../components/booking/SchedulePicker.vue'
import ConversationList from '../components/chat/ConversationList.vue'
import MessageComposer from '../components/chat/MessageComposer.vue'
import ChatWorkspaceView from './ChatWorkspaceView.vue'

vi.mock('../api/ai', () => ({
  createConversation: vi.fn(),
  evaluateTriage: vi.fn(),
  listConversations: vi.fn(),
  loadConversation: vi.fn(),
  sendMessage: vi.fn()
}))
vi.mock('../api/http', () => ({ api: vi.fn() }))
vi.mock('../api/booking', () => ({
  cancelAppointment: vi.fn(),
  createAppointment: vi.fn(),
  createAppointmentPreview: vi.fn(),
  getAppointment: vi.fn(),
  listAppointments: vi.fn(),
  listAuditLogs: vi.fn(),
  listBookableSchedules: vi.fn()
}))

const conversation = {
  id: '507f1f77bcf86cd799439011',
  title: '合成咨询',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z'
}
const otherConversation = {
  id: '507f1f77bcf86cd799439012',
  title: '另一段合成咨询',
  createdAt: '2026-01-02T00:00:00Z',
  updatedAt: '2026-01-02T00:00:00Z'
}
const message = {
  id: 'message-1',
  conversationId: conversation.id,
  role: 'USER' as const,
  content: '合成症状内容',
  metadata: {},
  createdAt: '2026-01-01T00:00:00Z'
}
const department = { id: 3, name: '合成内科', description: null, active: true }
const schedule = {
  id: 7,
  doctorId: 11,
  workDate: '2026-11-27',
  startTime: '09:00',
  endTime: '09:30',
  capacity: 4,
  bookedCount: 1,
  status: 'OPEN' as const
}
const preview = {
  scheduleId: 7,
  schedule,
  patientId: 'synthetic-patient',
  previewToken: 'server-issued-preview-token',
  expiresAt: '2099-11-26T10:10:00Z'
}
const appointment = {
  id: 42,
  appointmentNo: 'HB20261126SYNTHETIC0001',
  patientId: 'synthetic-patient',
  scheduleId: 7,
  schedule,
  startsAt: '2026-11-27T01:00:00Z',
  status: 'CONFIRMED' as const,
  createdAt: '2026-11-26T02:00:00Z',
  cancelledAt: null
}

function mountView() {
  return mount(ChatWorkspaceView, {
    global: {
      directives: { loading: () => undefined },
      stubs: {
        ElAlert: { props: ['title'], template: '<div role="alert">{{ title }}<slot /></div>' },
        ElEmpty: { template: '<div><slot /></div>' },
        ElTag: { template: '<span><slot /></span>' },
        ElInput: { template: '<textarea />' },
        ElButton: { template: '<button><slot /></button>' }
      }
    }
  })
}

async function rendered() {
  await flushPromises()
  await flushPromises()
  await flushPromises()
}

async function submitTriage(wrapper: ReturnType<typeof mountView>) {
  const composer = wrapper.findComponent(MessageComposer)
  composer.vm.$emit('update:modelValue', '合成症状需要预约')
  composer.vm.$emit('submit')
  await rendered()
}

function buttonByText(wrapper: ReturnType<typeof mountView>, text: string) {
  const button = wrapper.findAll('button').find((candidate) => candidate.text() === text)
  if (!button) throw new Error(`Button not found: ${text}`)
  return button
}

async function selectFirstSchedule(wrapper: ReturnType<typeof mountView>) {
  await wrapper.get('input[type="date"]').setValue('2026-11-27')
  await buttonByText(wrapper, '查询号源').trigger('click')
  await rendered()
  await wrapper.get('button[aria-label="选择 09:00 号源"]').trigger('click')
  await rendered()
}

const sharedControlSelectors = [
  'select[aria-label="预约科室"]',
  'input[type="date"]',
  '.query-button',
  'button[aria-label="选择 09:00 号源"]',
  '.conversation-item'
]

function expectSharedControlsDisabled(wrapper: ReturnType<typeof mountView>) {
  for (const selector of sharedControlSelectors) {
    expect(wrapper.get(selector).attributes('disabled'), selector).toBeDefined()
  }
  expect(buttonByText(wrapper, '新建对话').attributes('disabled')).toBeDefined()
  expect(wrapper.get('.message-composer textarea').attributes('disabled')).toBeDefined()
  expect(buttonByText(wrapper, '发送').attributes('disabled')).toBeDefined()
}

function expectSharedControlsEnabled(wrapper: ReturnType<typeof mountView>) {
  for (const selector of sharedControlSelectors) {
    expect(wrapper.get(selector).attributes('disabled'), selector).toBeUndefined()
  }
  expect(buttonByText(wrapper, '新建对话').attributes('disabled')).toBeUndefined()
  expect(wrapper.get('.message-composer textarea').attributes('disabled')).toBeUndefined()
  expect(buttonByText(wrapper, '发送').attributes('disabled')).toBeUndefined()
}

describe('ChatWorkspaceView loading', () => {
  beforeEach(() => {
    vi.mocked(createConversation).mockReset()
    vi.mocked(listConversations).mockReset()
    vi.mocked(loadConversation).mockReset()
    vi.mocked(sendMessage).mockReset()
    vi.mocked(evaluateTriage).mockReset()
    vi.mocked(api).mockReset()
    vi.mocked(createAppointmentPreview).mockReset()
    vi.mocked(createAppointment).mockReset()
    vi.mocked(listBookableSchedules).mockReset()

    vi.mocked(createConversation).mockResolvedValue(otherConversation)
    vi.mocked(listConversations).mockResolvedValue([conversation, otherConversation])
    vi.mocked(loadConversation).mockResolvedValue({ conversation, messages: [message] })
    vi.mocked(sendMessage).mockResolvedValue({
      conversationId: conversation.id,
      answer: '合成回答',
      sources: [],
      traceId: 'synthetic-trace',
      triage: { result: {
        departmentIds: [3],
        urgency: 'ROUTINE',
        reasons: ['合成分诊理由'],
        missingInformation: [],
        confidence: 0.9,
        requiresEmergencyCare: false
      } }
    })
    vi.mocked(api).mockResolvedValue([department])
    vi.mocked(listBookableSchedules).mockResolvedValue([schedule])
    vi.mocked(createAppointmentPreview).mockResolvedValue(preview)
    vi.mocked(createAppointment).mockResolvedValue(appointment)
  })

  it('opens a clean local draft and creates only on send', async () => {
    vi.mocked(listConversations).mockResolvedValue([])
    const wrapper = mountView()
    await rendered()
    await buttonByText(wrapper,'新建对话').trigger('click')
    await buttonByText(wrapper,'新建对话').trigger('click')
    expect(createConversation).not.toHaveBeenCalled()
    await submitTriage(wrapper)
    expect(createConversation).toHaveBeenCalledTimes(1)
    expect(sendMessage).toHaveBeenCalledWith(otherConversation.id, '合成症状需要预约')
  })

  it('keeps drafts separate across conversations', async () => {
    const wrapper = mountView()
    await rendered()
    wrapper.findComponent(MessageComposer).vm.$emit('update:modelValue','草稿 A')
    wrapper.findComponent(ConversationList).vm.$emit('select', otherConversation.id)
    await rendered()
    expect(wrapper.findComponent(MessageComposer).props('modelValue')).toBe('')
    wrapper.findComponent(ConversationList).vm.$emit('select', conversation.id)
    await rendered()
    expect(wrapper.findComponent(MessageComposer).props('modelValue')).toBe('草稿 A')
  })

  it('retains conversations and messages when departments fail', async () => {
    vi.mocked(api).mockRejectedValue(new Error('departments unavailable'))
    const wrapper = mountView()

    await rendered()

    expect(wrapper.text()).toContain('合成咨询')
    expect(wrapper.text()).toContain('合成症状内容')
    expect(wrapper.text()).toContain('科室信息暂时不可用')
    expect(wrapper.text()).not.toContain('departments unavailable')
  })

  it('renders core conversation data without waiting for departments', async () => {
    vi.mocked(api).mockReturnValue(new Promise(() => undefined))
    const wrapper = mountView()

    await rendered()

    expect(wrapper.text()).toContain('合成咨询')
    expect(wrapper.text()).toContain('合成症状内容')
  })

  it('does not request or display triage for a reply without a triage result', async () => {
    vi.mocked(sendMessage).mockResolvedValue({
      conversationId: conversation.id,
      answer: '你好',
      sources: [],
      traceId: 'synthetic-trace',
      triage: null
    })
    const wrapper = mountView()
    await rendered()
    await submitTriage(wrapper)

    expect(evaluateTriage).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('分诊等级')
    expect(wrapper.text()).not.toContain('选择号源')
  })

  it('shows triage before schedule selection and creates a draft only after slot selection', async () => {
    const wrapper = mountView()
    await rendered()
    expect(wrapper.text()).not.toContain('选择号源')

    await submitTriage(wrapper)
    const panelText = wrapper.get('.insights-panel').text()
    expect(panelText.indexOf('分诊等级')).toBeLessThan(panelText.indexOf('选择号源'))
    expect(createAppointmentPreview).not.toHaveBeenCalled()

    await selectFirstSchedule(wrapper)

    expect(listBookableSchedules).toHaveBeenCalledWith(3, '2026-11-27')
    expect(createAppointmentPreview).toHaveBeenCalledWith(7)
    expect(wrapper.text()).toContain('预约草案')
    expect(panelText.indexOf('选择号源')).toBeLessThan(wrapper.get('.insights-panel').text().indexOf('预约草案'))
    expect(createAppointment).not.toHaveBeenCalled()
  })

  it('retains a selection across sessions but requires a fresh preview', async () => {
    const wrapper = mountView()
    await rendered()
    await submitTriage(wrapper)
    await selectFirstSchedule(wrapper)
    wrapper.findComponent(ConversationList).vm.$emit('select', otherConversation.id)
    await rendered()
    expect(wrapper.text()).not.toContain('重新核对号源')
    vi.mocked(loadConversation).mockResolvedValueOnce({
      conversation, messages:[{...message,metadata:{triage:{result:{
        departmentIds:[3],urgency:'ROUTINE',missingInformation:[],reasons:[],requiresEmergencyCare:false
      }}}}]
    })
    wrapper.findComponent(ConversationList).vm.$emit('select', conversation.id)
    await rendered()
    expect(wrapper.text()).not.toContain('确认并提交预约')
    await buttonByText(wrapper,'重新核对号源').trigger('click')
    await rendered()
    expect(createAppointmentPreview).toHaveBeenCalledTimes(2)
    expect(createAppointment).not.toHaveBeenCalled()
  })

  it('requires an explicit confirm click before creating the appointment', async () => {
    const wrapper = mountView()
    await rendered()
    await submitTriage(wrapper)
    await selectFirstSchedule(wrapper)

    expect(createAppointment).not.toHaveBeenCalled()
    const confirmButton = wrapper.findAll('button').find((button) => button.text() === '确认并提交预约')
    expect(confirmButton).toBeDefined()
    await confirmButton!.trigger('click')
    await rendered()

    expect(createAppointment).toHaveBeenCalledWith(
      'server-issued-preview-token',
      expect.stringMatching(/^[0-9a-f-]{36}$/), conversation.id
    )
    expect(wrapper.text()).toContain('预约已确认')
    expect(wrapper.text()).toContain('HB20261126SYNTHETIC0001')
    expect(wrapper.text()).toContain('2026-11-27 09:00 - 09:30')
  })

  it('locks all submission-competing controls and keeps the server result visible after success', async () => {
    let resolveAppointment!: (value: typeof appointment) => void
    vi.mocked(createAppointment).mockImplementation(() => new Promise((resolve) => {
      resolveAppointment = resolve
    }))
    const wrapper = mountView()
    await rendered()
    await submitTriage(wrapper)
    await selectFirstSchedule(wrapper)
    const composer = wrapper.findComponent(MessageComposer)
    composer.vm.$emit('update:modelValue', '预约提交期间的补充消息')
    await rendered()

    await wrapper.get('.confirm-button').trigger('click')
    await rendered()

    expect(createAppointment).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.confirm-button').attributes('disabled')).toBeDefined()
    expectSharedControlsDisabled(wrapper)

    wrapper.findComponent(SchedulePicker).vm.$emit('select', schedule)
    wrapper.findComponent(ConversationList).vm.$emit('select', otherConversation.id)
    wrapper.findComponent(ConversationList).vm.$emit('create')
    composer.vm.$emit('submit')
    wrapper.findComponent(AppointmentDraft).vm.$emit('confirm', preview.previewToken, 'competing-key')
    await rendered()

    expect(createAppointment).toHaveBeenCalledTimes(1)
    expect(createConversation).not.toHaveBeenCalled()
    expect(loadConversation).not.toHaveBeenCalledWith(otherConversation.id)
    expect(sendMessage).toHaveBeenCalledTimes(1)
    expect(wrapper.get('.conversation-item.active').text()).toContain('合成咨询')
    expect(wrapper.text()).toContain('预约草案')
    expect(wrapper.text()).toContain('09:00 - 09:30')

    resolveAppointment(appointment)
    await rendered()

    expect(wrapper.text()).toContain('预约已确认')
    expect(wrapper.text()).toContain('HB20261126SYNTHETIC0001')
    expect(wrapper.text()).toContain('2026-11-27 09:00 - 09:30')
    expect(wrapper.text()).not.toContain('预约草案')
    expect(wrapper.text()).toContain('另一段合成咨询')
    expect(wrapper.text()).toContain('09:00 - 09:30')
    expectSharedControlsEnabled(wrapper)
  })

  it('hides all booking actions for emergency triage', async () => {
    vi.mocked(sendMessage).mockResolvedValue({
      conversationId: conversation.id,
      answer: '紧急提示',
      sources: [],
      traceId: 'synthetic-trace',
      triage: { result: {
        departmentIds: [3],
        urgency: 'EMERGENCY',
        reasons: ['合成紧急症状'],
        missingInformation: [],
        confidence: 0.99,
        requiresEmergencyCare: true
      },
      handoffMessage: '请立即线下急诊' }
    })
    const wrapper = mountView()
    await rendered()

    vi.mocked(loadConversation).mockRejectedValueOnce(new Error('offline'))
    await submitTriage(wrapper)

    expect(wrapper.text()).toContain('消息已发送，历史同步失败')
    expect(wrapper.text()).toContain('紧急提示')
    expect(wrapper.text()).toContain('紧急情况：请立即拨打 120')
    expect(wrapper.text()).not.toContain('选择号源')
    expect(wrapper.text()).not.toContain('预约草案')
    expect(wrapper.text()).not.toContain('确认并提交预约')
    expect(listBookableSchedules).not.toHaveBeenCalled()
    expect(createAppointmentPreview).not.toHaveBeenCalled()
    expect(createAppointment).not.toHaveBeenCalled()
  })

  it('keeps a failed preview out of the confirmation flow and shows the backend reason', async () => {
    vi.mocked(createAppointmentPreview).mockRejectedValue(new Error('请先线下急诊就医'))
    const wrapper = mountView()
    await rendered()
    await submitTriage(wrapper)

    await selectFirstSchedule(wrapper)

    expect(wrapper.get('.booking-error-alert').text()).toContain('请先线下急诊就医')
    expect(wrapper.text()).not.toContain('预约草案')
    expect(createAppointment).not.toHaveBeenCalled()
  })

  it('retains the draft and server token after a submission conflict', async () => {
    let rejectAppointment!: (reason: Error) => void
    vi.mocked(createAppointment).mockImplementation(() => new Promise((_, reject) => {
      rejectAppointment = reject
    }))
    const wrapper = mountView()
    await rendered()
    await submitTriage(wrapper)
    await selectFirstSchedule(wrapper)
    wrapper.findComponent(MessageComposer).vm.$emit('update:modelValue', '预约失败后的补充消息')
    await rendered()
    const confirmButton = wrapper.findAll('button').find((button) => button.text() === '确认并提交预约')

    await confirmButton!.trigger('click')
    await rendered()
    expectSharedControlsDisabled(wrapper)

    rejectAppointment(new Error('号源已满或排班不可预约'))
    await rendered()

    expect(wrapper.get('.booking-error-alert').text()).toContain('号源已满或排班不可预约')
    expect(wrapper.text()).toContain('预约草案')
    expect(wrapper.text()).not.toContain('预约已确认')
    expect(wrapper.text()).toContain('09:00 - 09:30')
    expect(wrapper.get('.conversation-item.active').text()).toContain('合成咨询')
    expect(wrapper.get('.confirm-button').attributes('disabled')).toBeUndefined()
    expectSharedControlsEnabled(wrapper)
  })

  it('ignores a preview that arrives after a new emergency triage result', async () => {
    let resolvePreview!: (value: typeof preview) => void
    vi.mocked(createAppointmentPreview).mockImplementation(() => new Promise((resolve) => {
      resolvePreview = resolve
    }))
    const wrapper = mountView()
    await rendered()
    await submitTriage(wrapper)
    await wrapper.get('input[type="date"]').setValue('2026-11-27')
    await buttonByText(wrapper, '查询号源').trigger('click')
    await rendered()
    await wrapper.get('button[aria-label="选择 09:00 号源"]').trigger('click')

    vi.mocked(sendMessage).mockResolvedValue({
      conversationId: conversation.id,
      answer: '紧急提示',
      sources: [],
      traceId: 'synthetic-trace',
      triage: { result: {
        departmentIds: [3],
        urgency: 'EMERGENCY',
        reasons: ['合成紧急症状'],
        missingInformation: [],
        confidence: 0.99,
        requiresEmergencyCare: true
      } }
    })
    await submitTriage(wrapper)
    resolvePreview(preview)
    await rendered()

    expect(wrapper.text()).not.toContain('预约草案')
    expect(wrapper.text()).not.toContain('确认并提交预约')
  })
})
