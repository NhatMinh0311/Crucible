import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { cn } from '@/shell/ui/cn'
import { getLabStatus } from '../api/runtimeApi'
import { LabSummary } from '../components/LabSummary'
import { REFRESH_MS } from '../components/refresh'
import { ReservationsTab } from '../components/ReservationsTab'
import { SandboxTab } from '../components/SandboxTab'
import { SessionsTab } from '../components/SessionsTab'
import { useMe } from '../components/useMe'
import { ViolationsTab } from '../components/ViolationsTab'

const TABS = ['sessions', 'queue', 'reservations', 'violations', 'sandbox'] as const
type Tab = (typeof TABS)[number]

/** SCR-40 Sức chứa, hàng đợi, phiên (spec 015, CR-DOC-11 mục 6): thẻ tóm tắt ở trên, các tab ở dưới. */
export function ClusterPage() {
  const { t } = useTranslation('runtime')
  const me = useMe()
  const [tab, setTab] = useState<Tab>('sessions')
  const lab = useQuery({ queryKey: ['runtime', 'lab'], queryFn: getLabStatus, refetchInterval: REFRESH_MS })
  return (
    <div className="space-y-6">
      <div className="border-b border-rule pb-4">
        <h1 className="font-display text-2xl font-bold tracking-tight">{t('nav.cluster')}</h1>
        <p className="mt-1 text-sm text-muted-foreground">{t('page.subtitle')}</p>
      </div>
      {lab.isError && <ProblemAlert problem={lab.error as ApiProblem} ns="runtime" />}
      {lab.data && <LabSummary lab={lab.data} />}
      <div role="tablist" aria-label={t('nav.cluster')} className="flex flex-wrap border-b border-rule">
        {TABS.map((k) => (
          <button
            key={k}
            type="button"
            role="tab"
            id={`tab-${k}`}
            aria-selected={tab === k}
            aria-controls={tab === k ? `panel-${k}` : undefined}
            tabIndex={tab === k ? 0 : -1}
            onClick={() => setTab(k)}
            onKeyDown={(e) => {
              // Mẫu tab của WAI-ARIA: mũi tên trái/phải chuyển tab, Home/End về đầu/cuối.
              const i = TABS.indexOf(k)
              const next = { ArrowRight: i + 1, ArrowLeft: i - 1, Home: 0, End: TABS.length - 1 }[e.key]
              if (next === undefined) return
              e.preventDefault()
              const target = TABS[(next + TABS.length) % TABS.length]!
              setTab(target)
              document.getElementById(`tab-${target}`)?.focus()
            }}
            className={cn(
              'label-mono -mb-px border border-transparent px-4 py-2.5',
              tab === k ? 'border-rule border-b-surface bg-surface text-primary' : 'text-muted-foreground hover:text-foreground',
            )}
          >
            {t(`tabs.${k}`)}
          </button>
        ))}
      </div>
      <div role="tabpanel" id={`panel-${tab}`} aria-labelledby={`tab-${tab}`}>
        {tab === 'sessions' && <SessionsTab variant="sessions" me={me} />}
        {tab === 'queue' && <SessionsTab variant="queue" me={me} />}
        {tab === 'reservations' && <ReservationsTab me={me} />}
        {tab === 'violations' && <ViolationsTab me={me} />}
        {tab === 'sandbox' && (me ? <SandboxTab me={me} /> : null)}
      </div>
    </div>
  )
}
