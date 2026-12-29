import { Check, Download, Send, X } from 'lucide-react'
import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  fetchClassGradebook,
  fetchClassGradebookCsv,
  fetchExamRegradeRequests,
  publishExamGrades,
  updateRegradeRequest,
  type ClassGradebookResponse,
  type RegradeRequestItem,
} from '../api/integrityApi'

interface GradebookTabProps {
  classId: string
}

/**
 * Màn hình SCR-30: Bảng điểm tổng hợp lớp, xuất CSV, công bố điểm kỳ thi và xử lý phúc khảo
 * (L10, L11, L14, AC-L3.3, AC-L3.5, BR-M3.21, BR-M3.22).
 */
export function GradebookTab({ classId }: GradebookTabProps) {
  const { t } = useTranslation('learning')

  const [gradebook, setGradebook] = useState<ClassGradebookResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<ApiProblem | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const [selectedExamId, setSelectedExamId] = useState<string>('')
  const [regrades, setRegrades] = useState<RegradeRequestItem[]>([])
  const [taComments, setTaComments] = useState<Record<string, string>>({})
  const [resolveTarget, setResolveTarget] = useState<RegradeRequestItem | null>(null)
  const [resolveApprove, setResolveApprove] = useState(true)
  const [newScore, setNewScore] = useState('')
  const [decisionReason, setDecisionReason] = useState('')

  const loadGradebook = useCallback(async () => {
    setLoading(true)
    try {
      const gb = await fetchClassGradebook(classId)
      setGradebook(gb)
      setError(null)
      const firstExam = gb.columns.find((c) => c.type === 'EXAM')
      if (firstExam && !selectedExamId) {
        setSelectedExamId(firstExam.id)
      }
    } catch (err) {
      setError(err as ApiProblem)
    } finally {
      setLoading(false)
    }
  }, [classId, selectedExamId])

  useEffect(() => {
    void loadGradebook()
  }, [loadGradebook])

  const loadRegrades = useCallback(async () => {
    if (!selectedExamId) {
      setRegrades([])
      return
    }
    try {
      const items = await fetchExamRegradeRequests(selectedExamId)
      setRegrades(items)
    } catch (err) {
      setError(err as ApiProblem)
    }
  }, [selectedExamId])

  useEffect(() => {
    void loadRegrades()
  }, [loadRegrades])

  async function handleExportCsv() {
    setError(null)
    try {
      const csv = await fetchClassGradebookCsv(classId)
      const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' })
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `gradebook-${gradebook?.classCode ?? classId}.csv`
      a.click()
      URL.revokeObjectURL(url)
    } catch (err) {
      setError(err as ApiProblem)
    }
  }

  async function handlePublishExam(examId: string, title: string) {
    if (!window.confirm(t('gradebook.publishConfirm', { title }))) return
    setError(null)
    setNotice(null)
    try {
      await publishExamGrades(examId)
      setNotice(t('gradebook.publishedSuccess'))
      await loadGradebook()
    } catch (err) {
      setError(err as ApiProblem)
    }
  }

  async function handleSaveTaComment(requestId: string) {
    const comment = (taComments[requestId] ?? '').trim()
    if (!comment) return
    setError(null)
    try {
      await updateRegradeRequest(requestId, { taComment: comment })
      await loadRegrades()
    } catch (err) {
      setError(err as ApiProblem)
    }
  }

  async function handleResolveRegrade(e: React.FormEvent) {
    e.preventDefault()
    if (!resolveTarget) return
    setError(null)
    try {
      await updateRegradeRequest(resolveTarget.id, {
        decision: resolveApprove ? 'APPROVE' : 'REJECT',
        newScore: resolveApprove ? Number(newScore) : undefined,
        decisionReason: decisionReason.trim(),
      })
      setResolveTarget(null)
      setDecisionReason('')
      await loadRegrades()
      await loadGradebook()
    } catch (err) {
      setError(err as ApiProblem)
    }
  }

  const examColumns = gradebook?.columns.filter((c) => c.type === 'EXAM') ?? []

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <span className="border border-rule px-2 py-0.5 font-mono text-xs font-semibold text-muted-foreground">
            {t('gradebook.screenCode')}
          </span>
          <h2 className="font-display text-lg font-bold tracking-tight">{t('gradebook.title')}</h2>
        </div>
        <Button variant="outline" size="sm" onClick={() => void handleExportCsv()}>
          <Download className="size-3.5" />
          {t('gradebook.exportCsv')}
        </Button>
      </div>

      {error && <ProblemAlert problem={error} ns="learning" />}
      {notice && (
        <div className="border border-primary/40 bg-primary/10 px-3 py-2 text-sm text-primary">
          {notice}
        </div>
      )}

      {loading && !gradebook ? (
        <div className="py-10 text-center font-mono text-sm text-muted-foreground">
          {t('common.loading')}
        </div>
      ) : gradebook ? (
        <>
          <Card className="overflow-x-auto p-0">
            {gradebook.rows.length === 0 ? (
              <div className="p-8 text-center text-sm text-muted-foreground">
                {t('gradebook.emptyRows')}
              </div>
            ) : (
              <table className="w-full border-collapse text-left text-sm">
                <thead>
                  <tr className="border-b border-rule bg-muted font-mono text-xs">
                    <th className="px-4 py-2.5">{t('common.studentId')}</th>
                    <th className="px-4 py-2.5">{t('common.fullName')}</th>
                    {gradebook.columns.map((col) => (
                      <th key={col.id} className="px-4 py-2.5">
                        <div className="space-y-1">
                          <div>{col.title}</div>
                          {col.type === 'EXAM' && col.status === 'ENDED' && gradebook.canPublish && (
                            <Button
                              size="sm"
                              onClick={() => void handlePublishExam(col.id, col.title)}
                            >
                              <Send className="size-3" />
                              {t('gradebook.publishExam')}
                            </Button>
                          )}
                        </div>
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {gradebook.rows.map((row) => (
                    <tr key={row.memberId} className="border-b border-rule last:border-b-0">
                      <td className="px-4 py-2.5 font-mono text-xs">{row.studentIdNumber ?? '—'}</td>
                      <td className="px-4 py-2.5 font-medium">{row.fullName}</td>
                      {row.cells.map((cell) => (
                        <td key={cell.columnId} className="px-4 py-2.5 font-mono text-xs">
                          <span>{cell.score !== undefined && cell.score !== null ? cell.score : '—'}</span>
                          {cell.incidentConclusion && (
                            <span className="ml-1.5 border border-signal/50 px-1 text-[10px] text-signal">
                              {cell.incidentConclusion}
                            </span>
                          )}
                        </td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </Card>

          {examColumns.length > 0 && (
            <Card className="space-y-3 p-4">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <h3 className="font-display text-base font-bold">{t('gradebook.regradesHeading')}</h3>
                <select
                  aria-label={t('gradebook.selectExamForRegrade')}
                  value={selectedExamId}
                  onChange={(e) => setSelectedExamId(e.target.value)}
                  className="border border-rule bg-surface px-3 py-1.5 font-mono text-xs"
                >
                  {examColumns.map((col) => (
                    <option key={col.id} value={col.id}>
                      {col.title}
                    </option>
                  ))}
                </select>
              </div>

              {regrades.length === 0 ? (
                <p className="text-sm text-muted-foreground">{t('gradebook.noRegrades')}</p>
              ) : (
                <div className="space-y-3">
                  {regrades.map((req) => (
                    <div key={req.id} className="space-y-2 border border-rule p-3 text-xs">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="font-medium">
                          {req.studentIdNumber ? `${req.studentIdNumber} — ` : ''}
                          {req.fullName ?? req.userId}
                        </span>
                        <span className="border border-rule px-2 py-0.5 font-mono">
                          {t(`gradebook.regradeStatus.${req.status}`)}
                        </span>
                      </div>
                      <div>{req.studentReason}</div>
                      {req.taComment && (
                        <div className="border-l-2 border-primary pl-2 text-muted-foreground">
                          {req.taComment}
                        </div>
                      )}
                      {(req.status === 'PENDING' || req.status === 'TA_COMMENTED') && (
                        <div className="flex flex-wrap items-center gap-2 pt-1">
                          {!gradebook.canPublish && (
                            <>
                              <input
                                type="text"
                                placeholder={t('gradebook.taCommentLabel')}
                                value={taComments[req.id] ?? req.taComment ?? ''}
                                onChange={(e) =>
                                  setTaComments((prev) => ({ ...prev, [req.id]: e.target.value }))
                                }
                                className="flex-1 border border-rule bg-surface px-2 py-1 text-xs"
                              />
                              <Button
                                size="sm"
                                variant="outline"
                                onClick={() => void handleSaveTaComment(req.id)}
                              >
                                {t('gradebook.saveTaComment')}
                              </Button>
                            </>
                          )}
                          {gradebook.canPublish && (
                            <>
                              <Button
                                size="sm"
                                onClick={() => {
                                  setResolveTarget(req)
                                  setResolveApprove(true)
                                  setNewScore(String(req.oldScore ?? 0))
                                  setDecisionReason('')
                                }}
                              >
                                <Check className="size-3.5" />
                                {t('gradebook.approveRegrade')}
                              </Button>
                              <Button
                                size="sm"
                                variant="outline"
                                onClick={() => {
                                  setResolveTarget(req)
                                  setResolveApprove(false)
                                  setDecisionReason('')
                                }}
                              >
                                <X className="size-3.5" />
                                {t('gradebook.rejectRegrade')}
                              </Button>
                            </>
                          )}
                        </div>
                      )}
                    </div>
                  ))}
                </div>
              )}
            </Card>
          )}
        </>
      ) : null}

      {resolveTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4">
          <form
            onSubmit={handleResolveRegrade}
            className="w-full max-w-md space-y-4 border border-rule bg-surface p-5"
          >
            <h3 className="font-display text-base font-bold">
              {resolveApprove ? t('gradebook.approveRegrade') : t('gradebook.rejectRegrade')}
            </h3>
            {resolveApprove && (
              <div className="space-y-1">
                <label className="block font-mono text-xs font-medium">
                  {t('gradebook.newScoreLabel')}
                </label>
                <input
                  type="number"
                  min={0}
                  step="0.5"
                  required
                  value={newScore}
                  onChange={(e) => setNewScore(e.target.value)}
                  className="w-full border border-rule bg-surface px-3 py-1.5 font-mono text-sm"
                />
              </div>
            )}
            <div className="space-y-1">
              <label className="block font-mono text-xs font-medium">
                {t('gradebook.decisionReasonLabel')}
              </label>
              <textarea
                rows={3}
                required
                value={decisionReason}
                onChange={(e) => setDecisionReason(e.target.value)}
                className="w-full border border-rule bg-surface px-3 py-1.5 text-sm"
              />
            </div>
            <div className="flex justify-end gap-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={() => setResolveTarget(null)}
              >
                {t('exams.viewer.close')}
              </Button>
              <Button type="submit" size="sm">
                {resolveApprove ? t('gradebook.approveRegrade') : t('gradebook.rejectRegrade')}
              </Button>
            </div>
          </form>
        </div>
      )}
    </div>
  )
}
