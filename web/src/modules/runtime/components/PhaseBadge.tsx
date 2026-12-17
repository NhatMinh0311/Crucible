import { useTranslation } from 'react-i18next'
import { StatusBadge, type Status } from '@/shell/ui/status-badge'
import type { Phase } from '../api/runtimeApi'

const STATUS: Record<Phase, Status> = {
  PENDING: 'pending',
  PROVISIONING: 'checking',
  READY: 'passed',
  EXPIRING: 'interrupted',
  TERMINATED: 'recorded',
  FAILED: 'failed',
  LOST: 'failed',
}

/** Pha của phiên: màu, biểu tượng và nhãn chữ (UX7). */
export function PhaseBadge({ phase }: { phase: Phase }) {
  const { t } = useTranslation('runtime')
  return <StatusBadge status={STATUS[phase]} label={t(`phase.${phase}`)} />
}
