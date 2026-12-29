import { AlertTriangle, ArrowLeft, Check, FileWarning, RefreshCw } from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  createIncidentReport,
  decideIncidentReport,
  fetchExamCheatingOverview,
  type CheatingSignalItem,
  type ExamCheatingOverviewResponse,
  type IncidentConclusion,
  type IncidentReportItem,
} from '../api/integrityApi'

/**
 * Màn hình SCR-29: Tín hiệu nghi vấn gian lận và biên bản xử lý vi phạm
 * (L09, L13, AC-L3.1, AC-L3.2, AC-L3.4, BR-M3.19, BR-M3.20).
 */
export function ExamIntegrityPage() {
  const { examId } = useParams<{ examId: string }>()
  const { t } = useTranslation('learning')
  const fmt = useFormat()

  const [data, setData] = useState<ExamCheatingOverviewResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<ApiProblem | null>(null)

  const [reportTarget, setReportTarget] = useState<CheatingSignalItem | null>(null)
  const [decideTarget, setDecideTarget] = useState<IncidentReportItem | null>(null)
  const [conclusion, setConclusion] = useState<IncidentConclusion>('WARNED')
  const [reason, setReason] = useState('')
  const [submitting, setSubmitting] = useState(false)

  const load = useCallback(async () => {
    if (!examId) return
    setLoading(true)
    try {
      const resp = await fetchExamCheatingOverview(examId)
      setData(resp)
      setError(null)
    } catch (err) {
      setError(err as ApiProblem)
    } finally {
      setLoading(false)
    }
  }, [examId])

  useEffect(() => {
    void load()
  }, [load])

  async function handleCreateReport(e: React.FormEvent) {
    e.preventDefault()
    if (!examId || !reportTarget) return
    setSubmitting(true)
    setError(null)
    try {
      await createIncidentReport(examId, {
        userId: reportTarget.userId,
        cheatingSignalId: reportTarget.id,
        conclusion,
        reason: reason.trim(),
      })
      setReportTarget(null)
      setReason('')
      await load()
    } catch (err) {
      setError(err as ApiProblem)
    } finally {
      setSubmitting(false)
    }
  }

  async function handleDecideReport(e: React.FormEvent) {
    e.preventDefault()
    if (!decideTarget) return
    setSubmitting(true)
    setError(null)
    try {
      await decideIncidentReport(decideTarget.id, {
        conclusion,
        reason: reason.trim(),
      })
      setDecideTarget(null)
      setReason('')
      await load()
    } catch (err) {
      setError(err as ApiProblem)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-rule pb-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <span className="border border-rule px-2 py-0.5 font-mono text-xs font-semibold text-muted-foreground">
              {t('integrity.screenCode')}
            </span>
          </div>
          <h1 className="font-display text-xl font-bold tracking-tight">
            {data ? `${t('integrity.title')}: ${data.title}` : t('integrity.title')}
          </h1>
        </div>
        <div className="flex items-center gap-2">
          {data && (
            <Link
              to={`/classes/${data.classId}`}
              className="inline-flex items-center gap-1.5 border border-rule px-3 py-1.5 font-mono text-xs hover:bg-muted"
            >
              <ArrowLeft className="size-3.5" />
              {t('exams.backToClass')}
            </Link>
          )}
          <Button variant="outline" size="sm" onClick={() => void load()}>
            <RefreshCw className="size-3.5" />
            {t('exams.monitor.refresh')}
          </Button>
        </div>
      </div>

      {error && <ProblemAlert problem={error} ns="learning" />}

      {loading && !data ? (
        <div className="py-10 text-center font-mono text-sm text-muted-foreground">
          {t('common.loading')}
        </div>
      ) : data ? (
        <div className="grid gap-6 lg:grid-cols-2">
          <Card className="space-y-3 p-4">
            <div className="flex items-center gap-2 font-display text-base font-bold">
              <AlertTriangle className="size-4 text-signal" />
              {t('integrity.signalsHeading', { count: data.signals.length })}
            </div>
            {data.signals.length === 0 ? (
              <p className="text-sm text-muted-foreground">{t('integrity.noSignals')}</p>
            ) : (
              <div className="space-y-3">
                {data.signals.map((sig) => (
                  <div key={sig.id} className="space-y-2 border border-rule p-3 text-xs">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="border border-signal/50 bg-signal-soft/30 px-2 py-0.5 font-mono font-semibold text-signal">
                        {t(`integrity.signalType.${sig.signalType}`)}
                      </span>
                      <span className="font-mono text-muted-foreground">
                        {fmt.dateTime(sig.detectedAt)}
                      </span>
                    </div>
                    <div className="font-medium">
                      {sig.studentIdNumber ? `${sig.studentIdNumber} — ` : ''}
                      {sig.fullName ?? sig.userId}
                    </div>
                    <pre className="overflow-x-auto border border-rule bg-muted p-2 font-mono text-[11px]">
                      {JSON.stringify(sig.evidence, null, 2)}
                    </pre>
                    <div className="flex justify-end">
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => {
                          setReportTarget(sig)
                          setConclusion('WARNED')
                          setReason('')
                        }}
                      >
                        <FileWarning className="size-3.5" />
                        {data.canDecide ? t('integrity.createReport') : t('integrity.proposeReport')}
                      </Button>
                    </div>
                  </div>
                ))}
              </div>
            )}
          </Card>

          <Card className="space-y-3 p-4">
            <div className="flex items-center gap-2 font-display text-base font-bold">
              <FileWarning className="size-4 text-primary" />
              {t('integrity.incidentsHeading', { count: data.incidents.length })}
            </div>
            {data.incidents.length === 0 ? (
              <p className="text-sm text-muted-foreground">{t('integrity.noIncidents')}</p>
            ) : (
              <div className="space-y-3">
                {data.incidents.map((inc) => (
                  <div key={inc.id} className="space-y-2 border border-rule p-3 text-xs">
                    <div className="flex flex-wrap items-center justify-between gap-2">
                      <span className="border border-rule px-2 py-0.5 font-mono font-semibold">
                        {t(`integrity.incidentStatus.${inc.status}`)}
                      </span>
                      <span className="font-mono text-muted-foreground">
                        {fmt.dateTime(inc.createdAt)}
                      </span>
                    </div>
                    <div className="font-medium">
                      {inc.studentIdNumber ? `${inc.studentIdNumber} — ` : ''}
                      {inc.fullName ?? inc.userId}
                    </div>
                    {inc.status === 'PROPOSED' && inc.proposedConclusion && (
                      <div className="space-y-1 text-muted-foreground">
                        <div className="font-mono">
                          {t(`integrity.conclusion.${inc.proposedConclusion}`)}
                        </div>
                        <div>{inc.proposedReason}</div>
                      </div>
                    )}
                    {inc.status === 'DECIDED' && inc.conclusion && (
                      <div className="space-y-1">
                        <div className="font-mono font-semibold text-primary">
                          {t(`integrity.conclusion.${inc.conclusion}`)}
                        </div>
                        <div>{inc.reason}</div>
                        {inc.previousScore !== undefined && inc.previousScore !== null && (
                          <div className="font-mono text-muted-foreground">
                            {t('integrity.previousScore', { score: inc.previousScore })}
                          </div>
                        )}
                      </div>
                    )}
                    {data.canDecide && inc.status === 'PROPOSED' && (
                      <div className="flex justify-end">
                        <Button
                          size="sm"
                          onClick={() => {
                            setDecideTarget(inc)
                            setConclusion(inc.proposedConclusion ?? 'WARNED')
                            setReason(inc.proposedReason ?? '')
                          }}
                        >
                          <Check className="size-3.5" />
                          {t('integrity.decideReport')}
                        </Button>
                      </div>
                    )}
                  </div>
                ))}
              </div>
            )}
          </Card>
        </div>
      ) : null}

      {(reportTarget || decideTarget) && data && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <form
            onSubmit={reportTarget ? handleCreateReport : handleDecideReport}
            className="w-full max-w-md space-y-4 border border-rule bg-surface p-5"
          >
            <h2 className="font-display text-base font-bold">
              {reportTarget
                ? data.canDecide
                  ? t('integrity.createReport')
                  : t('integrity.proposeReport')
                : t('integrity.decideReport')}
            </h2>
            <div className="space-y-1">
              <label className="block font-mono text-xs font-medium">
                {t('integrity.conclusionLabel')}
              </label>
              <select
                value={conclusion}
                onChange={(e) => setConclusion(e.target.value as IncidentConclusion)}
                className="w-full border border-rule bg-surface px-3 py-1.5 font-mono text-sm"
              >
                <option value="DISMISSED">{t('integrity.conclusion.DISMISSED')}</option>
                <option value="WARNED">{t('integrity.conclusion.WARNED')}</option>
                <option value="VOIDED">{t('integrity.conclusion.VOIDED')}</option>
              </select>
            </div>
            <div className="space-y-1">
              <label className="block font-mono text-xs font-medium">
                {t('integrity.reasonLabel')}
              </label>
              <textarea
                rows={3}
                required
                placeholder={t('integrity.reasonPlaceholder')}
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                className="w-full border border-rule bg-surface px-3 py-1.5 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() => {
                  setReportTarget(null)
                  setDecideTarget(null)
                }}
              >
                {t('exams.viewer.close')}
              </Button>
              <Button type="submit" size="sm" disabled={submitting}>
                {reportTarget
                  ? data.canDecide
                    ? t('integrity.createReport')
                    : t('integrity.proposeReport')
                  : t('integrity.decideReport')}
              </Button>
            </div>
          </form>
        </div>
      )}
    </div>
  )
}
