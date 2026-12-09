import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router'
import { ArrowLeft, CheckCircle, Clock, Play, Send, ShieldAlert, Wifi } from 'lucide-react'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  fetchExam,
  startExamAttempt,
  startExamConnectionCheck,
  submitExamAttempt,
  type ExamAttemptResponse,
  type ExamConnectionCheckResponse,
  type ExamItem,
} from '../api/examApi'

function formatCountdown(targetIso: string, nowMs: number): string {
  const diffSec = Math.max(0, Math.floor((new Date(targetIso).getTime() - nowMs) / 1000))
  const hours = Math.floor(diffSec / 3600)
  const mins = Math.floor((diffSec % 3600) / 60)
  const secs = diffSec % 60
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(hours)}:${pad(mins)}:${pad(secs)}`
}

export function ExamLobbyPage() {
  const { examId } = useParams<{ examId: string }>()
  const { t } = useTranslation(['learning', 'shell'])
  const fmt = useFormat()

  const [exam, setExam] = useState<ExamItem | null>(null)
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<ApiProblem | null>(null)
  const [actionError, setActionError] = useState<ApiProblem | null>(null)
  const [connectionCheck, setConnectionCheck] = useState<ExamConnectionCheckResponse | null>(null)
  const [activeAttempt, setActiveAttempt] = useState<ExamAttemptResponse | null>(null)
  const [busy, setBusy] = useState(false)
  const [submitStep, setSubmitStep] = useState<0 | 1 | 2>(0)
  const [nowMs, setNowMs] = useState(() => Date.now())

  const loadExam = useCallback(async () => {
    if (!examId) return
    try {
      setLoading(true)
      setLoadError(null)
      const data = await fetchExam(examId)
      setExam(data)
    } catch (err: unknown) {
      setLoadError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setLoading(false)
    }
  }, [examId])

  useEffect(() => {
    void loadExam()
  }, [loadExam])

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [])

  const handleConnectionCheck = async () => {
    if (!examId) return
    setActionError(null)
    setBusy(true)
    try {
      const res = await startExamConnectionCheck(examId)
      setConnectionCheck(res)
    } catch (err: unknown) {
      setActionError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setBusy(false)
    }
  }

  const handleStartExam = async () => {
    if (!examId) return
    setActionError(null)
    setBusy(true)
    try {
      const res = await startExamAttempt(examId)
      setActiveAttempt(res)
      await loadExam()
    } catch (err: unknown) {
      setActionError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setBusy(false)
    }
  }

  const handleConfirmEarlySubmit = async () => {
    if (!examId) return
    setActionError(null)
    setBusy(true)
    try {
      const res = await submitExamAttempt(examId)
      setActiveAttempt(res)
      setSubmitStep(0)
      await loadExam()
    } catch (err: unknown) {
      setSubmitStep(0)
      setActionError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setBusy(false)
    }
  }

  const myAttemptState = activeAttempt?.state ?? exam?.myAttempt?.state
  const myAttemptDeadline = activeAttempt?.effectiveDeadline ?? exam?.myAttempt?.effectiveDeadline
  const myAttemptId = activeAttempt?.attemptId ?? exam?.myAttempt?.attemptId
  const mySubmittedAt = activeAttempt?.submittedAt ?? exam?.myAttempt?.submittedAt
  const isSubmitted = myAttemptState === 'SUBMITTED' || myAttemptState === 'GRADED'
  const isActiveAttempt = myAttemptState === 'ACTIVE' || myAttemptState === 'LOST'

  const startMs = exam ? new Date(exam.startTime).getTime() : 0
  const hasStarted = Boolean(exam && (nowMs >= startMs || exam.status === 'IN_PROGRESS'))

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4 border-b border-rule pb-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            {exam && (
              <Link
                to={`/classes/${exam.classId}`}
                className="inline-flex items-center gap-1 font-mono text-xs text-muted-foreground hover:text-foreground"
              >
                <ArrowLeft className="size-3.5" />
                {t('learning:exams.backToClass')}
              </Link>
            )}
            <span className="border border-rule bg-surface px-1.5 py-0.5 font-mono text-xs text-muted-foreground">
              {t('learning:exams.lobbyScreenCode')}
            </span>
            {exam && (
              <span className="border border-primary/40 bg-primary/10 px-2 py-0.5 font-mono text-xs font-semibold text-primary">
                {t(`learning:exams.status.${exam.status}`)}
              </span>
            )}
          </div>
          <h1 className="font-display text-2xl font-bold tracking-tight">
            {exam?.title ?? t('learning:exams.lobbyTitle')}
          </h1>
        </div>

        {exam && (
          <div className="border border-rule bg-surface px-4 py-2 font-mono text-sm">
            <div className="flex items-center gap-2 text-primary font-bold">
              <Clock className="size-4" />
              {!hasStarted
                ? t('learning:exams.countdownToStart', {
                    remaining: formatCountdown(exam.startTime, nowMs),
                  })
                : isActiveAttempt && myAttemptDeadline
                ? t('learning:exams.countdownToEnd', {
                    remaining: formatCountdown(myAttemptDeadline, nowMs),
                  })
                : t('learning:exams.examStartedNow')}
            </div>
          </div>
        )}
      </div>

      {loadError && <ProblemAlert problem={loadError} ns="learning" />}
      {actionError && <ProblemAlert problem={actionError} ns="learning" />}

      {loading && !exam ? (
        <div className="py-12 text-center font-mono text-sm text-muted-foreground">
          {t('learning:common.loading')}
        </div>
      ) : exam ? (
        <div className="space-y-4">
          <Card className="space-y-3">
            <CardTitle>{t('learning:exams.rulesHeading')}</CardTitle>
            {exam.description && <p className="text-sm text-muted-foreground">{exam.description}</p>}
            <div className="grid grid-cols-1 gap-2 font-mono text-xs text-muted-foreground sm:grid-cols-2">
              <div>
                {t('learning:exams.windowRange', {
                  start: fmt.dateTime(exam.startTime),
                  end: fmt.dateTime(exam.endTime),
                })}
              </div>
              <div>{t('learning:exams.entryDeadline', { time: fmt.dateTime(exam.entryDeadline) })}</div>
              <div>
                {t('learning:exams.fieldFeedbackMode')}:{' '}
                {exam.feedbackMode === 'FULL'
                  ? t('learning:exams.feedbackFull')
                  : exam.feedbackMode === 'RECORDED_ONLY'
                  ? t('learning:exams.feedbackRecorded')
                  : t('learning:exams.feedbackDisabled')}
              </div>
              <div>
                {exam.hintsEnabled ? t('learning:exams.hintsOn') : t('learning:exams.hintsOff')}
              </div>
              <div className="sm:col-span-2">
                {t('learning:exams.compensationInfo', {
                  autoSec: activeAttempt?.autoCompensatedSeconds ?? exam.myAttempt?.autoCompensatedSeconds ?? 0,
                  extraMin: activeAttempt?.extraTimeMinutes ?? exam.myAttempt?.extraTimeMinutes ?? 0,
                  autoMax: exam.autoCompensationMaxMinutes,
                  extraMax: exam.extraTimeMaxMinutes,
                })}
              </div>
            </div>
          </Card>

          {connectionCheck && (
            <div className="border border-success/40 bg-success/10 px-4 py-3 font-mono text-xs text-success">
              {t('learning:exams.connectionCheckReady', {
                attemptId: connectionCheck.attemptId,
                deadline: fmt.dateTime(connectionCheck.deadline),
              })}
            </div>
          )}

          {isActiveAttempt && myAttemptId && myAttemptDeadline && (
            <div className="border border-primary/40 bg-primary/10 px-4 py-3 font-mono text-xs text-primary">
              {t('learning:exams.examAttemptReady', {
                attemptId: myAttemptId,
                deadline: fmt.dateTime(myAttemptDeadline),
              })}
            </div>
          )}

          {isSubmitted && (
            <div className="flex items-center gap-2 border border-success/40 bg-success/10 px-4 py-3 font-mono text-sm text-success">
              <CheckCircle className="size-4 shrink-0" />
              <span>
                {t('learning:exams.submittedBanner', {
                  time: mySubmittedAt ? fmt.dateTime(mySubmittedAt) : fmt.dateTime(exam.endTime),
                })}
              </span>
            </div>
          )}

          <div className="flex flex-wrap items-center gap-3">
            {!hasStarted && exam.status !== 'CANCELLED' && (
              <Button
                variant="outline"
                disabled={busy}
                onClick={() => void handleConnectionCheck()}
              >
                <Wifi className="size-4" />
                {t('learning:exams.connectionCheckBtn')}
              </Button>
            )}

            {!isSubmitted && exam.status !== 'CANCELLED' && exam.status !== 'ENDED' && exam.status !== 'PUBLISHED' && (
              <Button
                variant="primary"
                disabled={busy || !hasStarted}
                onClick={() => void handleStartExam()}
              >
                <Play className="size-4" />
                {isActiveAttempt
                  ? t('learning:exams.resumeExamBtn')
                  : t('learning:exams.startExamBtn')}
              </Button>
            )}

            {isActiveAttempt && (
              <Button
                variant="danger"
                disabled={busy}
                onClick={() => setSubmitStep(1)}
              >
                <Send className="size-4" />
                {t('learning:exams.earlySubmitBtn')}
              </Button>
            )}
          </div>
        </div>
      ) : null}

      {submitStep === 1 && exam && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="w-full max-w-md border-rule bg-surface space-y-4">
            <CardTitle className="flex items-center gap-2 border-b border-rule pb-3">
              <ShieldAlert className="size-5 text-signal" />
              {t('learning:exams.submitConfirmStep1Title')}
            </CardTitle>
            <p className="text-sm text-muted-foreground">
              {t('learning:exams.submitConfirmStep1Body')}
            </p>
            <div className="flex justify-end gap-2 pt-2">
              <Button variant="outline" onClick={() => setSubmitStep(0)}>
                {t('learning:classes.cancel')}
              </Button>
              <Button variant="primary" onClick={() => setSubmitStep(2)}>
                {t('learning:exams.submitConfirmStep1Next')}
              </Button>
            </div>
          </Card>
        </div>
      )}

      {submitStep === 2 && exam && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="w-full max-w-md border-rule bg-surface space-y-4">
            <CardTitle className="flex items-center gap-2 border-b border-rule pb-3 text-danger">
              <ShieldAlert className="size-5" />
              {t('learning:exams.submitConfirmStep2Title')}
            </CardTitle>
            <p className="text-sm text-muted-foreground">
              {t('learning:exams.submitConfirmStep2Body', { title: exam.title })}
            </p>
            <div className="flex justify-end gap-2 pt-2">
              <Button variant="outline" onClick={() => setSubmitStep(0)}>
                {t('learning:classes.cancel')}
              </Button>
              <Button
                variant="danger"
                disabled={busy}
                onClick={() => void handleConfirmEarlySubmit()}
              >
                {t('learning:exams.submitConfirmFinalAction')}
              </Button>
            </div>
          </Card>
        </div>
      )}
    </div>
  )
}
