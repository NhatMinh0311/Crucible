import type { ParseKeys } from 'i18next'
import type { LucideIcon } from 'lucide-react'
import type { Role } from './auth/roles'
import type { Namespace } from './i18n/i18n'

/** Khóa dịch có tiền tố không gian, ví dụ `content:nav.labs`; mục của nền tảng dùng không gian `shell`. */
export type ModuleLabelKey = Extract<ParseKeys<Namespace[]>, `${Namespace}:${string}`>

export type NavItem = { to: string; labelKey: ModuleLabelKey; icon: LucideIcon; roles: Role[] }
