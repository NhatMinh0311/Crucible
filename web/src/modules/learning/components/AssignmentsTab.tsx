import { useState, useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import {
  Plus,
  Play,
  Clock,
  AlertTriangle,
  CalendarClock,
  CheckCircle,
  Pencil,
  UserCheck,
} from 'lucide-react'
import type { ApiProblem } from '@/shell/i18n/problem'
import { useFormat } from '@/shell/i18n/format'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import type { ClassMember } from '../api/classApi'
import { fetchAvailableLabs, type PublishedLabSummary } from '../api/learningPathApi'
import {
  fetchClassAssignments,
  createClassAssignment,
  updateAssignment,
  grantAssignmentExtension,
  startAssignmentAttempt,
  type AssignmentItem,
  type AssignmentCapacityWarning,
  type AssignmentAttemptResponse,
  type LatePolicy,
} from '../api/assignmentApi'

interface Props {
  classId: string
  members: ClassMember[]
  canManage: boolean
  canViewProgress?: boolean
  canStartAttempt?: boolean
}

/** Chuyển chuỗi ISO UTC sang định dạng input datetime-local theo giờ Việt Nam (+07:00). */
function isoToVietnamLocalInput(iso: string): string {
  const ms = new Date(iso).getTime() + 7 * 60 * 60 * 1000
  return new Date(ms).toISOString().slice(0, 16)
}

/** Chuyển giá trị input datetime-local (giờ Việt Nam +07:00) sang chuỗi ISO UTC. */
function vietnamLocalInputToIso(localValue: string): string {
  return new Date(`${localValue}:00+07:00`).toISOString()
}

export function AssignmentsTab({
  classId,
  members,
  canManage,
  canViewProgress = canManage,
  canStartAttempt = !canViewProgress,
}: Props) {
  const { t } = useTranslation(['learning', 'shell'])
  const fmt = useFormat()

  const [assignments, setAssignments] = useState<AssignmentItem[]>([])
  const [availableLabs, setAvailableLabs] = useState<PublishedLabSummary[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<ApiProblem | null>(null)
  const [errorProblem, setErrorProblem] = useState<ApiProblem | null>(null)
  const [startingId, setStartingId] = useState<string | null>(null)
  const [startedAttempt, setStartedAttempt] = useState<AssignmentAttemptResponse | null>(null)
  const [extensionBanner, setExtensionBanner] = useState(false)

  // Modal tạo/sửa bài tập
  const [showEditorModal, setShowEditorModal] = useState(false)
  const [editingAssignment, setEditingAssignment] = useState<AssignmentItem | null>(null)
  const [formTitle, setFormTitle] = useState('')
  const [formDescription, setFormDescription] = useState('')
  const [formLabId, setFormLabId] = useState('')
  const [formDueAt, setFormDueAt] = useState('')
  const [formMaxAttempts, setFormMaxAttempts] = useState(3)
  const [formLatePolicy, setFormLatePolicy] = useState<LatePolicy>('REJECT')
  const [formPenaltyPercent, setFormPenaltyPercent] = useState(10)
  const [formMaxLateDays, setFormMaxLateDays] = useState(2)
  const [capacityWarning, setCapacityWarning] = useState<AssignmentCapacityWarning | null>(null)

  // Modal cấp gia hạn riêng
  const [extensionTarget, setExtensionTarget] = useState<AssignmentItem | null>(null)
  const [extStudentUserId, setExtStudentUserId] = useState('')
  const [extDueAt, setExtDueAt] = useState('')
  const [extReason, setExtReason] = useState('')

  const linkedStudents = members.filter((m) => m.role === 'STUDENT' && Boolean(m.userId))

  const loadAssignments = async () => {
    try {
      setLoading(true)
      setLoadError(null)
      const data = await fetchClassAssignments(classId)
      setAssignments(data)
    } catch (err: unknown) {
      setLoadError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void loadAssignments()
  }, [classId])

  const openCreateModal = async () => {
    setErrorProblem(null)
    setCapacityWarning(null)
    setEditingAssignment(null)
    setFormTitle('')
    setFormDescription('')
    setFormMaxAttempts(3)
    setFormLatePolicy('REJECT')
    setFormPenaltyPercent(10)
    setFormMaxLateDays(2)
    const defaultDue = new Date(Date.now() + 7 * 24 * 60 * 60 * 1000).toISOString()
    setFormDueAt(isoToVietnamLocalInput(defaultDue))
    setShowEditorModal(true)
    try {
      const labs = await fetchAvailableLabs()
      setAvailableLabs(labs)
      setFormLabId(labs[0]?.labId ?? '')
    } catch {
      setAvailableLabs([])
      setFormLabId('')
    }
  }

  const openEditModal = (assignment: AssignmentItem) => {
    setErrorProblem(null)
    setCapacityWarning(null)
    setEditingAssignment(assignment)
    setFormTitle(assignment.title)
    setFormDescription(assignment.description ?? '')
    setFormLabId(assignment.labId)
    setFormDueAt(isoToVietnamLocalInput(assignment.dueAt))
    setFormMaxAttempts(assignment.maxAttempts)
    setFormLatePolicy(assignment.latePolicy)
    setFormPenaltyPercent(Math.round(assignment.latePenaltyPerDay * 100))
    setFormMaxLateDays(assignment.maxLateDays > 0 ? assignment.maxLateDays : 2)
    setShowEditorModal(true)
  }

  const submitAssignment = async (confirmWarning: boolean) => {
    setErrorProblem(null)
    try {
      const dueAtIso = vietnamLocalInputToIso(formDueAt)
      const penaltyRatio = formLatePolicy === 'ALLOW_LATE' ? Number((formPenaltyPercent / 100).toFixed(4)) : 0
      const maxLateDays = formLatePolicy === 'ALLOW_LATE' ? formMaxLateDays : 0

      const result = editingAssignment
        ? await updateAssignment(editingAssignment.id, {
            title: formTitle,
            description: formDescription || undefined,
            dueAt: dueAtIso,
            maxAttempts: formMaxAttempts,
            latePolicy: formLatePolicy,
            latePenaltyPerDay: penaltyRatio,
            maxLateDays,
            confirmCapacityWarning: confirmWarning,
          })
        : await createClassAssignment(classId, {
            labId: formLabId,
            title: formTitle,
            description: formDescription || undefined,
            dueAt: dueAtIso,
            maxAttempts: formMaxAttempts,
            latePolicy: formLatePolicy,
            latePenaltyPerDay: penaltyRatio,
            maxLateDays,
            confirmCapacityWarning: confirmWarning,
          })

      if (!result.saved && result.capacityWarning) {
        setCapacityWarning(result.capacityWarning)
        return
      }
      setShowEditorModal(false)
      setCapacityWarning(null)
      await loadAssignments()
    } catch (err: unknown) {
      setErrorProblem(typeof err === 'object' && err ? (err as ApiProblem) : {})
    }
  }

  const handleSaveForm = async (e: React.FormEvent) => {
    e.preventDefault()
    await submitAssignment(false)
  }

  const openExtensionModal = (assignment: AssignmentItem) => {
    setErrorProblem(null)
    setExtensionBanner(false)
    setExtensionTarget(assignment)
    setExtStudentUserId(linkedStudents[0]?.userId ?? '')
    const extendedDefault = new Date(new Date(assignment.dueAt).getTime() + 2 * 24 * 60 * 60 * 1000).toISOString()
    setExtDueAt(isoToVietnamLocalInput(extendedDefault))
    setExtReason('')
  }

  const handleGrantExtension = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!extensionTarget || !extStudentUserId) return
    setErrorProblem(null)
    try {
      await grantAssignmentExtension(extensionTarget.id, {
        userId: extStudentUserId,
        extendedDueAt: vietnamLocalInputToIso(extDueAt),
        reason: extReason,
      })
      setExtensionTarget(null)
      setExtensionBanner(true)
      await loadAssignments()
    } catch (err: unknown) {
      setErrorProblem(typeof err === 'object' && err ? (err as ApiProblem) : {})
    }
  }

  const handleStartAttempt = async (assignmentId: string) => {
    setErrorProblem(null)
    setStartedAttempt(null)
    setStartingId(assignmentId)
    try {
      const idempotencyKey = typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
        ? crypto.randomUUID()
        : undefined
      const created = await startAssignmentAttempt(assignmentId, idempotencyKey)
      setStartedAttempt(created)
      await loadAssignments()
    } catch (err: unknown) {
      setErrorProblem(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setStartingId(null)
    }
  }

  if (loading && assignments.length === 0 && !loadError) {
    return <div className="py-12 text-center font-mono text-sm text-muted-foreground">{t('learning:common.loading')}</div>
  }

  if (loadError && assignments.length === 0) {
    return (
      <div className="space-y-4">
        <ProblemAlert problem={loadError} ns="learning" />
      </div>
    )
  }

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <h2 className="font-display text-lg font-semibold tracking-tight">{t('learning:assignments.title')}</h2>
        {canManage && (
          <Button variant="primary" size="sm" onClick={() => void openCreateModal()}>
            <Plus className="size-4" />
            {t('learning:assignments.create')}
          </Button>
        )}
      </div>

      {loadError && <ProblemAlert problem={loadError} ns="learning" />}

      {extensionBanner && (
        <div className="border border-success bg-surface px-4 py-3 text-sm font-mono text-success flex items-center gap-2">
          <CheckCircle className="size-4 shrink-0" />
          <span>{t('learning:assignments.extensionSaved')}</span>
        </div>
      )}

      {startedAttempt && (
        <div className="border border-success bg-surface px-4 py-3 text-sm font-mono text-success flex items-center gap-2">
          <CheckCircle className="size-4 shrink-0" />
          <span>
            {t('learning:assignments.attemptStarted', {
              number: startedAttempt.attemptNumber,
              attemptId: startedAttempt.attemptId,
            })}
          </span>
        </div>
      )}

      {errorProblem && !showEditorModal && !extensionTarget && <ProblemAlert problem={errorProblem} ns="learning" />}

      {assignments.length === 0 ? (
        <Card className="text-center py-12">
          <p className="text-sm font-mono text-muted-foreground">{t('learning:assignments.empty')}</p>
        </Card>
      ) : (
        <div className="space-y-3">
          {assignments.map((item) => {
            const penaltyPercent = Math.round(item.latePenaltyPerDay * 100)
            const isAttemptLimitReached = item.usedAttempts >= item.maxAttempts
            const isPastFinalCutoff = !item.canStart && !isAttemptLimitReached
            return (
              <Card key={item.id} className="space-y-3">
                <div className="flex flex-col md:flex-row md:items-start justify-between gap-4">
                  <div className="space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2 text-xs font-mono">
                      <span className="px-2 py-0.5 border border-rule font-bold text-primary">{item.labSlug}</span>
                      <span className="text-muted-foreground">{item.labTitle}</span>
                      <span className="px-2 py-0.5 border border-rule text-muted-foreground">
                        {item.latePolicy === 'ALLOW_LATE'
                          ? t('learning:assignments.lateRule', {
                              days: item.maxLateDays,
                              percent: penaltyPercent,
                            })
                          : t('learning:assignments.noLateRule')}
                      </span>
                    </div>

                    <CardTitle className="text-base">{item.title}</CardTitle>
                    {item.description && <p className="text-sm text-muted-foreground">{item.description}</p>}

                    <div className="flex flex-wrap items-center gap-4 text-xs font-mono text-muted-foreground">
                      <span className="inline-flex items-center gap-1">
                        <Clock className="size-3.5" />
                        {t('learning:assignments.dueAt', { time: fmt.dateTime(item.dueAt) })}
                      </span>
                      {item.myExtension && (
                        <span className="inline-flex items-center gap-1 text-primary font-semibold">
                          <CalendarClock className="size-3.5" />
                          {t('learning:assignments.extendedDueAt', {
                            time: fmt.dateTime(item.myExtension.extendedDueAt),
                          })}
                        </span>
                      )}
                      {item.latePolicy === 'ALLOW_LATE' && item.maxLateDays > 0 && (
                        <span>
                          {t('learning:assignments.finalCutoff', { time: fmt.dateTime(item.finalCutoffAt) })}
                        </span>
                      )}
                    </div>

                    <div className="flex flex-wrap items-center gap-4 text-xs font-mono text-muted-foreground">
                      {canStartAttempt && (
                        <>
                          <span>
                            {t('learning:assignments.attemptsProgress', {
                              used: item.usedAttempts,
                              max: item.maxAttempts,
                            })}
                          </span>
                          <span>
                            {item.bestScore !== undefined && item.bestScore !== null
                              ? t('learning:assignments.bestScore', {
                                  score: item.bestScore,
                                  maxScore: item.maxScore,
                                })
                              : t('learning:assignments.noScore')}
                          </span>
                        </>
                      )}
                      {canViewProgress && (
                        <span className="text-primary font-semibold">
                          {t('learning:assignments.submittedProgress', {
                            submitted: item.submittedStudentCount ?? 0,
                            total: item.totalStudentCount ?? 0,
                          })}
                        </span>
                      )}
                    </div>
                  </div>

                  <div className="flex flex-wrap items-center gap-2 shrink-0">
                    {canManage && (
                      <>
                        <Button variant="outline" size="sm" onClick={() => openEditModal(item)}>
                          <Pencil className="size-3.5" />
                          {t('learning:assignments.edit')}
                        </Button>
                        <Button variant="outline" size="sm" onClick={() => openExtensionModal(item)}>
                          <UserCheck className="size-3.5" />
                          {t('learning:assignments.grantExtension')}
                        </Button>
                      </>
                    )}
                    {canStartAttempt && (
                      <Button
                        variant={item.canStart ? 'primary' : 'outline'}
                        size="sm"
                        disabled={!item.canStart || startingId === item.id}
                        onClick={() => void handleStartAttempt(item.id)}
                      >
                        <Play className="size-4" />
                        {isPastFinalCutoff
                          ? t('learning:assignments.closed')
                          : isAttemptLimitReached
                            ? t('learning:assignments.attemptLimitReached')
                            : item.activeAttemptId
                              ? t('learning:assignments.continueAttempt')
                              : t('learning:assignments.startAttempt')}
                      </Button>
                    )}
                  </div>
                </div>

                {canViewProgress && item.extensions && item.extensions.length > 0 && (
                  <div className="border-t border-rule pt-2.5 text-xs font-mono space-y-1">
                    <div className="font-bold text-muted-foreground">
                      {t('learning:assignments.extensionsList', { count: item.extensions.length })}
                    </div>
                    {item.extensions.map((ext) => (
                      <div key={ext.id} className="flex flex-wrap items-center justify-between gap-2 text-muted-foreground">
                        <span>
                          {ext.studentIdNumber ? `${ext.studentIdNumber} · ` : ''}
                          {ext.studentName || ext.userId} — {ext.reason}
                        </span>
                        <span className="text-primary">{fmt.dateTime(ext.extendedDueAt)}</span>
                      </div>
                    ))}
                  </div>
                )}
              </Card>
            )
          })}
        </div>
      )}

      {showEditorModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="w-full max-w-xl bg-surface border-rule max-h-[90vh] overflow-y-auto">
            <CardTitle className="border-b border-rule pb-3">
              {editingAssignment ? t('learning:assignments.edit') : t('learning:assignments.create')}
            </CardTitle>
            <form onSubmit={handleSaveForm} className="mt-4 space-y-4">
              {errorProblem && <ProblemAlert problem={errorProblem} ns="learning" />}

              {capacityWarning && (
                <div className="border border-signal bg-surface p-3.5 space-y-2 text-xs font-mono" role="alert">
                  <div className="flex items-center gap-2 font-bold text-signal">
                    <AlertTriangle className="size-4 shrink-0" />
                    <span>{t('learning:assignments.capacityWarningTitle')}</span>
                  </div>
                  <p className="text-muted-foreground">
                    {t('learning:assignments.capacityWarningWindow', {
                      from: fmt.dateTime(capacityWarning.windowFrom),
                      to: fmt.dateTime(capacityWarning.windowTo),
                      profile: capacityWarning.profile,
                    })}
                  </p>
                  <p>{t('learning:assignments.capacityWarningEstimated', { estimated: capacityWarning.estimatedSessions })}</p>
                  {capacityWarning.availableSlots !== undefined && capacityWarning.availableSlots !== null && (
                    <p>
                      {t('learning:assignments.capacityWarningCluster', {
                        effective: capacityWarning.effectiveAvailableSlots ?? 0,
                        available: capacityWarning.availableSlots,
                        overlap: capacityWarning.overlappingAssignmentSessions,
                      })}
                    </p>
                  )}
                  <p>{t('learning:assignments.capacityWarningClass', { limit: capacityWarning.classMaxConcurrentSessions })}</p>
                  <p className="text-muted-foreground">{t('learning:assignments.capacityWarningHint')}</p>
                  <div className="pt-1">
                    <Button type="button" variant="primary" size="sm" onClick={() => void submitAssignment(true)}>
                      {t('learning:assignments.confirmSaveWithWarning')}
                    </Button>
                  </div>
                </div>
              )}

              {!editingAssignment && (
                <div>
                  <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldLab')}</label>
                  {availableLabs.length > 0 ? (
                    <select
                      value={formLabId}
                      onChange={(e) => setFormLabId(e.target.value)}
                      className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                    >
                      {availableLabs.map((lab) => (
                        <option key={lab.labId} value={lab.labId}>
                          {lab.title} ({lab.slug})
                        </option>
                      ))}
                    </select>
                  ) : (
                    <input
                      required
                      value={formLabId}
                      onChange={(e) => setFormLabId(e.target.value)}
                      placeholder={t('learning:assignments.placeholders.labUuid')}
                      className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                    />
                  )}
                </div>
              )}

              <div>
                <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldTitle')}</label>
                <input
                  required
                  maxLength={255}
                  value={formTitle}
                  onChange={(e) => setFormTitle(e.target.value)}
                  placeholder={t('learning:assignments.placeholders.title')}
                  className="w-full h-10 px-3 border border-rule bg-background text-sm focus:border-primary focus:outline-none"
                />
              </div>

              <div>
                <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldDescription')}</label>
                <input
                  maxLength={2000}
                  value={formDescription}
                  onChange={(e) => setFormDescription(e.target.value)}
                  placeholder={t('learning:assignments.placeholders.description')}
                  className="w-full h-10 px-3 border border-rule bg-background text-sm focus:border-primary focus:outline-none"
                />
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldDueAt')}</label>
                  <input
                    type="datetime-local"
                    required
                    value={formDueAt}
                    onChange={(e) => {
                      setFormDueAt(e.target.value)
                      setCapacityWarning(null)
                    }}
                    className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                  />
                </div>
                <div>
                  <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldMaxAttempts')}</label>
                  <input
                    type="number"
                    min={1}
                    max={50}
                    required
                    value={formMaxAttempts}
                    onChange={(e) => setFormMaxAttempts(Number(e.target.value))}
                    className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                  />
                </div>
              </div>

              <div>
                <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldLatePolicy')}</label>
                <select
                  value={formLatePolicy}
                  onChange={(e) => setFormLatePolicy(e.target.value as LatePolicy)}
                  className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                >
                  <option value="REJECT">{t('learning:assignments.policyReject')}</option>
                  <option value="ALLOW_LATE">{t('learning:assignments.policyAllowLate')}</option>
                </select>
              </div>

              {formLatePolicy === 'ALLOW_LATE' && (
                <div className="grid grid-cols-1 md:grid-cols-2 gap-3">
                  <div>
                    <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldMaxLateDays')}</label>
                    <input
                      type="number"
                      min={1}
                      max={30}
                      required
                      value={formMaxLateDays}
                      onChange={(e) => setFormMaxLateDays(Number(e.target.value))}
                      className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-mono mb-1">{t('learning:assignments.fieldPenaltyPerDay')}</label>
                    <input
                      type="number"
                      min={0}
                      max={100}
                      required
                      value={formPenaltyPercent}
                      onChange={(e) => setFormPenaltyPercent(Number(e.target.value))}
                      className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                    />
                  </div>
                </div>
              )}

              <div className="flex justify-end gap-2 pt-2 border-t border-rule">
                <Button type="button" variant="outline" onClick={() => setShowEditorModal(false)}>
                  {t('learning:classes.cancel')}
                </Button>
                <Button type="submit" variant="primary">
                  {t('learning:classes.save')}
                </Button>
              </div>
            </form>
          </Card>
        </div>
      )}

      {extensionTarget && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="w-full max-w-md bg-surface border-rule">
            <CardTitle className="border-b border-rule pb-3">{t('learning:assignments.extensionModalTitle')}</CardTitle>
            <form onSubmit={handleGrantExtension} className="mt-4 space-y-4">
              {errorProblem && <ProblemAlert problem={errorProblem} ns="learning" />}
              <p className="border border-rule bg-background px-3 py-2 text-xs font-mono text-muted-foreground">
                {t('learning:assignments.extensionActiveAttemptNote')}
              </p>
              {linkedStudents.length === 0 ? (
                <p className="text-xs font-mono text-muted-foreground">{t('learning:assignments.noLinkedStudents')}</p>
              ) : (
                <>
                  <div>
                    <label className="block text-xs font-mono mb-1">{t('learning:assignments.extensionStudent')}</label>
                    <select
                      value={extStudentUserId}
                      onChange={(e) => setExtStudentUserId(e.target.value)}
                      className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                    >
                      {linkedStudents.map((st) => (
                        <option key={st.userId} value={st.userId}>
                          {st.studentIdNumber ? `${st.studentIdNumber} — ` : ''}
                          {st.fullName} ({st.email})
                        </option>
                      ))}
                    </select>
                  </div>
                  <div>
                    <label className="block text-xs font-mono mb-1">{t('learning:assignments.extensionDueAt')}</label>
                    <input
                      type="datetime-local"
                      required
                      value={extDueAt}
                      onChange={(e) => setExtDueAt(e.target.value)}
                      className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-mono mb-1">{t('learning:assignments.extensionReason')}</label>
                    <input
                      required
                      maxLength={1000}
                      value={extReason}
                      onChange={(e) => setExtReason(e.target.value)}
                      placeholder={t('learning:assignments.placeholders.reason')}
                      className="w-full h-10 px-3 border border-rule bg-background text-sm focus:border-primary focus:outline-none"
                    />
                  </div>
                </>
              )}
              <div className="flex justify-end gap-2 pt-2 border-t border-rule">
                <Button type="button" variant="outline" onClick={() => setExtensionTarget(null)}>
                  {t('learning:classes.cancel')}
                </Button>
                <Button type="submit" variant="primary" disabled={linkedStudents.length === 0}>
                  {t('learning:classes.save')}
                </Button>
              </div>
            </form>
          </Card>
        </div>
      )}
    </div>
  )
}
