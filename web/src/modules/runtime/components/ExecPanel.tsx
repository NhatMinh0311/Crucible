import { useMutation } from '@tanstack/react-query'
import { Play } from 'lucide-react'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card } from '@/shell/ui/card'
import { cn } from '@/shell/ui/cn'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { SectionLabel } from '@/shell/ui/section-label'
import { execInSession } from '../api/runtimeApi'

/** Thời hạn tối đa theo mục đích (hợp đồng ExecRequest): CHECK 15 giây, RESTORE 60 giây. */
export const MAX_TIMEOUT = { CHECK: 15, RESTORE: 60 } as const
const MAX_SCRIPT = 16384

/**
 * Chạy lệnh kiểm tra hoặc khôi phục trên phiên thử của chính quản trị viên (spec 018 FR-011, phục vụ trình diễn): M2 dùng
 * cùng API để chấm từng bước. Script CHECK chạy bằng /.crucible-bin/sh, PATH tối giản (CR-DOC-03 mục 7).
 */
export function ExecPanel({ sessionId }: { sessionId: string }) {
  const { t } = useTranslation('runtime')
  const [purpose, setPurpose] = useState<'CHECK' | 'RESTORE'>('CHECK')
  const [timeoutText, setTimeoutText] = useState('10')
  const [script, setScript] = useState('test -f /etc/nginx/nginx.conf && echo OK')
  const timeoutSeconds = /^\d+$/.test(timeoutText) ? Number(timeoutText) : NaN
  const timeoutOk = timeoutSeconds >= 1 && timeoutSeconds <= MAX_TIMEOUT[purpose]
  const scriptOk = script.trim().length > 0 && script.length <= MAX_SCRIPT
  const run = useMutation({ mutationFn: () => execInSession(sessionId, { purpose, script, timeoutSeconds }) })
  const r = run.data
  const field = 'h-9 border border-rule bg-surface px-2 font-mono focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring'
  return (
    <Card className="space-y-3">
      <SectionLabel index="03">{t('exec.title')}</SectionLabel>
      <p className="text-xs text-muted-foreground">{t('exec.note')}</p>
      <div className="flex flex-wrap items-end gap-3 text-sm">
        <label className="space-y-1">
          <span className="label-mono block text-muted-foreground">{t('exec.purpose')}</span>
          <select className={field} value={purpose} onChange={(e) => setPurpose(e.target.value as 'CHECK' | 'RESTORE')}>
            <option value="CHECK">{t('exec.purposes.CHECK')}</option>
            <option value="RESTORE">{t('exec.purposes.RESTORE')}</option>
          </select>
        </label>
        <label className="space-y-1">
          <span className="label-mono block text-muted-foreground">{t('exec.timeout', { max: MAX_TIMEOUT[purpose] })}</span>
          <input type="number" className={cn(field, 'w-24', !timeoutOk && 'border-danger')} value={timeoutText} aria-invalid={!timeoutOk}
            onChange={(e) => setTimeoutText(e.target.value)} />
        </label>
        <Button onClick={() => run.mutate()} disabled={!timeoutOk || !scriptOk || run.isPending}>
          <Play className="size-4" aria-hidden />
          {t('exec.run')}
        </Button>
      </div>
      <label className="block space-y-1 text-sm">
        <span className="label-mono block text-muted-foreground">{t('exec.script')}</span>
        <textarea className="h-28 w-full border border-rule bg-surface p-2 font-mono text-xs" value={script} onChange={(e) => setScript(e.target.value)} />
      </label>
      {run.isError && <ProblemAlert problem={run.error as ApiProblem} ns="runtime" />}
      {r && (
        <div className="space-y-2 text-sm" data-testid="exec-result">
          <div className="flex flex-wrap gap-4 font-mono">
            <span>{t('exec.exitCode')}: <strong className={r.exitCode === 0 ? 'text-success' : 'text-danger'}>{r.exitCode}</strong></span>
            <span>{t('exec.duration', { ms: r.durationMs })}</span>
            {r.timedOut && <span className="text-signal">{t('exec.timedOut')}</span>}
            {r.invalidCommand && <span className="text-signal">{t('exec.invalidCommand')}</span>}
          </div>
          <Output label="stdout" text={r.stdout} />
          <Output label="stderr" text={r.stderr} />
        </div>
      )}
    </Card>
  )
}

function Output({ label, text }: { label: string; text: string }) {
  return (
    <div>
      <span className="label-mono text-muted-foreground">{label}</span>
      <pre className="max-h-48 overflow-auto whitespace-pre-wrap break-all border border-rule bg-terminal p-2 font-mono text-xs text-terminal-foreground">{text || '—'}</pre>
    </div>
  )
}
