import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ChevronLeft, ChevronRight, Plus, Trash2 } from 'lucide-react'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card } from '@/shell/ui/card'
import { cn } from '@/shell/ui/cn'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  cancelReservation,
  createReservation,
  getCapacity,
  findCapacityWindows,
  listReservations,
  PROFILES,
  resizeReservation,
  type Profile,
  type Reservation,
} from '../api/runtimeApi'
import { DEMO_IMAGES } from './demoImages'
import { REFRESH_MS } from './refresh'
import { fromVnInput, toVnInput, vnWeekStart } from './vnTime'

const WEEK = 7 * 24 * 3600_000

type Problem = ApiProblem & { capacity?: { profile: Profile; requiredSlots: number; availableSlots: number } }

/** Đặt trước theo tuần: xem, tạo, đổi số chỗ, hủy; thiếu chỗ thì gợi ý khung giờ (spec 015 FR-014). */
export function ReservationsTab({ me }: { me: string | undefined }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const qc = useQueryClient()
  const [week, setWeek] = useState(() => vnWeekStart(new Date()))
  const [creating, setCreating] = useState(false)
  const to = new Date(week.getTime() + WEEK)
  const q = useQuery({
    queryKey: ['runtime', 'reservations', week.toISOString()],
    queryFn: () => listReservations(week, to),
    refetchInterval: REFRESH_MS,
  })
  const refresh = () => qc.invalidateQueries({ queryKey: ['runtime'] })
  const cancel = useMutation({ mutationFn: (id: string) => cancelReservation(id), onSuccess: refresh })
  const resize = useMutation({
    mutationFn: (v: { id: string; body: { slots?: number; startsAt?: string; endsAt?: string } }) => resizeReservation(v.id, v.body),
    onSuccess: refresh,
  })
  const items = q.data?.items ?? []

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center gap-2">
        <Button size="sm" variant="outline" onClick={() => setWeek(new Date(week.getTime() - WEEK))} aria-label={t('reservations.prevWeek')}>
          <ChevronLeft className="size-4" aria-hidden />
        </Button>
        <span className="font-mono text-sm">
          {fmt.date(week)} – {fmt.date(new Date(to.getTime() - 1))}
        </span>
        <Button size="sm" variant="outline" onClick={() => setWeek(new Date(week.getTime() + WEEK))} aria-label={t('reservations.nextWeek')}>
          <ChevronRight className="size-4" aria-hidden />
        </Button>
        <Button size="sm" className="ml-auto" onClick={() => setCreating((v) => !v)}>
          <Plus className="size-4" aria-hidden />
          {t('reservations.create')}
        </Button>
      </div>
      {creating && <CreateReservation me={me} onDone={() => { setCreating(false); void refresh() }} />}
      {(q.isError || cancel.isError || resize.isError) && (
        <ProblemAlert problem={(q.error ?? cancel.error ?? resize.error) as ApiProblem} ns="runtime" />
      )}
      <div className="overflow-x-auto border border-rule">
        <table className="w-full text-sm">
          <thead className="bg-muted">
            <tr className="label-mono text-left text-muted-foreground">
              <th className="px-3 py-2 font-medium">{t('reservations.ref')}</th>
              <th className="px-3 py-2 font-medium">{t('reservations.quota')}</th>
              <th className="px-3 py-2 font-medium">{t('table.profile')}</th>
              <th className="px-3 py-2 font-medium">{t('reservations.window')}</th>
              <th className="px-3 py-2 text-right font-medium">{t('reservations.slots')}</th>
              <th className="px-3 py-2" />
            </tr>
          </thead>
          <tbody>
            {items.length === 0 && (
              <tr>
                <td colSpan={6} className="px-3 py-6 text-center text-muted-foreground">{q.isPending ? t('common.loading') : t('table.empty')}</td>
              </tr>
            )}
            {items.map((r) => (
              <ReservationRow key={r.id} r={r} onResize={(body) => resize.mutate({ id: r.id, body })} onCancel={() => {
                if (window.confirm(t('reservations.confirmCancel', { ref: r.reservationRef }))) cancel.mutate(r.id)
              }} />
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-xs text-muted-foreground">{t('reservations.note')}</p>
    </div>
  )
}

/** Ngày giờ hợp lệ từ ô `datetime-local`; ô rỗng hoặc nhập dở cho undefined. */
function validDate(value: string): Date | undefined {
  const d = fromVnInput(value)
  return value && !Number.isNaN(d.getTime()) ? d : undefined
}

type ResizeBody = { slots?: number; startsAt?: string; endsAt?: string }

/** Một đặt trước: đổi số chỗ hoặc khung giờ (giờ chỉ đổi được trước khi bắt đầu giữ chỗ, máy chủ kiểm), hủy. */
export function ReservationRow({ r, onResize, onCancel }: { r: Reservation; onResize: (body: ResizeBody) => void; onCancel: () => void }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const [editing, setEditing] = useState(false)
  const [slots, setSlots] = useState(r.slots)
  const [start, setStart] = useState(() => toVnInput(new Date(r.startsAt)))
  const [end, setEnd] = useState(() => toVnInput(new Date(r.endsAt)))
  // Mở sửa: nạp giá trị mới nhất, tránh ghi đè thay đổi của nơi khác bằng dữ liệu cũ (review PR #97).
  const startEdit = () => {
    setSlots(r.slots)
    setStart(toVnInput(new Date(r.startsAt)))
    setEnd(toVnInput(new Date(r.endsAt)))
    setEditing(true)
  }
  const s = validDate(start)
  const e = validDate(end)
  const body: ResizeBody = {}
  if (slots !== r.slots) body.slots = slots
  // So theo giá trị ô (phút): giờ có giây lẻ không bị gửi lại khi chỉ đổi số chỗ; đổi giờ sau khi giữ chỗ bị từ chối.
  if (s && start !== toVnInput(new Date(r.startsAt))) body.startsAt = s.toISOString()
  if (e && end !== toVnInput(new Date(r.endsAt))) body.endsAt = e.toISOString()
  const valid = Number.isInteger(slots) && slots >= 1 && !!s && !!e && s < e
  const field = 'h-8 border border-rule bg-surface px-1 font-mono'
  return (
    <tr className="border-t border-rule/60">
      <td className="px-3 py-2 font-mono">{r.reservationRef}</td>
      <td className="px-3 py-2 font-mono">{r.quotaAccountRef}</td>
      <td className="px-3 py-2 font-mono">{r.profile}</td>
      <td className="px-3 py-2 font-mono">
        {editing ? (
          <span className="flex gap-1">
            <input type="datetime-local" className={field} value={start} aria-label={t('reservations.start')} onChange={(ev) => setStart(ev.target.value)} />
            <input type="datetime-local" className={field} value={end} aria-label={t('reservations.end')} onChange={(ev) => setEnd(ev.target.value)} />
          </span>
        ) : (
          <>{fmt.dateTime(r.startsAt)} – {fmt.time(r.endsAt)}</>
        )}
      </td>
      <td className="px-3 py-2 text-right font-mono">
        {r.slotsInUse} /{' '}
        {editing ? (
          <input type="number" min={Math.max(1, r.slotsInUse)} className={`${field} w-16 text-right`} value={Number.isNaN(slots) ? '' : slots}
            aria-label={t('reservations.slots')} onChange={(ev) => setSlots(ev.target.valueAsNumber)} />
        ) : (
          r.slots
        )}
      </td>
      <td className="whitespace-nowrap px-3 py-2 text-right">
        {editing ? (
          <>
            <Button size="sm" variant="outline" disabled={!valid || Object.keys(body).length === 0} onClick={() => { onResize(body); setEditing(false) }}>
              {t('reservations.save')}
            </Button>
            <Button size="sm" variant="ghost" onClick={() => setEditing(false)}>{t('common.cancel')}</Button>
          </>
        ) : (
          <Button size="sm" variant="outline" onClick={startEdit}>{t('reservations.edit')}</Button>
        )}
        <Button size="sm" variant="ghost" onClick={onCancel} title={t('reservations.cancel')}>
          <Trash2 className="size-4 text-danger" aria-hidden />
          <span className="sr-only">{t('reservations.cancel')}</span>
        </Button>
      </td>
    </tr>
  )
}

/** Mã đặt trước theo mẫu `Ref` của hợp đồng (`^[a-z]+:[A-Za-z0-9-]{1,64}$`). */
export const demoReservationRef = (now: number = Date.now()) => `demo:exam-${now.toString(36)}`

function CreateReservation({ me, onDone }: { me: string | undefined; onDone: () => void }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const soon = new Date(Date.now() + 10 * 60_000)
  const [ref, setRef] = useState(() => demoReservationRef())
  const [quota, setQuota] = useState(me ? `demo:${me}` : 'demo:admin')
  const [profile, setProfile] = useState<Profile>('small')
  const [slots, setSlots] = useState(2)
  const [start, setStart] = useState(() => toVnInput(soon))
  const [end, setEnd] = useState(() => toVnInput(new Date(soon.getTime() + 3600_000)))
  const [image, setImage] = useState(DEMO_IMAGES[0] ?? '')
  // Ô ngày giờ rỗng hoặc nhập dở: không dựng yêu cầu, không tìm khung giờ (review PR #97).
  const startsAt = validDate(start)
  const endsAt = validDate(end)
  const minutes = startsAt && endsAt ? Math.round((endsAt.getTime() - startsAt.getTime()) / 60_000) : 0
  const valid = !!startsAt && !!endsAt && minutes >= 15 && Number.isInteger(slots) && slots >= 1 && !!ref && !!quota && !!image
  const m = useMutation({
    mutationFn: () =>
      createReservation({
        reservationRef: ref, quotaAccountRef: quota, profile, slots,
        startsAt: startsAt!.toISOString(), endsAt: endsAt!.toISOString(), warmImages: [image],
      }),
    onSuccess: onDone,
  })
  // Xem trước sức chứa của khung trước khi tạo (spec 018 FR-012).
  const cap = useQuery({
    queryKey: ['runtime', 'capacity', profile, startsAt?.toISOString(), endsAt?.toISOString()],
    enabled: !!startsAt && !!endsAt && startsAt < endsAt,
    queryFn: () => getCapacity({ profile, from: startsAt!.toISOString(), to: endsAt!.toISOString() }),
    retry: false,
    placeholderData: (prev) => prev, // giữ số cũ khi đổi giờ, tránh nhấp nháy
  })
  const shortage = (m.error as Problem | null)?.capacity
  const windows = useQuery({
    queryKey: ['runtime', 'windows', profile, slots, startsAt?.toISOString(), minutes],
    enabled: !!shortage && valid,
    queryFn: () => findCapacityWindows({ profile, slots, durationMinutes: minutes, from: startsAt!.toISOString() }),
  })
  const field = 'h-9 border border-rule bg-surface px-2 font-mono'
  return (
    <Card className="space-y-3">
      <div className="grid grid-cols-1 gap-3 text-sm md:grid-cols-3">
        <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('reservations.ref')}</span>
          <input className={`${field} w-full`} value={ref} onChange={(e) => setRef(e.target.value)} /></label>
        <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('reservations.quota')}</span>
          <input className={`${field} w-full`} value={quota} onChange={(e) => setQuota(e.target.value)} /></label>
        <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('sandbox.image')}</span>
          <input className={`${field} w-full`} value={image} list="reservation-images" onChange={(e) => setImage(e.target.value)} />
          <datalist id="reservation-images">{DEMO_IMAGES.map((i) => <option key={i} value={i} />)}</datalist></label>
        <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('table.profile')}</span>
          <select className={`${field} w-full`} value={profile} onChange={(e) => setProfile(e.target.value as Profile)}>
            {PROFILES.map((p) => <option key={p} value={p}>{p}</option>)}
          </select></label>
        <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('reservations.slots')}</span>
          <input type="number" min={1} className={`${field} w-full`} value={Number.isNaN(slots) ? '' : slots} onChange={(e) => setSlots(e.target.valueAsNumber)} /></label>
        <div className="grid grid-cols-2 gap-2">
          <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('reservations.start')}</span>
            <input type="datetime-local" className={`${field} w-full`} value={start} onChange={(e) => setStart(e.target.value)} /></label>
          <label className="space-y-1"><span className="label-mono block text-muted-foreground">{t('reservations.end')}</span>
            <input type="datetime-local" className={`${field} w-full`} value={end} onChange={(e) => setEnd(e.target.value)} /></label>
        </div>
      </div>
      {cap.isError && <ProblemAlert problem={cap.error as ApiProblem} ns="runtime" />}
      {cap.data && (
        <p data-testid="capacity-preview" className={cn('border px-3 py-2 text-sm', slots > cap.data.availableSlots ? 'border-signal bg-signal-soft' : 'border-rule bg-accent')}>
          {t('reservations.capacityPreview', { available: cap.data.availableSlots, reserved: cap.data.reservedSlots, total: cap.data.totalSlots })}
          {slots > cap.data.availableSlots && <> {t('reservations.capacityShort', { slots })}</>}
        </p>
      )}
      {m.isError && <ProblemAlert problem={m.error as ApiProblem} ns="runtime" />}
      {shortage && (
        <div className="space-y-1 text-sm">
          <p>{t('reservations.shortage', { required: shortage.requiredSlots, available: shortage.availableSlots })}</p>
          {(windows.data?.windows ?? []).length > 0 && (
            <ul className="space-y-1">
              {windows.data!.windows.map((w) => (
                <li key={w.startsAt}>
                  <Button size="sm" variant="outline" onClick={() => { setStart(toVnInput(new Date(w.startsAt))); setEnd(toVnInput(new Date(w.endsAt))); m.reset() }}>
                    {fmt.dateTime(w.startsAt)} – {fmt.time(w.endsAt)}
                  </Button>
                </li>
              ))}
            </ul>
          )}
        </div>
      )}
      <div className="flex justify-end">
        {!valid && <span className="mr-3 self-center text-xs text-muted-foreground">{t('reservations.invalid')}</span>}
        <Button onClick={() => m.mutate()} disabled={m.isPending || !valid}>{t('reservations.submit')}</Button>
      </div>
    </Card>
  )
}
