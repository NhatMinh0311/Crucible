import {
  ArrowLeft,
  Check,
  Clock,
  Eye,
  PlayCircle,
  RefreshCw,
  X,
  Zap,
} from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  createExamTimeAdjustment,
  decideExamTimeAdjustment,
  fetchExamMonitor,
  type ExamMonitorParticipant,
  type ExamMonitorResponse,
} from '../api/examApi'
import {
  ExamSessionViewerModal,
  type SessionViewerMode,
} from '../components/ExamSessionViewerModal'

const POLL_INTERVAL_MS = 10_000

/**
 * Màn hình SCR-27: Giám sát kỳ thi thời gian thực cho giảng viên và trợ giảng
 * (L07, L08, AC-L2.5, AC-L2.6, AC-L2.10, BR-M3.11, BR-M3.14, BR-M3.15).
 */
export function ExamMonitorPage() {
  const { examId } = useParams<{ examId: string }>()
  const { t } = useTranslation('learning')
  const fmt = useFormat()

  const [data, setData] = useState<ExamMonitorResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<ApiProblem | null>(null)
  const [actionError, setActionError] = useState<ApiProblem | null>(null)
  const [viewerMode, setViewerMode] = useState<SessionViewerMode | null>(null)

  const [extraTarget, setExtraTarget] = useState<ExamMonitorParticipant | null>(null)
  const [extraMinutes, setExtraMinutes] = useState('10')
  const [extraReason, setExtraReason] = useState('')
  const [submittingExtra, setSubmittingExtra] = useState(false)

  const loadMonitor = useCallback(async () => {
    if (!examId) return
    try {
      const resp = await fetchExamMonitor(examId)
      setData(resp)
      setLoadError(null)
    } catch (err) {
      setLoadError(err as ApiProblem)
    } finally {
      setLoading(false)
    }
  }, [examId])

  useEffect(() => {
    void loadMonitor()
    const timer = window.setInterval(() => {
      void loadMonitor()
    }, POLL_INTERVAL_MS)
    return () => window.clearInterval(timer)
  }, [loadMonitor])

  async function handleSubmitExtraTime(e: React.FormEvent) {
    e.preventDefault()
    if (!examId || !extraTarget?.userId) return
    setSubmittingExtra(true)
    setActionError(null)
    try {
      await createExamTimeAdjustment(examId, {
        userId: extraTarget.userId,
        minutes: Number(extraMinutes),
        reason: extraReason.trim(),
      })
      setExtraTarget(null)
      setExtraMinutes('10')
      setExtraReason('')
      await loadMonitor()
    } catch (err) {
      setActionError(err as ApiProblem)
    } finally {
      setSubmittingExtra(false)
    }
  }

  async function handleDecideProposal(adjustmentId: string, approve: boolean) {
    setActionError(null)
    try {
      await decideExamTimeAdjustment(adjustmentId, { approve })
      await loadMonitor()
    } catch (err) {
      setActionError(err as ApiProblem)
    }
  }

  const nameByUserId = new Map<string, string>()
  if (data) {
    for (const p of data.participants) {
      if (p.userId) {
        nameByUserId.set(p.userId, p.studentIdNumber ? `${p.studentIdNumber} — ${p.fullName}` : p.fullName)
      }
    }
  }

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-rule pb-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <span className="border border-rule px-2 py-0.5 font-mono text-xs font-semibold text-muted-foreground">
              {t('exams.monitor.screenCode')}
            </span>
            {data && (
              <span className="border border-primary/40 bg-primary/10 px-2 py-0.5 font-mono text-xs font-semibold text-primary">
                {t(`exams.status.${data.status}`)}
              </span>
            )}
            <span className="font-mono text-xs text-muted-foreground">
              {t('exams.monitor.autoRefreshHint')}
            </span>
          </div>
          <h1 className="font-display text-xl font-bold tracking-tight">
            {data ? `${t('exams.monitor.title')}: ${data.title}` : t('exams.monitor.title')}
          </h1>
          {data && (
            <p className="font-mono text-xs text-muted-foreground">
              {t('exams.windowRange', {
                start: fmt.dateTime(data.startTime),
                end: fmt.dateTime(data.endTime),
              })}
            </p>
          )}
        </div>

        <div className="flex items-center gap-2">
          {data && (
            <Link
              to={`/classes/${data.classId}`}
              className="inline-flex items-center gap-1.5 border border-rule px-3 py-1.5 font-mono text-xs font-medium hover:bg-muted"
            >
              <ArrowLeft className="size-3.5" />
              {t('exams.backToClass')}
            </Link>
          )}
          <Button variant="outline" size="sm" onClick={() => void loadMonitor()}>
            <RefreshCw className="size-3.5" />
            {t('exams.monitor.refresh')}
          </Button>
        </div>
      </div>

      {loadError && <ProblemAlert problem={loadError} ns="learning" />}
      {actionError && <ProblemAlert problem={actionError} ns="learning" />}

      {loading && !data ? (
        <div className="py-10 text-center font-mono text-sm text-muted-foreground">
          {t('common.loading')}
        </div>
      ) : data ? (
        <>
          <div className="grid grid-cols-2 gap-3 md:grid-cols-6">
            <Card className="p-3">
              <div className="font-mono text-[11px] text-muted-foreground">
                {t('exams.monitor.summaryTotal')}
              </div>
              <div className="font-display text-2xl font-bold">{data.summary.totalStudents}</div>
            </Card>
            <Card className="p-3">
              <div className="font-mono text-[11px] text-muted-foreground">
                {t('exams.monitor.summaryActive')}
              </div>
              <div className="font-display text-2xl font-bold text-primary">
                {data.summary.activeCount}
              </div>
            </Card>
            <Card className="p-3">
              <div className="font-mono text-[11px] text-muted-foreground">
                {t('exams.monitor.summaryLost')}
              </div>
              <div className="font-display text-2xl font-bold text-signal">
                {data.summary.lostCount}
              </div>
            </Card>
            <Card className="p-3">
              <div className="font-mono text-[11px] text-muted-foreground">
                {t('exams.monitor.summarySubmitted')}
              </div>
              <div className="font-display text-2xl font-bold">
                {data.summary.submittedCount + data.summary.gradedCount}
              </div>
            </Card>
            <Card className="p-3">
              <div className="font-mono text-[11px] text-muted-foreground">
                {t('exams.monitor.summaryCpuAlerts')}
              </div>
              <div className="font-display text-2xl font-bold text-signal">
                {data.summary.cpuAlertCount}
              </div>
            </Card>
            <Card className="p-3">
              <div className="font-mono text-[11px] text-muted-foreground">
                {t('exams.monitor.summaryPendingProposals')}
              </div>
              <div className="font-display text-2xl font-bold">
                {data.summary.pendingExtraTimeProposals}
              </div>
            </Card>
          </div>

          {data.pendingTimeAdjustments.length > 0 && (
            <Card className="space-y-3 border-signal/50 bg-signal-soft/20 p-4">
              <div className="font-mono text-xs font-semibold text-signal">
                {t('exams.monitor.pendingBarTitle', { count: data.pendingTimeAdjustments.length })}
              </div>
              <div className="space-y-2">
                {data.pendingTimeAdjustments.map((adj) => (
                  <div
                    key={adj.id}
                    className="flex flex-wrap items-center justify-between gap-3 border border-rule bg-surface px-3 py-2 text-xs"
                  >
                    <div className="space-y-0.5">
                      <div className="font-mono font-semibold">
                        {nameByUserId.get(adj.userId) ?? adj.userId} ·{' '}
                        {t('exams.adjustmentMinutesBadge', { minutes: adj.minutes })}
                      </div>
                      <div className="text-muted-foreground">{adj.reason}</div>
                    </div>
                    {data.canManageExtraTime && (
                      <div className="flex items-center gap-2">
                        <Button
                          size="sm"
                          onClick={() => void handleDecideProposal(adj.id, true)}
                        >
                          <Check className="size-3.5" />
                          {t('exams.approveAdjustment')}
                        </Button>
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() => void handleDecideProposal(adj.id, false)}
                        >
                          <X className="size-3.5" />
                          {t('exams.rejectAdjustment')}
                        </Button>
                      </div>
                    )}
                  </div>
                ))}
              </div>
            </Card>
          )}

          <Card className="overflow-x-auto p-0">
            {data.participants.length === 0 ? (
              <div className="p-8 text-center text-sm text-muted-foreground">
                {t('exams.monitor.emptyParticipants')}
              </div>
            ) : (
              <table className="w-full border-collapse text-left text-sm">
                <thead>
                  <tr className="border-b border-rule bg-muted font-mono text-xs uppercase text-muted-foreground">
                    <th className="px-4 py-2.5">{t('exams.monitor.colStudentId')}</th>
                    <th className="px-4 py-2.5">{t('exams.monitor.colName')}</th>
                    <th className="px-4 py-2.5">{t('exams.monitor.colState')}</th>
                    <th className="px-4 py-2.5">{t('exams.monitor.colProgress')}</th>
                    <th className="px-4 py-2.5">{t('exams.monitor.colTime')}</th>
                    <th className="px-4 py-2.5">{t('exams.monitor.colAlerts')}</th>
                    <th className="px-4 py-2.5 text-right">{t('exams.monitor.colActions')}</th>
                  </tr>
                </thead>
                <tbody>
                  {data.participants.map((p) => {
                    const isLiveCapable =
                      (p.state === 'ACTIVE' || p.state === 'LOST') && Boolean(p.sessionId && p.userId)
                    const canExtraTime =
                      (p.state === 'ACTIVE' || p.state === 'LOST') && Boolean(p.userId)
                    const canReplay = Boolean(
                      p.attemptId &&
                        (p.recordingAvailable || p.state === 'SUBMITTED' || p.state === 'GRADED'),
                    )

                    return (
                      <tr key={p.memberId} className="border-b border-rule last:border-b-0">
                        <td className="px-4 py-3 font-mono text-xs">{p.studentIdNumber ?? '—'}</td>
                        <td className="px-4 py-3">
                          <div className="font-medium">{p.fullName}</div>
                          <div className="font-mono text-xs text-muted-foreground">{p.email}</div>
                        </td>
                        <td className="px-4 py-3 font-mono text-xs">
                          <span className="border border-rule px-2 py-0.5">
                            {t(`exams.monitor.participantState.${p.state}`)}
                          </span>
                        </td>
                        <td className="px-4 py-3 font-mono text-xs">
                          <div>
                            {t('exams.monitor.stepsProgress', {
                              passed: p.stepsPassed,
                              total: p.stepsTotal,
                            })}
                            {p.rawScore !== undefined && p.rawScore !== null && (
                              <span className="ml-2 text-muted-foreground">({p.rawScore})</span>
                            )}
                          </div>
                          <div className="text-[11px] text-muted-foreground">
                            {p.lastStepCheckedAt
                              ? t('exams.monitor.lastChecked', {
                                  time: fmt.dateTime(p.lastStepCheckedAt),
                                })
                              : t('exams.monitor.noCheckYet')}
                          </div>
                        </td>
                        <td className="px-4 py-3 font-mono text-xs text-muted-foreground">
                          <div>{t('exams.monitor.autoCompLabel', { sec: p.autoCompensatedSeconds })}</div>
                          <div>{t('exams.monitor.extraTimeLabel', { min: p.extraTimeMinutes })}</div>
                        </td>
                        <td className="px-4 py-3 font-mono text-xs">
                          {p.cpuAlertAt ? (
                            <span
                              data-testid="cpu-alert-badge"
                              className="inline-flex items-center gap-1 border border-signal bg-signal-soft/30 px-2 py-0.5 font-semibold text-signal"
                            >
                              <Zap className="size-3.5" />
                              {t('exams.monitor.cpuAlertBadge', {
                                pct: Math.round((p.cpuRatio ?? 0) * 100),
                              })}
                            </span>
                          ) : (
                            <span className="text-muted-foreground">—</span>
                          )}
                        </td>
                        <td className="px-4 py-3 text-right">
                          <div className="inline-flex flex-wrap justify-end gap-1.5">
                            {isLiveCapable && p.userId && (
                              <Button
                                size="sm"
                                variant="outline"
                                onClick={() =>
                                  setViewerMode({
                                    kind: 'live',
                                    examId: data.examId,
                                    userId: p.userId!,
                                    studentName: p.fullName,
                                  })
                                }
                              >
                                <Eye className="size-3.5" />
                                {t('exams.monitor.viewLive')}
                              </Button>
                            )}
                            {canReplay && p.attemptId && (
                              <Button
                                size="sm"
                                variant="outline"
                                onClick={() =>
                                  setViewerMode({
                                    kind: 'recording',
                                    attemptId: p.attemptId!,
                                    studentName: p.fullName,
                                  })
                                }
                              >
                                <PlayCircle className="size-3.5" />
                                {t('exams.monitor.viewRecording')}
                              </Button>
                            )}
                            {canExtraTime && (
                              <Button
                                size="sm"
                                variant="outline"
                                onClick={() => {
                                  setExtraTarget(p)
                                  setExtraMinutes('10')
                                  setExtraReason('')
                                }}
                              >
                                <Clock className="size-3.5" />
                                {data.canManageExtraTime
                                  ? t('exams.grantExtraTime')
                                  : t('exams.proposeExtraTime')}
                              </Button>
                            )}
                          </div>
                        </td>
                      </tr>
                    )
                  })}
                </tbody>
              </table>
            )}
          </Card>
        </>
      ) : null}

      {extraTarget && data && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <form
            onSubmit={handleSubmitExtraTime}
            className="w-full max-w-md space-y-4 border border-rule bg-surface p-5"
          >
            <h2 className="font-display text-base font-bold">
              {data.canManageExtraTime ? t('exams.grantExtraTime') : t('exams.proposeExtraTime')} —{' '}
              {extraTarget.fullName}
            </h2>
            <div className="space-y-1">
              <label className="block font-mono text-xs font-medium">
                {t('exams.extraTimeMinutes')}
              </label>
              <input
                type="number"
                min={1}
                max={data.extraTimeMaxMinutes}
                required
                value={extraMinutes}
                onChange={(e) => setExtraMinutes(e.target.value)}
                className="w-full border border-rule bg-surface px-3 py-1.5 font-mono text-sm"
              />
            </div>
            <div className="space-y-1">
              <label className="block font-mono text-xs font-medium">
                {t('exams.extraTimeReason')}
              </label>
              <textarea
                rows={3}
                required
                placeholder={t('exams.placeholders.reason')}
                value={extraReason}
                onChange={(e) => setExtraReason(e.target.value)}
                className="w-full border border-rule bg-surface px-3 py-1.5 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2">
              <Button type="button" variant="outline" size="sm" onClick={() => setExtraTarget(null)}>
                {t('exams.viewer.close')}
              </Button>
              <Button type="submit" size="sm" disabled={submittingExtra}>
                {data.canManageExtraTime ? t('exams.grantExtraTime') : t('exams.proposeExtraTime')}
              </Button>
            </div>
          </form>
        </div>
      )}

      {viewerMode && (
        <ExamSessionViewerModal mode={viewerMode} onClose={() => setViewerMode(null)} />
      )}
    </div>
  )
}
