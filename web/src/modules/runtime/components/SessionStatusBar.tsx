import { AlertTriangle, Clock, Plus } from 'lucide-react'
import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@/shell/ui/button'
import { useFormat } from '@/shell/i18n/format'
import type { Session } from '../api/runtimeApi'
import type { ServerFrame } from './terminalProtocol'
import { PhaseBadge } from './PhaseBadge'

export type Warnings = Partial<Record<'IDLE' | 'CPU_ABUSE', string>>

/** Áp khung trạng thái của terminal vào danh sách cảnh báo đang hiển thị. */
export function applyFrame(w: Warnings, f: ServerFrame): Warnings {
  if (f.type === 'warning') return { ...w, [f.code]: f.terminateAt }
  if (f.type === 'warning-cleared') {
    const next = { ...w }
    delete next[f.code]
    return next
  }
  return w
}

function remaining(until: string | undefined, now: number) {
  if (!until) return undefined
  const s = Math.max(0, Math.floor((new Date(until).getTime() - now) / 1000))
  const mm = String(Math.floor(s / 60)).padStart(2, '0')
  const ss = String(s % 60).padStart(2, '0')
  return `${mm}:${ss}`
}

/**
 * Thanh trạng thái phiên (CR-MOD-M1 mục 9): pha, vị trí hàng đợi, thời gian còn lại, gia hạn, cảnh báo không hoạt động
 * và dùng CPU bất thường.
 */
export function SessionStatusBar({ session, warnings, onExtend, extending }: {
  session: Session
  warnings: Warnings
  onExtend?: () => void
  extending?: boolean
}) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const [now, setNow] = useState(() => Date.now())
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(id)
  }, [])
  const running = session.phase === 'READY' || session.phase === 'EXPIRING'
  const left = running ? remaining(session.expiresAt, now) : undefined
  return (
    <div className="space-y-2">
      <div className="flex flex-wrap items-center gap-3 border border-rule bg-surface px-3 py-2 text-sm">
        <PhaseBadge phase={session.phase} />
        {session.phase === 'PENDING' && session.queuePosition && (
          <span className="font-mono">{t('status.queuePosition', { position: session.queuePosition })}</span>
        )}
        {left && (
          <span className={session.phase === 'EXPIRING' ? 'font-mono font-semibold text-signal' : 'font-mono'}>
            <Clock className="mr-1 inline size-3.5" aria-hidden />
            {t('status.remaining', { time: left })}
          </span>
        )}
        {session.endReason && <span className="label-mono text-muted-foreground">{t(`endReason.${session.endReason}`)}</span>}
        {running && onExtend && (
          <Button size="sm" variant="outline" className="ml-auto" onClick={onExtend} disabled={extending}>
            <Plus className="size-3.5" aria-hidden />
            {t('status.extend')}
          </Button>
        )}
      </div>
      {(['IDLE', 'CPU_ABUSE'] as const).map(
        (code) =>
          warnings[code] && (
            <div key={code} role="alert" className="flex items-center gap-2 border border-signal bg-signal-soft px-3 py-2 text-sm">
              <AlertTriangle className="size-4 text-signal" aria-hidden />
              {t(`status.warning.${code}`, { time: fmt.time(warnings[code]!) })}
            </div>
          ),
      )}
    </div>
  )
}
