import { useMutation, useQueryClient } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { terminateSession, type AdminSession } from '../api/runtimeApi'
import { ownerLabel, timeLeft } from './sessionText'
import { useDialog } from '@/shell/ui/use-dialog'

/** Hộp xác nhận kết thúc phiên với lý do ADMIN (spec 015 FR-012); không bắt nhập ghi chú. */
export function TerminateDialog({ session, me, onClose, onTerminated }: {
  session: Pick<AdminSession, 'id' | 'ownerUserId' | 'image' | 'expiresAt'>
  me: string | undefined
  onClose: () => void
  /** Gọi khi kết thúc thành công, trước khi đóng hộp (để hiện thông báo). */
  onTerminated?: () => void
}) {
  const { t } = useTranslation('runtime')
  const qc = useQueryClient()
  const m = useMutation({
    mutationFn: () => terminateSession(session.id),
    onSuccess: async () => {
      onTerminated?.()
      await qc.invalidateQueries({ queryKey: ['runtime'] })
      onClose()
    },
  })
  const left = timeLeft(session.expiresAt)
  const dialog = useDialog<HTMLDivElement>(onClose)
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4" role="dialog" aria-modal="true" aria-labelledby="terminate-title">
      <div ref={dialog} tabIndex={-1} className="w-full max-w-md outline-none">
      <Card className="space-y-4">
        <CardTitle id="terminate-title">{t('terminate.title')}</CardTitle>
        <dl className="space-y-1 text-sm">
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('table.owner')}</dt>
            <dd className="font-mono">{ownerLabel(session.ownerUserId, me, t)}</dd>
          </div>
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('table.image')}</dt>
            <dd className="truncate font-mono">{session.image}</dd>
          </div>
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('table.remaining')}</dt>
            <dd className="font-mono">{left ?? '—'}</dd>
          </div>
        </dl>
        <p className="text-sm">{t('terminate.body')}</p>
        {m.isError && <ProblemAlert problem={m.error as ApiProblem} ns="runtime" />}
        <div className="flex justify-end gap-2">
          <Button variant="outline" onClick={onClose} disabled={m.isPending}>
            {t('common.cancel')}
          </Button>
          <Button variant="danger" onClick={() => m.mutate()} disabled={m.isPending}>
            {t('terminate.confirm')}
          </Button>
        </div>
      </Card>
      </div>
    </div>
  )
}
