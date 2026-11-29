// @vitest-environment jsdom
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import AppointmentStatusBadge from './AppointmentStatusBadge.vue'

function mountBadge(status: 'CONFIRMED' | 'CANCELLED') {
  return mount(AppointmentStatusBadge, {
    props: { status },
    global: {
      stubs: {
        ElTag: {
          props: ['type'],
          template: '<span :data-tag-type="type"><slot /></span>'
        }
      }
    }
  })
}

describe('AppointmentStatusBadge', () => {
  it('renders confirmed appointments with a success badge', () => {
    const wrapper = mountBadge('CONFIRMED')
    expect(wrapper.text()).toBe('已确认')
    expect(wrapper.get('span').attributes('data-tag-type')).toBe('success')
  })

  it('renders cancelled appointments with a neutral badge', () => {
    const wrapper = mountBadge('CANCELLED')
    expect(wrapper.text()).toBe('已取消')
    expect(wrapper.get('span').attributes('data-tag-type')).toBe('info')
  })
})
