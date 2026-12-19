// @vitest-environment jsdom
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import TriagePanel from './TriagePanel.vue'

const routineResult = {
  departmentIds: [7],
  urgency: 'ROUTINE' as const,
  reasons: ['症状适合内科咨询'],
  missingInformation: ['症状持续时间'],
  confidence: 0.82,
  requiresEmergencyCare: false
}

describe('TriagePanel', () => {
  it('shows emergency guidance and hides department recommendation', () => {
    const wrapper = mount(TriagePanel, {
      props: {
        result: {
          departmentIds: [],
          urgency: 'EMERGENCY',
          reasons: ['严重胸痛'],
          missingInformation: [],
          confidence: 1,
          requiresEmergencyCare: true
        }
      }
    })
    expect(wrapper.text()).toContain('120')
    expect(wrapper.text()).not.toContain('推荐科室')
    expect(wrapper.text()).not.toContain('预约')
  })

  it('treats requiresEmergencyCare as emergency even without emergency urgency', () => {
    const wrapper = mount(TriagePanel, {
      props: {
        result: { ...routineResult, requiresEmergencyCare: true }
      }
    })
    expect(wrapper.text()).toContain('120')
    expect(wrapper.text()).not.toContain('推荐科室')
  })

  it('resolves department names and displays routine details', () => {
    const wrapper = mount(TriagePanel, {
      props: {
        result: routineResult,
        departments: [{ id: 7, name: '内科', description: null, active: true }]
      }
    })
    expect(wrapper.text()).toContain('推荐科室')
    expect(wrapper.text()).toContain('内科')
    expect(wrapper.text()).toContain('症状适合内科咨询')
    expect(wrapper.text()).toContain('症状持续时间')
    expect(wrapper.text()).not.toContain('结果可信度')
  })

  it('keeps unknown department IDs visible without inventing a name', () => {
    const wrapper = mount(TriagePanel, {
      props: { result: routineResult, departments: [] }
    })
    expect(wrapper.text()).toContain('科室 #7')
  })

  it('shows an empty state before a triage result exists', () => {
    const wrapper = mount(TriagePanel, { props: { result: null } })
    expect(wrapper.text()).toContain('尚未进行分诊')
    expect(wrapper.text()).not.toContain('120')
  })
})
