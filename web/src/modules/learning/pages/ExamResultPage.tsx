import { ArrowLeft, PlayCircle, Send } from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link, useParams } from 'react-router'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { fetchExam, type ExamItem } from '../api/examApi'
import {
  fetchExamRegradeRequests,
  submitRegradeRequest,
  type RegradeRequestItem,
} from '../api/integrityApi'
import {
  ExamSessionViewerModal,
  type SessionViewerMode,
} from '../components/ExamSessionViewerModal'

/**
 * Màn hình SCR-14: Sinh viên xem kết quả kỳ thi sau khi công bố, xem lại bản ghi phiên của chính mình
 * và gửi yêu cầu phúc khảo trong thời hạn (L08, L11, L14, AC-L2.9, AC-L3.5, BR-M3.11, BR-M3.22).
 */
export function ExamResultPage() {
  const { examId } = useParams<{ examId: string }>()
  const { t } = useTranslation('learning')

  const [exam, setExam] = useState<ExamItem | null>(null)
  const [regrades, setRegrades] = useState<RegradeRequestItem[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<ApiProblem | null>(null)
  const [notice, setNotice] = useState<string | null>(null)
  const [viewerMode, setViewerMode] = useState<SessionViewerMode | null>(null)

  const [stepId, setStepId] = useState('')
  const [reason, setReason] = useState('')
  const [submitting, setSubmitting] = useState(false)

  const load = useCallback(async () => {
    if (!examId) return
    setLoading(true)
    try {
      const [examData, regradeData] = await Promise.all([
        fetchExam(examId),
        fetchExamRegradeRequests(examId).catch(() => [] as RegradeRequestItem[]),
      ])
      setExam(examData)
      setRegrades(regradeData)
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

  async function handleSubmitRegrade(e: React.FormEvent) {
    e.preventDefault()
    if (!examId) return
    setSubmitting(true)
    setError(null)
    setNotice(null)
    try {
      await submitRegradeRequest(examId, {
        stepId: stepId.trim() || undefined,
        reason: reason.trim(),
      })
      setNotice(t('result.regradeSubmitted'))
      setStepId('')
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
          <span className="border border-rule px-2 py-0.5 font-mono text-xs font-semibold text-muted-foreground">
            {t('result.screenCode')}
          </span>
          <h1 className="font-display text-xl font-bold tracking-tight">
            {exam ? `${t('result.title')}: ${exam.title}` : t('result.title')}
          </h1>
        </div>
        {exam && (
          <Link
            to={`/classes/${exam.classId}`}
            className="inline-flex items-center gap-1.5 border border-rule px-3 py-1.5 font-mono text-xs hover:bg-muted"
          >
            <ArrowLeft className="size-3.5" />
            {t('exams.backToClass')}
          </Link>
        )}
      </div>

      {error && <ProblemAlert problem={error} ns="learning" />}
      {notice && (
        <div className="border border-primary/40 bg-primary/10 px-3 py-2 text-sm text-primary">
          {notice}
        </div>
      )}

      {loading && !exam ? (
        <div className="py-10 text-center font-mono text-sm text-muted-foreground">
          {t('common.loading')}
        </div>
      ) : exam ? (
        exam.status !== 'PUBLISHED' ? (
          <Card className="p-6 text-sm text-muted-foreground">{t('result.notPublished')}</Card>
        ) : (
          <div className="space-y-5">
            <Card className="flex flex-wrap items-center justify-between gap-4 p-5">
              <div className="space-y-1">
                <div className="font-display text-lg font-bold">
                  {t('result.scoreLabel', {
                    score: exam.myAttempt?.finalScore ?? exam.myAttempt?.rawScore ?? 0,
                    max: exam.myAttempt?.maxScore ?? 100,
                  })}
                </div>
              </div>
              {exam.myAttempt?.attemptId && (
                <Button
                  variant="outline"
                  size="sm"
                  onClick={() =>
                    setViewerMode({
                      kind: 'recording',
                      attemptId: exam.myAttempt!.attemptId,
                      studentName: exam.title,
                    })
                  }
                >
                  <PlayCircle className="size-4" />
                  {t('result.watchRecording')}
                </Button>
              )}
            </Card>

            <Card className="space-y-4 p-5">
              <h2 className="font-display text-base font-bold">{t('result.regradeHeading')}</h2>
              {regrades.length > 0 ? (
                <div className="space-y-2 text-sm">
                  {regrades.map((r) => (
                    <div key={r.id} className="space-y-1 border border-rule p-3">
                      <div className="font-mono text-xs font-semibold">
                        {t(`gradebook.regradeStatus.${r.status}`)}
                      </div>
                      <div>{r.studentReason}</div>
                      {r.decisionReason && (
                        <div className="text-muted-foreground">{r.decisionReason}</div>
                      )}
                    </div>
                  ))}
                </div>
              ) : (
                <form onSubmit={handleSubmitRegrade} className="space-y-3">
                  <div className="space-y-1">
                    <label className="block font-mono text-xs font-medium">
                      {t('result.stepIdLabel')}
                    </label>
                    <input
                      type="text"
                      value={stepId}
                      onChange={(e) => setStepId(e.target.value)}
                      className="w-full border border-rule bg-surface px-3 py-1.5 font-mono text-sm"
                    />
                  </div>
                  <div className="space-y-1">
                    <label className="block font-mono text-xs font-medium">
                      {t('result.reasonLabel')}
                    </label>
                    <textarea
                      rows={3}
                      required
                      value={reason}
                      onChange={(e) => setReason(e.target.value)}
                      className="w-full border border-rule bg-surface px-3 py-1.5 text-sm"
                    />
                  </div>
                  <Button type="submit" size="sm" disabled={submitting}>
                    <Send className="size-3.5" />
                    {t('result.submitRegrade')}
                  </Button>
                </form>
              )}
            </Card>
          </div>
        )
      ) : null}

      {viewerMode && (
        <ExamSessionViewerModal mode={viewerMode} onClose={() => setViewerMode(null)} />
      )}
    </div>
  )
}
