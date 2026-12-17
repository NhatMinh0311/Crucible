import { useQuery } from '@tanstack/react-query'
import { Eye, Film, ScrollText, Square } from 'lucide-react'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { ACTIVE_PHASES, listSessions, PRIORITIES, type AdminSession, type ListSessionsQuery, type Phase, type Priority } from '../api/runtimeApi'
import { EventsDialog } from './EventsDialog'
import { LiveViewDialog } from './LiveViewDialog'
import { PhaseBadge } from './PhaseBadge'
import { elapsed, ownerLabel, timeLeft } from './sessionText'
import { EndedNotice } from './EndedNotice'
import { TerminateDialog } from './TerminateDialog'
import { REFRESH_MS } from './refresh'

const PAGE = 20
// Phiên LOST vẫn hiện cùng phiên chưa kết thúc tới khi máy phiên kết nối lại và dọn xong (BR-M1.11).
const CURRENT: Phase[] = [...ACTIVE_PHASES, 'LOST']
const ENDED: Phase[] = ['TERMINATED', 'FAILED']

/**
 * Bảng phiên của SCR-40. `variant="sessions"`: lọc theo pha, độ ưu tiên, người dùng, sắp theo CPU; `variant="queue"`:
 * phiên PENDING theo vị trí hàng đợi (spec 015 FR-012, FR-013).
 */
export function SessionsTab({ variant, me }: { variant: 'sessions' | 'queue'; me: string | undefined }) {
  const { t } = useTranslation('runtime')
  const [scope, setScope] = useState<'active' | 'ended'>('active')
  const [priority, setPriority] = useState<Priority | ''>('')
  const [owner, setOwner] = useState('')
  const [sort, setSort] = useState<'cpu' | 'createdAt'>('cpu')
  const [page, setPage] = useState(0)
  const [terminate, setTerminate] = useState<AdminSession | null>(null)
  const [ended, setEnded] = useState<string | null>(null)
  const [view, setView] = useState<{ s: AdminSession; kind: 'live' | 'recording' } | null>(null)
  const [eventsOf, setEventsOf] = useState<string | null>(null)

  const ownerValid = owner === '' || /^[0-9a-f-]{36}$/i.test(owner)
  const query: ListSessionsQuery =
    variant === 'queue'
      ? { phase: ['PENDING'], sort: 'queuePosition', page, size: PAGE }
      : {
          phase: scope === 'active' ? CURRENT : ENDED,
          sort: scope === 'active' ? sort : 'createdAt',
          page,
          size: PAGE,
          ...(priority ? { priority } : {}),
          ...(owner && ownerValid ? { ownerUserId: owner } : {}),
        }
  const q = useQuery({ queryKey: ['runtime', 'sessions', query], queryFn: () => listSessions(query), refetchInterval: REFRESH_MS })
  const items = q.data?.items ?? []
  const total = q.data?.total ?? 0

  return (
    <div className="space-y-3">
      {variant === 'sessions' && (
        <div className="flex flex-wrap items-end gap-3 text-sm">
          <label className="space-y-1">
            <span className="label-mono block text-muted-foreground">{t('filter.scope')}</span>
            <select className="h-9 border border-rule bg-surface px-2" value={scope} onChange={(e) => { setScope(e.target.value as 'active' | 'ended'); setPage(0) }}>
              <option value="active">{t('filter.active')}</option>
              <option value="ended">{t('filter.ended')}</option>
            </select>
          </label>
          <label className="space-y-1">
            <span className="label-mono block text-muted-foreground">{t('table.priority')}</span>
            <select className="h-9 border border-rule bg-surface px-2" value={priority} onChange={(e) => { setPriority(e.target.value as Priority | ''); setPage(0) }}>
              <option value="">{t('filter.all')}</option>
              {PRIORITIES.map((p) => (
                <option key={p} value={p}>{t(`priority.${p}`)}</option>
              ))}
            </select>
          </label>
          <label className="space-y-1">
            <span className="label-mono block text-muted-foreground">{t('filter.owner')}</span>
            <input
              className="h-9 w-80 border border-rule bg-surface px-2 font-mono"
              value={owner}
              placeholder="00000000-0000-0000-0000-000000000000"
              aria-invalid={!ownerValid}
              onChange={(e) => { setOwner(e.target.value.trim()); setPage(0) }}
            />
          </label>
          {scope === 'active' && (
            <label className="space-y-1">
              <span className="label-mono block text-muted-foreground">{t('filter.sort')}</span>
              <select className="h-9 border border-rule bg-surface px-2" value={sort} onChange={(e) => { setSort(e.target.value as 'cpu' | 'createdAt'); setPage(0) }}>
                <option value="cpu">{t('filter.sortCpu')}</option>
                <option value="createdAt">{t('filter.sortCreated')}</option>
              </select>
            </label>
          )}
        </div>
      )}
      {q.isError && <ProblemAlert problem={q.error as ApiProblem} ns="runtime" />}
      {ended && <EndedNotice id={ended} onDismiss={() => setEnded(null)} />}
      <div className="overflow-x-auto border border-rule">
        <table className="w-full text-sm">
          <thead className="bg-muted">
            <tr className="label-mono text-left text-muted-foreground">
              {variant === 'queue' && <th className="px-3 py-2 font-medium">#</th>}
              <th className="px-3 py-2 font-medium">{t('table.owner')}</th>
              <th className="px-3 py-2 font-medium">{t('table.priority')}</th>
              <th className="px-3 py-2 font-medium">{t('table.profile')}</th>
              <th className="px-3 py-2 font-medium">{t('table.image')}</th>
              <th className="px-3 py-2 font-medium">{t('table.phase')}</th>
              {variant === 'sessions' && <th className="px-3 py-2 text-right font-medium">{t('table.cpu')}</th>}
              {variant === 'sessions' && <th className="px-3 py-2 text-right font-medium">{t('table.memory')}</th>}
              <th className="px-3 py-2 text-right font-medium">{variant === 'queue' ? t('table.waiting') : t('table.remaining')}</th>
              <th className="px-3 py-2" />
            </tr>
          </thead>
          <tbody>
            {items.length === 0 && (
              <tr>
                <td colSpan={10} className="px-3 py-6 text-center text-muted-foreground">
                  {q.isPending ? t('common.loading') : t('table.empty')}
                </td>
              </tr>
            )}
            {items.map((s) => {
              const running = s.phase === 'READY' || s.phase === 'EXPIRING'
              const ended = ENDED.includes(s.phase)
              return (
                <tr key={s.id} className="border-t border-rule/60" data-testid={`session-${s.id}`}>
                  {variant === 'queue' && <td className="px-3 py-2 font-mono">{s.queuePosition ?? '—'}</td>}
                  <td className="px-3 py-2 font-mono" title={s.ownerUserId}>{ownerLabel(s.ownerUserId, me, t)}</td>
                  <td className="px-3 py-2">{t(`priority.${s.priority}`)}</td>
                  <td className="px-3 py-2 font-mono">{s.profile}</td>
                  <td className="max-w-64 truncate px-3 py-2 font-mono" title={s.image}>{s.image}</td>
                  <td className="px-3 py-2"><PhaseBadge phase={s.phase} /></td>
                  {variant === 'sessions' && (
                    <td className="px-3 py-2 text-right font-mono">{s.cpuRatio !== undefined ? `${Math.round(s.cpuRatio * 100)}%` : '—'}</td>
                  )}
                  {variant === 'sessions' && (
                    <td className="px-3 py-2 text-right font-mono">{s.memoryBytes !== undefined ? `${Math.round(s.memoryBytes / 2 ** 20)} MiB` : '—'}</td>
                  )}
                  <td className="px-3 py-2 text-right font-mono">
                    {variant === 'queue' ? elapsed(s.createdAt) : running ? timeLeft(s.expiresAt) : '—'}
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 text-right">
                    <Button size="sm" variant="ghost" onClick={() => setEventsOf(s.id)} title={t('actions.events')}>
                      <ScrollText className="size-4" aria-hidden />
                      <span className="sr-only">{t('actions.events')}</span>
                    </Button>
                    {running && me && (
                      <Button size="sm" variant="ghost" onClick={() => setView({ s, kind: 'live' })} title={t('actions.watch')}>
                        <Eye className="size-4" aria-hidden />
                        <span className="sr-only">{t('actions.watch')}</span>
                      </Button>
                    )}
                    {ended && me && (
                      <Button size="sm" variant="ghost" onClick={() => setView({ s, kind: 'recording' })} title={t('actions.recording')}>
                        <Film className="size-4" aria-hidden />
                        <span className="sr-only">{t('actions.recording')}</span>
                      </Button>
                    )}
                    {!ended && s.phase !== 'LOST' && (
                      <Button size="sm" variant="ghost" onClick={() => setTerminate(s)} title={t('actions.terminate')}>
                        <Square className="size-4 text-danger" aria-hidden />
                        <span className="sr-only">{t('actions.terminate')}</span>
                      </Button>
                    )}
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
      <div className="flex items-center justify-between text-sm">
        <span className="font-mono text-muted-foreground">{t('table.total', { total })}</span>
        <div className="flex gap-2">
          <Button size="sm" variant="outline" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>{t('common.prev')}</Button>
          <Button size="sm" variant="outline" disabled={(page + 1) * PAGE >= total} onClick={() => setPage((p) => p + 1)}>{t('common.next')}</Button>
        </div>
      </div>
      {terminate && <TerminateDialog session={terminate} me={me} onClose={() => setTerminate(null)} onTerminated={() => setEnded(terminate.id)} />}
      {eventsOf && <EventsDialog sessionId={eventsOf} onClose={() => setEventsOf(null)} />}
      {view && me && <LiveViewDialog session={view.s} me={me} kind={view.kind} onClose={() => setView(null)} />}
    </div>
  )
}
