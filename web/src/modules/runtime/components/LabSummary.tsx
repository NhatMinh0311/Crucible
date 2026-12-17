import { useTranslation } from 'react-i18next'
import { useFormat } from '@/shell/i18n/format'
import { Card } from '@/shell/ui/card'
import { SectionLabel } from '@/shell/ui/section-label'
import { cn } from '@/shell/ui/cn'
import type { LabStatus } from '../api/runtimeApi'

const GiB = 1024 ** 3

/** Thẻ tóm tắt của SCR-40: kết nối máy phiên, bộ nhớ, số phiên, sức chứa theo mức (spec 015 FR-011). */
export function LabSummary({ lab }: { lab: LabStatus }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const gib = (b: number) => t('units.gib', { value: fmt.number(b / GiB, { maximumFractionDigits: 1 }) })
  const state = lab.connected ? 'connected' : lab.lostSince ? 'lost' : 'checking'
  return (
    <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
      <Card className={cn(state === 'lost' && 'border-danger bg-danger-soft')} data-testid="lab-connection">
        <SectionLabel index="A">{t('summary.lab')}</SectionLabel>
        <p className={cn('mt-2 font-display text-xl font-bold', state === 'lost' ? 'text-danger' : state === 'connected' ? 'text-success' : 'text-signal')}>
          {t(`summary.state.${state}`)}
        </p>
        <dl className="mt-3 space-y-1 text-sm">
          {lab.lostSince && (
            <div className="flex justify-between gap-2">
              <dt className="text-muted-foreground">{t('summary.lostSince')}</dt>
              <dd className="font-mono">{fmt.dateTime(lab.lostSince)}</dd>
            </div>
          )}
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('summary.lastSeen')}</dt>
            <dd className="font-mono">{lab.lastSeenAt ? fmt.dateTime(lab.lastSeenAt) : '—'}</dd>
          </div>
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('summary.runtime')}</dt>
            <dd className="font-mono">{lab.runtime}</dd>
          </div>
        </dl>
      </Card>
      <Card>
        <SectionLabel index="B">{t('summary.memory')}</SectionLabel>
        <dl className="mt-2 space-y-1 text-sm">
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('summary.memoryTotal')}</dt>
            <dd className="font-mono">{gib(lab.memoryTotalBytes)}</dd>
          </div>
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('summary.memoryReserved')}</dt>
            <dd className="font-mono">{gib(lab.reservedMemoryBytes)}</dd>
          </div>
          <div className="flex justify-between gap-2">
            <dt className="text-muted-foreground">{t('summary.memoryAvailable')}</dt>
            <dd className="font-mono">{gib(lab.availableMemoryBytes)}</dd>
          </div>
          <div className="flex justify-between gap-2 border-t border-rule/60 pt-1">
            <dt className="text-muted-foreground">{t('summary.sessions')}</dt>
            <dd className="font-mono">{t('summary.sessionCounts', { running: lab.runningSessions, pending: lab.pendingSessions })}</dd>
          </div>
        </dl>
      </Card>
      <Card>
        <SectionLabel index="C">{t('summary.capacity')}</SectionLabel>
        <table className="mt-2 w-full text-sm">
          <thead>
            <tr className="label-mono text-left text-muted-foreground">
              <th className="font-medium">{t('summary.profile')}</th>
              <th className="text-right font-medium">{t('summary.free')}</th>
              <th className="text-right font-medium">{t('summary.used')}</th>
              <th className="text-right font-medium">{t('summary.reserved')}</th>
              <th className="text-right font-medium">{t('summary.total')}</th>
            </tr>
          </thead>
          <tbody>
            {lab.profiles.map((p) => (
              <tr key={p.profile} data-testid={`capacity-${p.profile}`} className="font-mono">
                <td>{p.profile}</td>
                <td className="text-right font-semibold">{p.freeSlots}</td>
                <td className="text-right">{p.usedSlots}</td>
                <td className="text-right">{p.reservedSlots}</td>
                <td className="text-right">{p.totalSlots}</td>
              </tr>
            ))}
          </tbody>
        </table>
        <p className="mt-2 text-xs text-muted-foreground">{t('summary.slotNote')}</p>
      </Card>
    </div>
  )
}
