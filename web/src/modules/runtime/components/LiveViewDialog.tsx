import { X } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import type { AdminSession } from '../api/runtimeApi'
import { RecordingPlayer } from './RecordingPlayer'
import { Terminal } from './Terminal'
import { useDialog } from '@/shell/ui/use-dialog'

/** Xem trực tiếp (Terminal chế độ VIEW) hoặc xem lại bản ghi của một phiên. */
export function LiveViewDialog({ session, me, kind, onClose }: {
  session: Pick<AdminSession, 'id' | 'image'>
  me: string
  kind: 'live' | 'recording'
  onClose: () => void
}) {
  const { t } = useTranslation('runtime')
  const dialog = useDialog<HTMLDivElement>(onClose)
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4" role="dialog" aria-modal="true" aria-labelledby="view-title">
      <div ref={dialog} tabIndex={-1} className="w-full max-w-5xl outline-none">
      <Card className="space-y-3">
        <div className="flex items-center justify-between">
          <CardTitle id="view-title">
            {t(kind === 'live' ? 'view.liveTitle' : 'view.recordingTitle')} · <span className="font-mono text-sm">{session.id.slice(0, 8)}</span>
          </CardTitle>
          <Button variant="ghost" size="sm" onClick={onClose} aria-label={t('common.close')}>
            <X className="size-4" aria-hidden />
          </Button>
        </div>
        {kind === 'live' ? <Terminal sessionId={session.id} mode="VIEW" viewerUserId={me} /> : <RecordingPlayer sessionId={session.id} />}
      </Card>
      </div>
    </div>
  )
}
