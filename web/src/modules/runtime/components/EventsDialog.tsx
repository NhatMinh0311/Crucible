import { useQuery } from '@tanstack/react-query'
import { X } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { useDialog } from '@/shell/ui/use-dialog'
import { listSessionEvents } from '../api/runtimeApi'

/**
 * Nhật ký sự kiện runtime.* và sổ giờ máy của một phiên (spec 018 FR-013, phục vụ trình diễn): đúng dữ liệu M2, M3 nhận.
 * Dữ liệu có dòng lệnh đã nhập và địa chỉ IP; máy chủ ghi nhật ký mỗi lần đọc.
 */
export function EventsDialog({ sessionId, onClose }: { sessionId: string; onClose: () => void }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const ref = useDialog<HTMLDivElement>(onClose)
  const q = useQuery({ queryKey: ['runtime', 'events', sessionId], queryFn: () => listSessionEvents(sessionId), retry: false })
  const items = q.data?.items ?? []
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4" role="dialog" aria-modal="true" aria-labelledby="events-title">
      <div ref={ref} tabIndex={-1} className="w-full max-w-4xl outline-none">
        <Card className="max-h-[85vh] space-y-3 overflow-auto">
          <div className="flex items-center justify-between">
            <CardTitle id="events-title">{t('events.title')} · <span className="font-mono text-sm">{sessionId.slice(0, 8)}</span></CardTitle>
            <Button size="sm" variant="ghost" onClick={onClose} aria-label={t('common.close')}><X className="size-4" aria-hidden /></Button>
          </div>
          <p className="text-xs text-muted-foreground">{t('events.note')}</p>
          {q.isError && <ProblemAlert problem={q.error as ApiProblem} ns="runtime" />}
          {q.data?.usage && (
            <p className="border border-rule bg-accent px-3 py-2 text-sm" data-testid="events-usage">
              {t('events.usage', { minutes: q.data.usage.minutes, account: q.data.usage.quotaAccountRef, week: fmt.date(q.data.usage.weekStartsAt) })}
            </p>
          )}
          <table className="w-full text-sm">
            <thead>
              <tr className="label-mono text-left text-muted-foreground">
                <th className="py-1 font-medium">#</th>
                <th className="py-1 font-medium">{t('events.type')}</th>
                <th className="py-1 font-medium">{t('events.createdAt')}</th>
                <th className="py-1 font-medium">{t('events.sent')}</th>
                <th className="py-1 font-medium">{t('events.data')}</th>
              </tr>
            </thead>
            <tbody>
              {items.length === 0 && (
                <tr><td colSpan={5} className="py-4 text-center text-muted-foreground">{q.isPending ? t('common.loading') : t('events.empty')}</td></tr>
              )}
              {items.map((e) => (
                <tr key={e.id} className="border-t border-rule/60 align-top" data-testid={`event-${e.sequence}`}>
                  <td className="py-1 pr-2 font-mono">{e.sequence}</td>
                  <td className="py-1 pr-2 font-mono">{e.type}</td>
                  <td className="py-1 pr-2 font-mono whitespace-nowrap">{fmt.dateTime(e.createdAt)}</td>
                  <td className="py-1 pr-2">{e.sentAt ? t('events.sentYes') : t('events.sentNo')}</td>
                  <td className="py-1">
                    <details>
                      <summary className="cursor-pointer font-mono text-xs text-muted-foreground">{Object.keys(e.data).join(', ') || '{}'}</summary>
                      <pre className="mt-1 max-h-48 overflow-auto whitespace-pre-wrap break-all bg-muted p-2 font-mono text-xs">{JSON.stringify(e.data, null, 2)}</pre>
                    </details>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </Card>
      </div>
    </div>
  )
}
