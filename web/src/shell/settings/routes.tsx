// SCR-42 Tham số hệ thống thuộc nền tảng (spec 016): gom tham số của M1, M2, M3.
import { SlidersHorizontal } from 'lucide-react'
import type { RouteObject } from 'react-router'
import type { RouteHandle } from '../auth/RoleGate'
import type { NavItem } from '../navigation'

export const settingsNav: NavItem[] = [{ to: '/admin/settings', labelKey: 'shell:nav.settings', icon: SlidersHorizontal, roles: ['ADMIN'] }]

export const settingsRoutes: RouteObject[] = [
  {
    path: 'admin/settings',
    handle: { roles: ['ADMIN'] } satisfies RouteHandle,
    lazy: async () => ({ Component: (await import('./SettingsPage')).SettingsPage }),
  },
]
