// Giao diện của M1 Phiên thực hành và tài nguyên. Chủ module sở hữu thư mục này (CR-DOC-07 mục 4).
import { Gauge, Server } from 'lucide-react'
import type { RouteObject } from 'react-router'
import type { RouteHandle } from '@/shell/auth/RoleGate'
import type { NavItem } from '@/shell/navigation'

export const runtimeNav: NavItem[] = [
  { to: '/admin/cluster', labelKey: 'runtime:nav.cluster', icon: Server, roles: ['ADMIN'] },
  { to: '/admin/quotas', labelKey: 'runtime:nav.quotas', icon: Gauge, roles: ['ADMIN'] },
]

export const runtimeRoutes: RouteObject[] = [
  // Tải lười: xterm.js, asciinema-player chỉ cần cho quản trị viên.
  {
    path: 'admin/cluster',
    handle: { roles: ['ADMIN'] } satisfies RouteHandle,
    lazy: async () => ({ Component: (await import('./pages/ClusterPage')).ClusterPage }),
  },
  // SCR-41, phần hạn mức (spec 017).
  {
    path: 'admin/quotas',
    handle: { roles: ['ADMIN'] } satisfies RouteHandle,
    lazy: async () => ({ Component: (await import('./pages/QuotasPage')).QuotasPage }),
  },
]
