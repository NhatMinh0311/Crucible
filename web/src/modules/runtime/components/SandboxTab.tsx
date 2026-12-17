import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Film, Play, ScrollText, Square, TerminalSquare } from 'lucide-react'
import { useCallback, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { cn } from '@/shell/ui/cn'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { SectionLabel } from '@/shell/ui/section-label'
import {
  createSession,
  extendSession,
  listSessions,
  PRIORITIES,
  PROFILES,
  type AdminSession,
  type Phase,
  type Priority,
  type Profile,
} from '../api/runtimeApi'
import { DEMO_IMAGES } from './demoImages'
import { PhaseBadge } from './PhaseBadge'
import { RecordingPlayer } from './RecordingPlayer'
import { REFRESH_MS } from './refresh'
import { applyFrame, SessionStatusBar, type Warnings } from './SessionStatusBar'
import { AdvancedEnvironment, advancedEnvironment, advancedErrors, DEFAULT_ADVANCED, type Advanced } from './AdvancedEnvironment'
import { EndedNotice } from './EndedNotice'
import { EventsDialog } from './EventsDialog'
import { ExecPanel } from './ExecPanel'
import { Terminal } from './Terminal'
import { TerminateDialog } from './TerminateDialog'
import type { ServerFrame } from './terminalProtocol'

const ALL_PHASES: Phase[] = ['PENDING', 'PROVISIONING', 'READY', 'EXPIRING', 'LOST', 'TERMINATED', 'FAILED']
const MAX_BATCH = 10
const FAST_REFRESH_MS = 1000

/**
 * Phòng thử (spec 015 FR-016): quản trị viên tự tạo phiên cho chính mình, dùng terminal, gia hạn, kết thúc, xem lại bản
 * ghi; trình diễn M1 khi chưa có giao diện của M2, M3. Mỗi người một phiên PRACTICE, một phiên EXAM chưa kết thúc;
 * nhiều phiên cùng lúc dùng LAB_CI.
 */
export function SandboxTab({ me }: { me: string }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const qc = useQueryClient()
  const [image, setImage] = useState(DEMO_IMAGES[0] ?? '')
  const [profile, setProfile] = useState<Profile>('small')
  const [priority, setPriority] = useState<Priority>('PRACTICE')
  // Ô số giữ dạng chuỗi để xóa hẳn rồi gõ lại được; chỉ kiểm khoảng khi tạo phiên.
  const [ttlText, setTtlText] = useState('30')
  const [countText, setCountText] = useState('1')
  const ttl = /^\d+$/.test(ttlText) ? Number(ttlText) : NaN
  const count = /^\d+$/.test(countText) ? Number(countText) : NaN
  const ttlOk = ttl >= 10 && ttl <= 480
  // idleMinutes, maxExtensionMinutes của phiên thử (khoảng theo RenderedEnvironment); phiên thật lấy từ đặc tả bài lab.
  const [idleText, setIdleText] = useState('15')
  const [extText, setExtText] = useState('30')
  const idle = /^\d+$/.test(idleText) ? Number(idleText) : NaN
  const ext = /^\d+$/.test(extText) ? Number(extText) : NaN
  const idleOk = priority !== 'PRACTICE' || (idle >= 5 && idle <= 60)
  const extOk = priority !== 'PRACTICE' || (ext >= 0 && ext <= 60)
  const countOk = priority !== 'LAB_CI' || (count >= 1 && count <= MAX_BATCH)
  const [reservationRef, setReservationRef] = useState('')
  const [advanced, setAdvanced] = useState<Advanced>(DEFAULT_ADVANCED)
  const advancedOk = advancedErrors(advanced).length === 0
  const [eventsOf, setEventsOf] = useState<string | null>(null)
  const [selected, setSelected] = useState<string | null>(null)
  const [warnings, setWarnings] = useState<Warnings>({})

  const mine = useQuery({
    queryKey: ['runtime', 'sessions', 'mine', me],
    queryFn: () => listSessions({ ownerUserId: me, phase: ALL_PHASES, sort: 'createdAt', size: 15 }),
    // Phiên đang chờ hoặc đang dựng: hỏi mỗi giây để mở terminal ngay khi READY (dựng dưới gVisor mất dưới 1–2 giây).
    refetchInterval: (q) =>
      q.state.data?.items.some((s) => s.phase === 'PENDING' || s.phase === 'PROVISIONING') ? FAST_REFRESH_MS : REFRESH_MS,
  })
  const refresh = useCallback(() => qc.invalidateQueries({ queryKey: ['runtime'] }), [qc])

  const create = useMutation({
    mutationFn: async () => {
      const n = priority === 'LAB_CI' ? count : 1
      const out = []
      for (let i = 0; i < n; i++) {
        out.push(
          await createSession({
            ownerUserId: me, priority, quotaAccountRef: `demo:${me}`, recordInput: false,
            ...(priority === 'EXAM' && reservationRef ? { reservationRef } : {}),
            environment: { image, profile, ttlMinutes: ttl, idleMinutes: priority === 'PRACTICE' ? idle : 15, maxExtensionMinutes: priority === 'PRACTICE' ? ext : 0, ...advancedEnvironment(advanced) },
          }),
        )
      }
      return out
    },
    onSuccess: (created) => {
      if (created[0]) {
        setSelected(created[0].id)
        setWarnings({})
      }
      void refresh()
    },
  })
  const extend = useMutation({ mutationFn: (id: string) => extendSession(id, 15), onSuccess: refresh })
  const [confirmEnd, setConfirmEnd] = useState(false)
  const [endedId, setEndedId] = useState<string | null>(null)

  const onFrame = useCallback(
    (f: ServerFrame) => {
      setWarnings((w) => applyFrame(w, f))
      if (f.type === 'status' || f.type === 'expiring' || f.type === 'closing') void refresh()
    },
    [refresh],
  )

  const items = mine.data?.items ?? []
  const current: AdminSession | undefined = items.find((s) => s.id === selected)
  const running = current && (current.phase === 'READY' || current.phase === 'EXPIRING')
  const ended = current && (current.phase === 'TERMINATED' || current.phase === 'FAILED')
  const field = 'h-9 w-full border border-rule bg-surface px-2 font-mono'

  return (
    <div className="grid grid-cols-1 gap-4 xl:grid-cols-[22rem_minmax(0,1fr)]">
      <div className="space-y-4">
        <Card className="space-y-3">
          <SectionLabel index="01">{t('sandbox.create')}</SectionLabel>
          <label className="block space-y-1 text-sm">
            <span className="label-mono block text-muted-foreground">{t('sandbox.image')}</span>
            <input className={field} value={image} list="demo-images" onChange={(e) => setImage(e.target.value)} />
            <datalist id="demo-images">{DEMO_IMAGES.map((i) => <option key={i} value={i} />)}</datalist>
          </label>
          <div className="grid grid-cols-2 gap-2 text-sm">
            <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('table.profile')}</span>
              <select className={field} value={profile} onChange={(e) => setProfile(e.target.value as Profile)}>
                {PROFILES.map((p) => <option key={p} value={p}>{p}</option>)}
              </select></label>
            <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('table.priority')}</span>
              <select className={field} value={priority} onChange={(e) => setPriority(e.target.value as Priority)}>
                {PRIORITIES.map((p) => <option key={p} value={p}>{t(`priority.${p}`)}</option>)}
              </select></label>
            <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('sandbox.ttl')}</span>
              <input type="number" min={10} max={480} className={cn(field, !ttlOk && 'border-danger')} value={ttlText} aria-invalid={!ttlOk}
                onChange={(e) => setTtlText(e.target.value)} /></label>
            {/* Chỉ phiên PRACTICE bị kết thúc khi không hoạt động (BR-M1.9) và được gia hạn. */}
            {priority === 'PRACTICE' && (
              <>
            <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('sandbox.idle')}</span>
              <input type="number" min={5} max={60} className={cn(field, !idleOk && 'border-danger')} value={idleText} aria-invalid={!idleOk}
                onChange={(e) => setIdleText(e.target.value)} /></label>
            <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('sandbox.extension')}</span>
              <input type="number" min={0} max={60} className={cn(field, !extOk && 'border-danger')} value={extText} aria-invalid={!extOk}
                onChange={(e) => setExtText(e.target.value)} /></label>
              </>
            )}
            {priority === 'LAB_CI' && (
              <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('sandbox.count')}</span>
                <input type="number" min={1} max={MAX_BATCH} className={cn(field, !countOk && 'border-danger')} value={countText}
                  aria-invalid={!countOk} onChange={(e) => setCountText(e.target.value)} /></label>
            )}
            {priority === 'EXAM' && (
              <label className="col-span-2 space-y-1"><span className="label-mono block text-muted-foreground">{t('sandbox.reservationRef')}</span>
                <input className={field} value={reservationRef} onChange={(e) => setReservationRef(e.target.value)} /></label>
            )}
          </div>
          <AdvancedEnvironment value={advanced} onChange={setAdvanced} />
          {!advancedOk && <p role="status" className="text-xs text-danger">{t('advanced.invalid')}</p>}
          <p className="text-xs text-muted-foreground">{t('sandbox.hint', { quota: `demo:${me.slice(0, 8)}…` })}</p>
          {create.isError && <ProblemAlert problem={create.error as ApiProblem} ns="runtime" />}
          <Button className="w-full" onClick={() => create.mutate()} disabled={create.isPending || !image || !ttlOk || !countOk || !idleOk || !extOk || !advancedOk}>
            <Play className="size-4" aria-hidden />
            {t('sandbox.submit')}
          </Button>
        </Card>
        <Card className="space-y-2">
          <SectionLabel index="02">{t('sandbox.mine')}</SectionLabel>
          {mine.isError && <ProblemAlert problem={mine.error as ApiProblem} ns="runtime" />}
          {items.length === 0 && <p className="text-sm text-muted-foreground">{t('table.empty')}</p>}
          <ul className="divide-y divide-rule/60">
            {items.map((s) => (
              <li key={s.id}>
                <button
                  type="button"
                  className={`flex w-full items-center justify-between gap-2 px-1 py-2 text-left text-sm hover:bg-accent ${s.id === selected ? 'bg-accent' : ''}`}
                  onClick={() => { setSelected(s.id); setWarnings({}); setEndedId(null); setConfirmEnd(false) }}
                >
                  <span className="min-w-0">
                    <span className="block font-mono">{s.id.slice(0, 8)} · {t(`priority.${s.priority}`)} · {s.profile}</span>
                    <span className="block text-xs text-muted-foreground">{fmt.dateTime(s.createdAt)}</span>
                  </span>
                  <PhaseBadge phase={s.phase} />
                </button>
              </li>
            ))}
          </ul>
        </Card>
      </div>
      <div className="space-y-3">
        {!current && (
          <Card className="py-12 text-center text-sm text-muted-foreground">
            <TerminalSquare className="mx-auto mb-3 size-10" aria-hidden />
            {t('sandbox.empty')}
          </Card>
        )}
        {current && (
          <>
            <div className="flex items-start gap-2">
              <div className="min-w-0 flex-1">
                <SessionStatusBar session={current} warnings={warnings} onExtend={() => extend.mutate(current.id)} extending={extend.isPending} />
              </div>
              <Button variant="outline" size="md" onClick={() => setEventsOf(current.id)}>
                <ScrollText className="size-4" aria-hidden />
                {t('actions.events')}
              </Button>
              {!ended && current.phase !== 'LOST' && (
                <Button variant="danger" size="md" onClick={() => setConfirmEnd(true)}>
                  <Square className="size-4" aria-hidden />
                  {t('actions.terminate')}
                </Button>
              )}
            </div>
            {extend.isError && <ProblemAlert problem={extend.error as ApiProblem} ns="runtime" />}
            {endedId === current.id && <EndedNotice id={current.id} onDismiss={() => setEndedId(null)} />}
            {confirmEnd && !ended && current.phase !== 'LOST' && (
              <TerminateDialog session={current} me={me} onClose={() => setConfirmEnd(false)} onTerminated={() => setEndedId(current.id)} />
            )}
            {running && <Terminal key={current.id} sessionId={current.id} mode="INTERACTIVE" onFrame={onFrame} />}
            {running && <ExecPanel key={`exec-${current.id}`} sessionId={current.id} />}
            {eventsOf && <EventsDialog sessionId={eventsOf} onClose={() => setEventsOf(null)} />}
            {ended && (
              <div className="space-y-2">
                <SectionLabel>
                  <Film className="mr-1 inline size-3.5" aria-hidden />
                  {t('view.recordingTitle')}
                </SectionLabel>
                <RecordingPlayer key={current.id} sessionId={current.id} />
              </div>
            )}
            {current.failureDetail && (
              <Card>
                <CardTitle className="text-base">{t('sandbox.failure')}</CardTitle>
                <p className="mt-1 text-sm">{current.failureDetail}</p>
              </Card>
            )}
          </>
        )}
      </div>
    </div>
  )
}
