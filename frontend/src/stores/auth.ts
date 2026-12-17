import { defineStore } from 'pinia'
import { api } from '../api/http'

type Role = 'PATIENT' | 'ADMIN'
export interface CurrentUser {
  id: string
  username: string
  roles: Role[]
}

export const useAuthStore = defineStore('auth', {
  state: () => ({
    user: null as CurrentUser | null,
    authenticated: false
  }),
  actions: {
    async login(username: string, password: string, register = false) {
      await api(register ? '/auth/register' : '/auth/login', {
        method: 'POST',
        body: JSON.stringify({ username, password })
      })
      this.user = await api<CurrentUser>('/me')
      this.authenticated = true
    },
    async logout() {
      await api('/auth/logout', { method: 'POST' })
      this.user = null
      this.authenticated = false
    }
  }
})
