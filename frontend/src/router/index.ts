import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore, type CurrentUser } from '../stores/auth'
import { api } from '../api/http'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { public: true, title: '登录' }
    },
    {
      path: '/',
      component: () => import('../layouts/DesktopShell.vue'),
      children: [
        {
          path: '',
          name: 'dashboard',
          component: () => import('../views/DashboardView.vue'),
          meta: { title: '智能咨询' }
        },
        {
          path: 'chat',
          name: 'chat',
          component: () => import('../views/ChatWorkspaceView.vue'),
          meta: { title: '健康咨询' }
        },
        {
          path: 'appointments',
          name: 'appointments',
          component: () => import('../views/AppointmentsView.vue'),
          meta: { title: '我的预约' }
        },
        {
          path: 'admin/departments',
          name: 'admin-departments',
          component: () => import('../views/admin/DepartmentsView.vue'),
          meta: { title: '科室管理', requiresAdmin: true }
        },
        {
          path: 'admin/doctors',
          name: 'admin-doctors',
          component: () => import('../views/admin/DoctorsView.vue'),
          meta: { title: '医生管理', requiresAdmin: true }
        },
        {
          path: 'admin/schedules',
          name: 'admin-schedules',
          component: () => import('../views/admin/SchedulesView.vue'),
          meta: { title: '排班管理', requiresAdmin: true }
        },
        {
          path: 'admin/audit',
          name: 'admin-audit',
          component: () => import('../views/admin/AuditLogView.vue'),
          meta: { title: '审计日志', requiresAdmin: true }
        },
        {
          path: 'admin/accounts',
          name: 'admin-accounts',
          component: () => import('../views/admin/UsersView.vue'),
          meta: { title: '测试账号管理', requiresAdmin: true }
        },
        {
          path: 'admin/knowledge',
          name: 'admin-knowledge',
          component: () => import('../views/admin/KnowledgeView.vue'),
          meta: { title: '知识库管理', requiresAdmin: true }
        },
        {
          path: 'admin/handoff-tickets',
          name: 'admin-handoff-tickets',
          component: () => import('../views/admin/HandoffTicketsView.vue'),
          meta: { title: '转人工工单', requiresAdmin: true }
        }
      ]
    },
    { path: '/:pathMatch(.*)*', redirect: '/' }
  ]
})

router.beforeEach(async (to) => {
  if (to.meta.public === true) {
    return true
  }

  const auth = useAuthStore()
  if (!auth.authenticated) {
    try {
      auth.user = await api<CurrentUser>('/me')
      auth.authenticated = true
    } catch {
      auth.user = null
      auth.authenticated = false
      return { name: 'login', query: { redirect: to.fullPath } }
    }
  }

  if (to.meta.requiresAdmin === true && !auth.user?.roles.includes('ADMIN')) {
    return { name: 'dashboard' }
  }

  return true
})

router.afterEach((to) => {
  document.title = typeof to.meta.title === 'string' ? `${to.meta.title} · Healbo` : 'Healbo'
})

export default router
