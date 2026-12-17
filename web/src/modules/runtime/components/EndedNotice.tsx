import { CheckCircle2, X } from 'lucide-react'
import { useTranslation } from 'react-i18next'
import { Button } from '@/shell/ui/button'

/** Thông báo kết thúc phiên thành công (lý do ADMIN). */
export function EndedNotice({ id, onDismiss }: { id: string; onDismiss: () => void }) {
  const { t } = useTranslation('runtime')
  return (
    <div role="status" className="flex items-center gap-2 border border-success bg-success-soft px-3 py-2 text-sm">
      <CheckCircle2 className="size-4 text-success" aria-hidden />
      <span className="flex-1">{t('terminate.done', { id: id.slice(0, 8) })}</span>
      <Button size="sm" variant="ghost" onClick={onDismiss} aria-label={t('common.close')}>
        <X className="size-4" aria-hidden />
      </Button>
    </div>
  )
}
