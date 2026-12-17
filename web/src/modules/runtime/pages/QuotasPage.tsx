import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { AlertTriangle, ChevronDown, ChevronRight, ExternalLink, Pencil, Plus } from 'lucide-react'
import { Fragment, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { OIDC_AUTHORITY } from '@/shell/auth/oidc'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { listSettings } from '@/shell/settings/settingsApi'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { cn } from '@/shell/ui/cn'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { useDialog } from '@/shell/ui/use-dialog'
import { listQuotaAccounts, putQuotaAccount, type QuotaAccount, type QuotaAccountPut } from '../api/runtimeApi'
import { REFRESH_MS } from '../components/refresh'

/** Mức dùng từ ngưỡng này trở lên được đánh dấu (FR-002). */
export const WARN_RATIO = 0.9
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const LIMITS = { weeklyMinutes: 100000, maxConcurrentSessions: 500, monthlyReservationSlotHours: 100000 } as const

/**
 * Loại tài khoản gốc theo tiền tố. `class:` không có cha là tài khoản lớp M1 tự tạo chờ M3 nhận làm lớp con: ghi qua
 * trang này làm M3 không nhận được nữa (BR-M1.21), nên chỉ xem. `system:` (ví dụ `system:lab-ci`, chỉ ghi sổ) cũng chỉ xem.
 */
export type AccountKind = 'instructor' | 'class' | 'system' | 'other'
export function accountKind(ref: string): AccountKind {
  const prefix = ref.slice(0, ref.indexOf(':'))
  return prefix === 'instructor' || prefix === 'class' || prefix === 'system' ? prefix : 'other'
}
const editable = (ref: string) => accountKind(ref) === 'instructor' || accountKind(ref) === 'other'

/** Trang quản trị Keycloak của realm (tài khoản, vai trò): cùng tên miền, sau /auth. */
const keycloakUsersUrl = () => OIDC_AUTHORITY.replace(/\/realms\/([^/]+)$/, '/admin/master/console/#/$1/users')

/** Phần hạn mức của SCR-41 (spec 017): trần của từng giảng viên, mức đã dùng, phần đã chia cho lớp. */
export function QuotasPage() {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const [open, setOpen] = useState<string | null>(null)
  const [editing, setEditing] = useState<QuotaAccount | 'new' | null>(null)
  const q = useQuery({ queryKey: ['runtime', 'quotas', 'root'], queryFn: () => listQuotaAccounts({ rootOnly: true }), refetchInterval: REFRESH_MS })
  // Tài khoản hệ thống (demo:, system:) cũng là tài khoản gốc; giảng viên đứng trước.
  const items = [...(q.data?.items ?? [])].sort((a, b) =>
    Number(!a.quotaAccountRef.startsWith('instructor:')) - Number(!b.quotaAccountRef.startsWith('instructor:')) ||
    a.quotaAccountRef.localeCompare(b.quotaAccountRef),
  )
  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-3 border-b border-rule pb-4">
        <div>
          <h1 className="font-display text-2xl font-bold tracking-tight">{t('quotas.title')}</h1>
          <p className="mt-1 text-sm text-muted-foreground">{t('quotas.subtitle')}</p>
        </div>
        <div className="flex gap-2">
          <a href={keycloakUsersUrl()} target="_blank" rel="noreferrer" className="inline-flex h-10 items-center gap-2 border border-rule bg-surface px-4 text-sm hover:bg-accent">
            <ExternalLink className="size-4" aria-hidden />
            {t('quotas.keycloak')}
          </a>
          {/* Chỉ thêm khi đã có danh sách để kiểm trùng mã (tránh ghi đè trần đã có). */}
          <Button onClick={() => setEditing('new')} disabled={!q.isSuccess}>
            <Plus className="size-4" aria-hidden />
            {t('quotas.add')}
          </Button>
        </div>
      </div>
      {q.isError && <ProblemAlert problem={q.error as ApiProblem} ns="runtime" />}
      {!q.isSuccess && <p className="text-xs text-muted-foreground">{t('quotas.addNeedsList')}</p>}
      <div className="overflow-x-auto border border-rule">
        <table className="w-full text-sm">
          <thead className="bg-muted">
            <tr className="label-mono text-left text-muted-foreground">
              <th className="w-8 px-2 py-2" />
              <th className="px-3 py-2 font-medium">{t('quotas.account')}</th>
              <th className="px-3 py-2 font-medium">{t('quotas.weekly')}</th>
              <th className="px-3 py-2 font-medium">{t('quotas.allocated')}</th>
              <th className="px-3 py-2 font-medium">{t('quotas.concurrent')}</th>
              <th className="px-3 py-2 font-medium">{t('quotas.slotHours')}</th>
              <th className="px-3 py-2" />
            </tr>
          </thead>
          <tbody>
            {items.length === 0 && (
              <tr><td colSpan={7} className="px-3 py-6 text-center text-muted-foreground">{q.isPending ? t('common.loading') : t('table.empty')}</td></tr>
            )}
            {items.map((a) => (
              <Fragment key={a.quotaAccountRef}>
                <tr className="border-t border-rule/60" data-testid={`quota-${a.quotaAccountRef}`}>
                  <td className="px-2 py-2">
                    <Button size="sm" variant="ghost" aria-expanded={open === a.quotaAccountRef} aria-controls={`classes-${a.quotaAccountRef}`}
                      aria-label={t('quotas.showClassesOf', { ref: a.quotaAccountRef })}
                      onClick={() => setOpen(open === a.quotaAccountRef ? null : a.quotaAccountRef)}>
                      {open === a.quotaAccountRef ? <ChevronDown className="size-4" aria-hidden /> : <ChevronRight className="size-4" aria-hidden />}
                    </Button>
                  </td>
                  <td className="px-3 py-2">
                    <span className="font-mono">{a.quotaAccountRef}</span>
                    {accountKind(a.quotaAccountRef) === 'class' && <span className="label-mono ml-2 text-muted-foreground">{t('quotas.pendingClass')}</span>}
                    {accountKind(a.quotaAccountRef) === 'system' && <span className="label-mono ml-2 text-muted-foreground">{t('quotas.systemAccount')}</span>}
                    {a.quotaAccountRef.startsWith('demo:') && <span className="label-mono ml-2 text-muted-foreground">{t('quotas.demoAccount')}</span>}
                  </td>
                  <td className="px-3 py-2"><Usage used={a.usedMinutesThisWeek} limit={a.weeklyMinutes} unit={t('quotas.minutes')} /></td>
                  <td className="px-3 py-2 font-mono">{fmt.number(a.allocatedWeeklyMinutes ?? 0)}</td>
                  <td className="px-3 py-2"><Usage used={a.activeSessions} limit={a.maxConcurrentSessions} /></td>
                  <td className="px-3 py-2">
                    {a.monthlyReservationSlotHours !== undefined ? (
                      <Usage used={a.usedReservationSlotHoursThisMonth ?? 0} limit={a.monthlyReservationSlotHours} />
                    ) : '—'}
                  </td>
                  <td className="px-3 py-2 text-right">
                    {editable(a.quotaAccountRef) && (
                      <Button size="sm" variant="ghost" title={t('quotas.edit')} onClick={() => setEditing(a)}>
                        <Pencil className="size-4" aria-hidden />
                        <span className="sr-only">{t('quotas.editOf', { ref: a.quotaAccountRef })}</span>
                      </Button>
                    )}
                  </td>
                </tr>
                {open === a.quotaAccountRef && (
                  <tr id={`classes-${a.quotaAccountRef}`} className="bg-muted/40"><td /><td colSpan={6} className="px-3 py-2"><Children parent={a.quotaAccountRef} /></td></tr>
                )}
              </Fragment>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-xs text-muted-foreground">{t('quotas.note')}</p>
      {editing && (
        // key: chuyển từ "thêm" sang "sửa trần hiện có" tạo hộp thoại mới, không giữ số đã gõ (review PR #103).
        <EditDialog key={editing === 'new' ? 'new' : editing.quotaAccountRef} account={editing === 'new' ? null : editing} existing={items}
          onClose={() => setEditing(null)} onEditExisting={(a) => setEditing(a)} />
      )}
    </div>
  )
}

/** Đã dùng / trần; từ WARN_RATIO trở lên đánh dấu màu tín hiệu kèm chữ. */
export function Usage({ used, limit, unit }: { used: number; limit: number; unit?: string }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const over = used > limit
  const high = over || (limit > 0 && used / limit >= WARN_RATIO)
  return (
    <span className={cn('font-mono', high && 'font-semibold text-signal')}>
      {fmt.number(used)} / {fmt.number(limit)}{unit ? ` ${unit}` : ''}
      {high && (
        <span className="label-mono ml-2 inline-flex items-center gap-1 bg-signal-soft px-1.5">
          <AlertTriangle className="size-3" aria-hidden />
          {over ? t('quotas.overLimit') : t('quotas.nearLimit')}
        </span>
      )}
    </span>
  )
}

function Children({ parent }: { parent: string }) {
  const { t } = useTranslation('runtime')
  const q = useQuery({ queryKey: ['runtime', 'quotas', 'children', parent], queryFn: () => listQuotaAccounts({ parentRef: parent }) })
  const items = q.data?.items ?? []
  if (q.isError) return <ProblemAlert problem={q.error as ApiProblem} ns="runtime" />
  if (q.isPending) return <p className="label-mono text-muted-foreground">{t('common.loading')}</p>
  if (items.length === 0) return <p className="text-muted-foreground">{t('quotas.noClasses')}</p>
  return (
    <table className="w-full text-sm">
      <thead>
        <tr className="label-mono text-left text-muted-foreground">
          <th className="py-1 font-medium">{t('quotas.class')}</th>
          <th className="py-1 font-medium">{t('quotas.weekly')}</th>
          <th className="py-1 font-medium">{t('quotas.concurrent')}</th>
        </tr>
      </thead>
      <tbody>
        {items.map((c) => (
          <tr key={c.quotaAccountRef}>
            <td className="py-1 font-mono">{c.quotaAccountRef}</td>
            <td className="py-1"><Usage used={c.usedMinutesThisWeek} limit={c.weeklyMinutes} unit={t('quotas.minutes')} /></td>
            <td className="py-1"><Usage used={c.activeSessions} limit={c.maxConcurrentSessions} /></td>
          </tr>
        ))}
      </tbody>
    </table>
  )
}

type Draft = { userId: string; weeklyMinutes: string; maxConcurrentSessions: string; monthlyReservationSlotHours: string }

const intIn = (s: string, max: number) => /^\d+$/.test(s.trim()) && Number(s) <= max

/** Sửa trần (account) hoặc thêm trần cho giảng viên mới (account = null). */
function EditDialog({ account, existing, onClose, onEditExisting }: {
  account: QuotaAccount | null
  existing: QuotaAccount[]
  onClose: () => void
  onEditExisting: (a: QuotaAccount) => void
}) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const qc = useQueryClient()
  const ref = useDialog<HTMLDivElement>(onClose)
  // Giảng viên mới: điền sẵn quota.default* (spec 012); không đọc được tham số thì để trống.
  const defaults = useQuery({ queryKey: ['settings', 'runtime'], queryFn: () => listSettings('runtime'), enabled: account === null, retry: false })
  const def = (key: string) => String(defaults.data?.find((s) => s.key === key)?.value ?? '')
  // Chỉ lưu ô người dùng đã sửa; ô chưa sửa lấy giá trị nền (tài khoản hoặc tham số mặc định về sau) (review PR #103).
  const [edits, setEdits] = useState<Partial<Draft>>({})
  const base: Draft = account
    ? { userId: '', weeklyMinutes: String(account.weeklyMinutes), maxConcurrentSessions: String(account.maxConcurrentSessions),
        monthlyReservationSlotHours: String(account.monthlyReservationSlotHours ?? 0) }
    : { userId: '', weeklyMinutes: def('quota.defaultWeeklyMinutes'), maxConcurrentSessions: def('quota.defaultMaxConcurrentSessions'),
        monthlyReservationSlotHours: def('quota.defaultReservationSlotHours') }
  const d: Draft = { ...base, ...edits }
  const set = (k: keyof Draft, v: string) => setEdits((e) => ({ ...e, [k]: v }))
  const target = account?.quotaAccountRef ?? `instructor:${d.userId.trim().toLowerCase()}`
  // Giảng viên đã có trần: không ghi đè bằng giá trị mặc định, chuyển sang sửa trần hiện có.
  const duplicate = account === null ? existing.find((a) => a.quotaAccountRef === target) : undefined
  const userOk = account !== null || (UUID.test(d.userId.trim()) && !duplicate)
  const valid = userOk && intIn(d.weeklyMinutes, LIMITS.weeklyMinutes) && intIn(d.maxConcurrentSessions, LIMITS.maxConcurrentSessions) &&
    intIn(d.monthlyReservationSlotHours, LIMITS.monthlyReservationSlotHours)
  const m = useMutation({
    mutationFn: () => {
      const body: QuotaAccountPut = {
        weeklyMinutes: Number(d.weeklyMinutes), maxConcurrentSessions: Number(d.maxConcurrentSessions),
        monthlyReservationSlotHours: Number(d.monthlyReservationSlotHours),
      }
      return putQuotaAccount(target, body)
    },
    onSuccess: async () => {
      await qc.invalidateQueries({ queryKey: ['runtime', 'quotas'] })
      onClose()
    },
  })
  const field = 'h-9 w-full border border-rule bg-surface px-2 font-mono focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring'
  const num = (k: Exclude<keyof Draft, 'userId'>, label: string, max: number) => (
    <div className="space-y-1 text-sm">
      <label htmlFor={`quota-${k}`} className="label-mono block text-muted-foreground">{label}</label>
      <input id={`quota-${k}`} className={cn(field, !intIn(d[k], max) && 'border-danger')} inputMode="numeric" value={d[k]}
        aria-invalid={!intIn(d[k], max)} aria-describedby={`quota-${k}-hint`} onChange={(e) => set(k, e.target.value)} />
      <p id={`quota-${k}-hint`} className="text-xs text-muted-foreground">{t('quotas.range', { max })}</p>
    </div>
  )
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4" role="dialog" aria-modal="true" aria-labelledby="quota-title">
      <div ref={ref} tabIndex={-1} className="w-full max-w-md outline-none">
        <Card className="space-y-3">
          <CardTitle id="quota-title">{account ? t('quotas.editTitle', { ref: account.quotaAccountRef }) : t('quotas.addTitle')}</CardTitle>
          {account === null && (
            <div className="space-y-1 text-sm">
              <label htmlFor="quota-userId" className="label-mono block text-muted-foreground">{t('quotas.userId')}</label>
              <input id="quota-userId" className={cn(field, d.userId && !userOk && 'border-danger')} value={d.userId}
                placeholder="00000000-0000-0000-0000-000000000000" aria-invalid={!!d.userId && !userOk} aria-describedby="quota-userId-hint"
                onChange={(e) => set('userId', e.target.value)} />
              <p id="quota-userId-hint" className="text-xs text-muted-foreground">{t('quotas.userIdHint')}</p>
              {duplicate && (
                <div role="status" className="flex items-center gap-2 border border-signal bg-signal-soft px-2 py-1 text-xs">
                  <span className="flex-1">{t('quotas.duplicate')}</span>
                  <Button size="sm" variant="outline" onClick={() => onEditExisting(duplicate)}>{t('quotas.editExisting')}</Button>
                </div>
              )}
              {defaults.isError && <p className="text-xs text-signal">{t('quotas.defaultsUnavailable')}</p>}
            </div>
          )}
          {num('weeklyMinutes', t('quotas.weeklyCeiling'), LIMITS.weeklyMinutes)}
          {num('maxConcurrentSessions', t('quotas.concurrentCeiling'), LIMITS.maxConcurrentSessions)}
          {num('monthlyReservationSlotHours', t('quotas.slotHoursBudget'), LIMITS.monthlyReservationSlotHours)}
          {account && (account.allocatedWeeklyMinutes ?? 0) > 0 && (
            <p className="text-xs text-muted-foreground">{t('quotas.allocatedHint', { minutes: fmt.number(account.allocatedWeeklyMinutes ?? 0) })}</p>
          )}
          {m.isError && <ProblemAlert problem={m.error as ApiProblem} ns="runtime" />}
          <div className="flex justify-end gap-2">
            <Button variant="outline" onClick={onClose} disabled={m.isPending}>{t('common.cancel')}</Button>
            <Button onClick={() => m.mutate()} disabled={!valid || m.isPending}>{t('quotas.save')}</Button>
          </div>
        </Card>
      </div>
    </div>
  )
}
