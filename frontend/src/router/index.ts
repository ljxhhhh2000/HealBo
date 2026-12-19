import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore, type CurrentUser } from '../stores/auth'
import { api, ApiFailure } from '../api/http'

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
          path: 'account',
          name: 'account',
          component: () => import('../views/AccountView.vue'),
          meta: { title: '账号设置' }
        },
        {
          path: '',
          redirect: '/chat'
        },
        {
          path: 'booking',
          name: 'booking',
          component: () => import('../views/ChatWorkspaceView.vue'),
          props: { standalone: true },
          meta: { title: '预约挂号' }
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
    { path: '/unavailable', name: 'unavailable', component: () => import('../views/UnavailableView.vue'),
      meta: { public: true, title: '连接暂不可用' } },
    { path: '/:pathMatch(.*)*', redirect: '/' }
  ]
})

router.beforeEach(async (to) => {
  if (to.meta.public === true) {
    return true
  }

  const auth = useAuthStore()
  try {
    auth.user = await api<CurrentUser>('/me', { headers: { 'X-User-Action': '1' } })
    auth.authenticated = true
  } catch (error) {
    if (!(error instanceof ApiFailure) || error.status !== 401) {
      return { name: 'unavailable', query: { redirect: to.fullPath } }
    }
    auth.$reset()
    return { name: 'login', query: { redirect: to.fullPath } }
  }

  if (auth.user?.roles.includes('ADMIN') && !to.meta.requiresAdmin && to.name !== 'account') {
    return { name: 'admin-accounts' }
  }
  if (to.meta.requiresAdmin === true && !auth.user?.roles.includes('ADMIN')) {
    return { name: 'chat' }
  }

  return true
})

router.afterEach((to) => {
  document.title = typeof to.meta.title === 'string' ? `${to.meta.title} · Healbo` : 'Healbo'
})

window.addEventListener('healbo:unauthorized', () => {
  const route = router.currentRoute.value
  if (route.meta.public || !route.name) return
  useAuthStore().$reset()
  void router.replace({ name: 'login', query: { redirect: route.fullPath } })
})

export default router
