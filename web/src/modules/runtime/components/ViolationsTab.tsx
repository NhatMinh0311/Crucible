import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { listViolations } from '../api/runtimeApi'
import { REFRESH_MS } from './refresh'
import { ownerLabel } from './sessionText'

/** Lần phát hiện dùng CPU bất thường, lọc theo người dùng (spec 015 FR-015, BR-M1.25). */
export function ViolationsTab({ me }: { me: string | undefined }) {
  const { t } = useTranslation('runtime')
  const fmt = useFormat()
  const [owner, setOwner] = useState('')
  const valid = /^[0-9a-f-]{36}$/i.test(owner)
  const q = useQuery({
    queryKey: ['runtime', 'violations', valid ? owner : ''],
    queryFn: () => listViolations(valid ? owner : undefined),
    refetchInterval: REFRESH_MS,
  })
  const items = q.data?.items ?? []
  return (
    <div className="space-y-3">
      <label className="space-y-1 text-sm">
        <span className="label-mono block text-muted-foreground">{t('filter.owner')}</span>
        <input className="h-9 w-80 border border-rule bg-surface px-2 font-mono" value={owner} placeholder="00000000-0000-0000-0000-000000000000" onChange={(e) => setOwner(e.target.value.trim())} />
      </label>
      {q.isError && <ProblemAlert problem={q.error as ApiProblem} ns="runtime" />}
      <div className="overflow-x-auto border border-rule">
        <table className="w-full text-sm">
          <thead className="bg-muted">
            <tr className="label-mono text-left text-muted-foreground">
              <th className="px-3 py-2 font-medium">{t('violations.detectedAt')}</th>
              <th className="px-3 py-2 font-medium">{t('table.owner')}</th>
              <th className="px-3 py-2 font-medium">{t('table.priority')}</th>
              <th className="px-3 py-2 font-medium">{t('table.session')}</th>
              <th className="px-3 py-2 text-right font-medium">{t('table.cpu')}</th>
              <th className="px-3 py-2 font-medium">{t('violations.action')}</th>
            </tr>
          </thead>
          <tbody>
            {items.length === 0 && (
              <tr>
                <td colSpan={6} className="px-3 py-6 text-center text-muted-foreground">{q.isPending ? t('common.loading') : t('table.empty')}</td>
              </tr>
            )}
            {items.map((v) => (
              <tr key={v.id} className="border-t border-rule/60">
                <td className="px-3 py-2 font-mono">{fmt.dateTime(v.detectedAt)}</td>
                <td className="px-3 py-2 font-mono" title={v.ownerUserId}>{ownerLabel(v.ownerUserId, me, t)}</td>
                <td className="px-3 py-2">{t(`priority.${v.priority}`)}</td>
                <td className="px-3 py-2 font-mono" title={v.sessionId}>{v.sessionId.slice(0, 8)}</td>
                <td className="px-3 py-2 text-right font-mono">{Math.round(v.cpuRatio * 100)}%</td>
                <td className="px-3 py-2">{t(`violations.actions.${v.action}`)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}
