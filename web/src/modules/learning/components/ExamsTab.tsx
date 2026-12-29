import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import {
  AlertTriangle,
  CalendarClock,
  Check,
  Clock,
  Edit3,
  ExternalLink,
  Monitor,
  Plus,
  RefreshCw,
  Trash2,
  X,
} from 'lucide-react'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import type { ClassMember } from '../api/classApi'
import { fetchAvailableLabs, type PublishedLabSummary } from '../api/learningPathApi'
import {
  cancelExam,
  createClassExam,
  createExamTimeAdjustment,
  decideExamTimeAdjustment,
  fetchClassExams,
  fetchExamTimeAdjustments,
  syncExamReservation,
  updateExam,
  type CapacityWindowSuggestion,
  type ExamFeedbackMode,
  type ExamItem,
  type ExamProblemWithCapacity,
  type ExamTimeAdjustmentItem,
} from '../api/examApi'

interface Props {
  classId: string
  myRole?: 'INSTRUCTOR' | 'TEACHING_ASSISTANT' | 'STUDENT'
  isAdmin: boolean
  members: ClassMember[]
}

function isoToVietnamLocalInput(iso: string): string {
  const date = new Date(iso)
  const vnMs = date.getTime() + 7 * 60 * 60 * 1000
  const vn = new Date(vnMs)
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${vn.getUTCFullYear()}-${pad(vn.getUTCMonth() + 1)}-${pad(vn.getUTCDate())}T${pad(vn.getUTCHours())}:${pad(vn.getUTCMinutes())}`
}

function vietnamLocalInputToIso(val: string): string {
  if (!val) return ''
  const withSeconds = val.length === 16 ? `${val}:00` : val
  return new Date(`${withSeconds}+07:00`).toISOString()
}

function defaultWindowInputs() {
  const start = new Date(Date.now() + 2 * 60 * 60 * 1000)
  const end = new Date(start.getTime() + 90 * 60 * 1000)
  const entry = new Date(start.getTime() + 30 * 60 * 1000)
  return {
    start: isoToVietnamLocalInput(start.toISOString()),
    end: isoToVietnamLocalInput(end.toISOString()),
    entry: isoToVietnamLocalInput(entry.toISOString()),
  }
}

export function ExamsTab({ classId, myRole, isAdmin, members }: Props) {
  const { t } = useTranslation(['learning', 'shell'])
  const fmt = useFormat()

  const canManage = myRole === 'INSTRUCTOR' || isAdmin
  const isStaff = canManage || myRole === 'TEACHING_ASSISTANT'
  const linkedStudents = members.filter((m) => m.role === 'STUDENT' && m.userId)

  const [exams, setExams] = useState<ExamItem[]>([])
  const [labs, setLabs] = useState<PublishedLabSummary[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<ApiProblem | null>(null)
  const [actionError, setActionError] = useState<ApiProblem | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const [showFormModal, setShowFormModal] = useState(false)
  const [editingExam, setEditingExam] = useState<ExamItem | null>(null)
  const [labId, setLabId] = useState('')
  const [title, setTitle] = useState('')
  const [description, setDescription] = useState('')
  const [startTimeInput, setStartTimeInput] = useState('')
  const [endTimeInput, setEndTimeInput] = useState('')
  const [entryDeadlineInput, setEntryDeadlineInput] = useState('')
  const [feedbackMode, setFeedbackMode] = useState<ExamFeedbackMode>('RECORDED_ONLY')
  const [hintsEnabled, setHintsEnabled] = useState(false)
  const [regradeWindowDays, setRegradeWindowDays] = useState(7)
  const [formProblem, setFormProblem] = useState<ExamProblemWithCapacity | null>(null)
  const [saving, setSaving] = useState(false)

  const [confirmCancelExam, setConfirmCancelExam] = useState<ExamItem | null>(null)
  const [syncingId, setSyncingId] = useState<string | null>(null)

  const [adjustmentsExam, setAdjustmentsExam] = useState<ExamItem | null>(null)
  const [adjustments, setAdjustments] = useState<ExamTimeAdjustmentItem[]>([])
  const [adjStudentId, setAdjStudentId] = useState('')
  const [adjMinutes, setAdjMinutes] = useState(10)
  const [adjReason, setAdjReason] = useState('')
  const [adjError, setAdjError] = useState<ApiProblem | null>(null)

  const loadData = useCallback(async () => {
    try {
      setLoading(true)
      setLoadError(null)
      const [examList, labList] = await Promise.all([
        fetchClassExams(classId),
        canManage ? fetchAvailableLabs().catch(() => []) : Promise.resolve([]),
      ])
      setExams(examList)
      setLabs(labList)
    } catch (err: unknown) {
      setLoadError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setLoading(false)
    }
  }, [classId, canManage])

  useEffect(() => {
    void loadData()
  }, [loadData])

  const openCreateModal = () => {
    const def = defaultWindowInputs()
    setEditingExam(null)
    setLabId(labs[0]?.labId ?? '')
    setTitle('')
    setDescription('')
    setStartTimeInput(def.start)
    setEndTimeInput(def.end)
    setEntryDeadlineInput(def.entry)
    setFeedbackMode('RECORDED_ONLY')
    setHintsEnabled(false)
    setRegradeWindowDays(7)
    setFormProblem(null)
    setShowFormModal(true)
  }

  const openEditModal = (exam: ExamItem) => {
    setEditingExam(exam)
    setLabId(exam.labId)
    setTitle(exam.title)
    setDescription(exam.description ?? '')
    setStartTimeInput(isoToVietnamLocalInput(exam.startTime))
    setEndTimeInput(isoToVietnamLocalInput(exam.endTime))
    setEntryDeadlineInput(isoToVietnamLocalInput(exam.entryDeadline))
    setFeedbackMode(exam.feedbackMode)
    setHintsEnabled(exam.hintsEnabled)
    setRegradeWindowDays(exam.regradeWindowDays)
    setFormProblem(null)
    setShowFormModal(true)
  }

  const applySuggestedWindow = (win: CapacityWindowSuggestion) => {
    setStartTimeInput(isoToVietnamLocalInput(win.startsAt))
    setEndTimeInput(isoToVietnamLocalInput(win.endsAt))
    const startMs = new Date(win.startsAt).getTime()
    const endMs = new Date(win.endsAt).getTime()
    const entryMs = Math.min(endMs, startMs + 30 * 60 * 1000)
    setEntryDeadlineInput(isoToVietnamLocalInput(new Date(entryMs).toISOString()))
    setFormProblem(null)
  }

  const handleSaveExam = async (e: React.FormEvent) => {
    e.preventDefault()
    setFormProblem(null)
    setSaving(true)
    try {
      const startIso = vietnamLocalInputToIso(startTimeInput)
      const endIso = vietnamLocalInputToIso(endTimeInput)
      const entryIso = vietnamLocalInputToIso(entryDeadlineInput)

      if (editingExam) {
        await updateExam(editingExam.id, {
          title,
          description: description.trim() || undefined,
          startTime: startIso,
          endTime: endIso,
          entryDeadline: entryIso,
          feedbackMode,
          hintsEnabled,
          regradeWindowDays,
        })
      } else {
        await createClassExam(classId, {
          labId: labId.trim(),
          title,
          description: description.trim() || undefined,
          startTime: startIso,
          endTime: endIso,
          entryDeadline: entryIso,
          feedbackMode,
          hintsEnabled,
          regradeWindowDays,
        })
      }
      setShowFormModal(false)
      await loadData()
    } catch (err: unknown) {
      setFormProblem(typeof err === 'object' && err ? (err as ExamProblemWithCapacity) : {})
    } finally {
      setSaving(false)
    }
  }

  const handleConfirmCancel = async () => {
    if (!confirmCancelExam) return
    setActionError(null)
    setNotice(null)
    try {
      await cancelExam(confirmCancelExam.id)
      setConfirmCancelExam(null)
      await loadData()
    } catch (err: unknown) {
      setConfirmCancelExam(null)
      setActionError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    }
  }

  const handleRetrySync = async (exam: ExamItem) => {
    setActionError(null)
    setNotice(null)
    setSyncingId(exam.id)
    try {
      await syncExamReservation(exam.id)
      setNotice(t('learning:exams.reservationSynced'))
      await loadData()
    } catch (err: unknown) {
      setActionError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setSyncingId(null)
    }
  }

  const openAdjustmentsModal = async (exam: ExamItem) => {
    setAdjustmentsExam(exam)
    setAdjError(null)
    setAdjReason('')
    setAdjMinutes(10)
    setAdjStudentId(linkedStudents[0]?.userId ?? '')
    try {
      const list = await fetchExamTimeAdjustments(exam.id)
      setAdjustments(list)
    } catch (err: unknown) {
      setAdjError(typeof err === 'object' && err ? (err as ApiProblem) : {})
      setAdjustments([])
    }
  }

  const handleSubmitExtraTime = async (e: React.FormEvent) => {
    e.preventDefault()
    if (!adjustmentsExam || !adjStudentId) return
    setAdjError(null)
    try {
      await createExamTimeAdjustment(adjustmentsExam.id, {
        userId: adjStudentId,
        minutes: adjMinutes,
        reason: adjReason,
      })
      setAdjReason('')
      const list = await fetchExamTimeAdjustments(adjustmentsExam.id)
      setAdjustments(list)
      await loadData()
    } catch (err: unknown) {
      setAdjError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    }
  }

  const handleDecideAdjustment = async (adjustmentId: string, approve: boolean) => {
    if (!adjustmentsExam) return
    setAdjError(null)
    try {
      await decideExamTimeAdjustment(adjustmentId, { approve })
      const list = await fetchExamTimeAdjustments(adjustmentsExam.id)
      setAdjustments(list)
      await loadData()
    } catch (err: unknown) {
      setAdjError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <span className="border border-rule bg-surface px-1.5 py-0.5 font-mono text-xs text-muted-foreground">
            {t('learning:exams.scheduleScreenCode')}
          </span>
          <h2 className="font-display text-lg font-semibold tracking-tight">
            {t('learning:exams.title')}
          </h2>
        </div>
        {canManage && (
          <Button variant="primary" size="sm" onClick={openCreateModal}>
            <Plus className="size-4" />
            {t('learning:exams.schedule')}
          </Button>
        )}
      </div>

      {loadError && <ProblemAlert problem={loadError} ns="learning" />}
      {actionError && <ProblemAlert problem={actionError} ns="learning" />}
      {notice && (
        <div className="border border-success/40 bg-success/10 px-4 py-3 text-sm text-success">
          {notice}
        </div>
      )}

      {loading ? (
        <div className="py-10 text-center font-mono text-sm text-muted-foreground">
          {t('learning:common.loading')}
        </div>
      ) : !loadError && exams.length === 0 ? (
        <Card className="py-10 text-center">
          <CalendarClock className="mx-auto mb-3 size-9 text-muted-foreground" />
          <p className="text-sm text-muted-foreground">{t('learning:exams.empty')}</p>
        </Card>
      ) : (
        <div className="space-y-3">
          {exams.map((exam) => (
            <Card key={exam.id} className="space-y-3">
              <div className="flex flex-wrap items-start justify-between gap-4">
                <div className="space-y-1.5">
                  <div className="flex flex-wrap items-center gap-2 font-mono text-xs">
                    <span className="border border-primary/40 bg-primary/10 px-2 py-0.5 font-semibold text-primary">
                      {t(`learning:exams.status.${exam.status}`)}
                    </span>
                    <span className="border border-rule px-2 py-0.5 text-muted-foreground">
                      {exam.labTitle} ({exam.profile})
                    </span>
                    <span className="text-muted-foreground">
                      {t('learning:exams.reservationSlots', {
                        reserved: exam.reservedSlots,
                        students: exam.studentCount,
                      })}
                    </span>
                    {isStaff && (exam.pendingTimeAdjustmentCount ?? 0) > 0 && (
                      <span className="border border-signal/50 bg-signal-soft/30 px-2 py-0.5 font-semibold text-signal">
                        {t('learning:exams.pendingAdjustmentsBadge', {
                          count: exam.pendingTimeAdjustmentCount ?? 0,
                        })}
                      </span>
                    )}
                  </div>

                  <h3 className="font-display text-base font-bold tracking-tight">{exam.title}</h3>
                  {exam.description && <p className="text-sm text-muted-foreground">{exam.description}</p>}

                  <div className="space-y-0.5 font-mono text-xs text-muted-foreground">
                    <div>
                      {t('learning:exams.windowRange', {
                        start: fmt.dateTime(exam.startTime),
                        end: fmt.dateTime(exam.endTime),
                      })}
                    </div>
                    <div>
                      {t('learning:exams.entryDeadline', { time: fmt.dateTime(exam.entryDeadline) })} ·{' '}
                      {t('learning:exams.waitingRoomOpens', {
                        time: fmt.dateTime(exam.waitingRoomOpensAt),
                      })}
                    </div>
                  </div>
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  {isStaff && exam.status !== 'CANCELLED' && (
                    <>
                      <Link
                        to={`/exams/${exam.id}/monitor`}
                        className="inline-flex items-center gap-1.5 border border-rule px-3 py-1.5 font-mono text-xs font-semibold hover:bg-muted"
                      >
                        <Monitor className="size-3.5" />
                        {t('learning:exams.openMonitor')}
                      </Link>
                      <Link
                        to={`/exams/${exam.id}/integrity`}
                        className="inline-flex items-center gap-1.5 border border-rule px-3 py-1.5 font-mono text-xs font-semibold hover:bg-muted"
                      >
                        <AlertTriangle className="size-3.5" />
                        {t('learning:exams.openIntegrity')}
                      </Link>
                    </>
                  )}

                  {!isStaff && exam.status === 'PUBLISHED' && (
                    <Link
                      to={`/exams/${exam.id}/result`}
                      className="inline-flex items-center gap-1.5 border border-primary bg-primary px-3 py-1.5 font-mono text-xs font-semibold text-primary-foreground hover:opacity-90"
                    >
                      <ExternalLink className="size-3.5" />
                      {t('learning:exams.openResult')}
                    </Link>
                  )}

                  {exam.status !== 'CANCELLED' && (
                    <Link
                      to={`/exams/${exam.id}/lobby`}
                      className="inline-flex items-center gap-1.5 border border-primary bg-primary px-3 py-1.5 font-mono text-xs font-semibold text-primary-foreground hover:opacity-90"
                    >
                      <ExternalLink className="size-3.5" />
                      {t('learning:exams.openLobby')}
                    </Link>
                  )}

                  {isStaff && exam.status === 'IN_PROGRESS' && (
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => void openAdjustmentsModal(exam)}
                    >
                      <Clock className="size-3.5" />
                      {t('learning:exams.timeAdjustments')}
                    </Button>
                  )}

                  {canManage && exam.status === 'SCHEDULED' && (
                    <Button variant="outline" size="sm" onClick={() => openEditModal(exam)}>
                      <Edit3 className="size-3.5" />
                      {t('learning:exams.edit')}
                    </Button>
                  )}

                  {canManage && (exam.status === 'SCHEDULED' || exam.status === 'WAITING_ROOM') && (
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => setConfirmCancelExam(exam)}
                    >
                      <Trash2 className="size-3.5" />
                      {t('learning:exams.cancelExam')}
                    </Button>
                  )}
                </div>
              </div>

              {canManage && exam.shortfallSlots > 0 && (
                <div className="flex flex-wrap items-center justify-between gap-3 border border-signal bg-signal-soft/20 px-3 py-2.5 text-xs">
                  <div className="flex items-center gap-2 font-mono text-signal">
                    <AlertTriangle className="size-4 shrink-0" />
                    <span>
                      {t('learning:exams.shortfallAlert', {
                        shortfall: exam.shortfallSlots,
                        reason: exam.shortfallReason ?? 'CAPACITY_UNAVAILABLE',
                      })}
                    </span>
                  </div>
                  <Button
                    variant="outline"
                    size="sm"
                    disabled={syncingId === exam.id}
                    onClick={() => void handleRetrySync(exam)}
                  >
                    <RefreshCw className="size-3.5" />
                    {t('learning:exams.retryReservationSync')}
                  </Button>
                </div>
              )}
            </Card>
          ))}
        </div>
      )}

      {showFormModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="max-h-[90vh] w-full max-w-xl overflow-y-auto border-rule bg-surface">
            <div className="flex items-center justify-between border-b border-rule pb-3">
              <CardTitle>
                {editingExam ? t('learning:exams.edit') : t('learning:exams.schedule')}
              </CardTitle>
              <button
                type="button"
                onClick={() => setShowFormModal(false)}
                className="text-muted-foreground hover:text-foreground"
              >
                <X className="size-5" />
              </button>
            </div>

            <form onSubmit={(e) => void handleSaveExam(e)} className="mt-4 space-y-4">
              {formProblem && <ProblemAlert problem={formProblem as ApiProblem} ns="learning" />}

              {formProblem?.code === 'CAPACITY_UNAVAILABLE' && formProblem.capacity && (
                <div className="space-y-2 border border-signal bg-signal-soft/20 p-3 text-xs font-mono">
                  <div className="font-bold text-signal">
                    {t('learning:exams.capacityShortageTitle')}
                  </div>
                  <div>
                    {t('learning:exams.capacityShortageDetail', {
                      required: formProblem.capacity.requiredSlots,
                      available: formProblem.capacity.availableSlots,
                      profile: formProblem.capacity.profile,
                    })}
                  </div>
                  {formProblem.suggestedWindows && formProblem.suggestedWindows.length > 0 && (
                    <div className="space-y-1.5 pt-1">
                      <div className="font-semibold">{t('learning:exams.suggestedWindowsTitle')}</div>
                      {formProblem.suggestedWindows.map((win) => (
                        <div
                          key={`${win.startsAt}-${win.endsAt}`}
                          className="flex flex-wrap items-center justify-between gap-2 border border-rule bg-surface px-2.5 py-1.5"
                        >
                          <span>
                            {fmt.dateTime(win.startsAt)} — {fmt.dateTime(win.endsAt)} ({win.availableSlots})
                          </span>
                          <Button
                            type="button"
                            variant="outline"
                            size="sm"
                            onClick={() => applySuggestedWindow(win)}
                          >
                            {t('learning:exams.useSuggestedWindow')}
                          </Button>
                        </div>
                      ))}
                    </div>
                  )}
                </div>
              )}

              {!editingExam && (
                <div className="space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.fieldLab')}
                  </label>
                  {labs.length > 0 ? (
                    <select
                      value={labId}
                      onChange={(e) => setLabId(e.target.value)}
                      required
                      className="w-full border border-rule bg-canvas px-3 py-2 text-sm"
                    >
                      {labs.map((l) => (
                        <option key={l.versionId} value={l.labId}>
                          {t('learning:exams.labOption', {
                            title: l.title,
                            version: l.version,
                            profile: l.profile,
                          })}
                        </option>
                      ))}
                    </select>
                  ) : (
                    <input
                      type="text"
                      value={labId}
                      onChange={(e) => setLabId(e.target.value)}
                      placeholder={t('learning:exams.placeholders.labUuid')}
                      required
                      className="w-full border border-rule bg-canvas px-3 py-2 font-mono text-sm"
                    />
                  )}
                </div>
              )}

              <div className="space-y-1">
                <label className="block font-mono text-xs text-muted-foreground">
                  {t('learning:exams.fieldTitle')}
                </label>
                <input
                  type="text"
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                  placeholder={t('learning:exams.placeholders.title')}
                  required
                  className="w-full border border-rule bg-canvas px-3 py-2 text-sm"
                />
              </div>

              <div className="space-y-1">
                <label className="block font-mono text-xs text-muted-foreground">
                  {t('learning:exams.fieldDescription')}
                </label>
                <textarea
                  rows={2}
                  value={description}
                  onChange={(e) => setDescription(e.target.value)}
                  placeholder={t('learning:exams.placeholders.description')}
                  className="w-full border border-rule bg-canvas px-3 py-2 text-sm"
                />
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div className="space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.fieldStartTime')}
                  </label>
                  <input
                    type="datetime-local"
                    value={startTimeInput}
                    onChange={(e) => setStartTimeInput(e.target.value)}
                    required
                    className="w-full border border-rule bg-canvas px-3 py-2 font-mono text-xs"
                  />
                </div>
                <div className="space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.fieldEndTime')}
                  </label>
                  <input
                    type="datetime-local"
                    value={endTimeInput}
                    onChange={(e) => setEndTimeInput(e.target.value)}
                    required
                    className="w-full border border-rule bg-canvas px-3 py-2 font-mono text-xs"
                  />
                </div>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div className="space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.fieldEntryDeadline')}
                  </label>
                  <input
                    type="datetime-local"
                    value={entryDeadlineInput}
                    onChange={(e) => setEntryDeadlineInput(e.target.value)}
                    required
                    className="w-full border border-rule bg-canvas px-3 py-2 font-mono text-xs"
                  />
                </div>
                <div className="space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.fieldRegradeDays')}
                  </label>
                  <input
                    type="number"
                    min={1}
                    max={30}
                    value={regradeWindowDays}
                    onChange={(e) => setRegradeWindowDays(Number(e.target.value))}
                    className="w-full border border-rule bg-canvas px-3 py-2 font-mono text-sm"
                  />
                </div>
              </div>

              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div className="space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.fieldFeedbackMode')}
                  </label>
                  <select
                    value={feedbackMode}
                    onChange={(e) => setFeedbackMode(e.target.value as ExamFeedbackMode)}
                    className="w-full border border-rule bg-canvas px-3 py-2 text-sm"
                  >
                    <option value="FULL">{t('learning:exams.feedbackFull')}</option>
                    <option value="RECORDED_ONLY">{t('learning:exams.feedbackRecorded')}</option>
                    <option value="DISABLED">{t('learning:exams.feedbackDisabled')}</option>
                  </select>
                </div>

                <label className="flex items-center gap-2 pt-6 font-mono text-xs">
                  <input
                    type="checkbox"
                    checked={hintsEnabled}
                    onChange={(e) => setHintsEnabled(e.target.checked)}
                  />
                  {t('learning:exams.fieldHintsEnabled')}
                </label>
              </div>

              <div className="flex justify-end gap-2 border-t border-rule pt-3">
                <Button type="button" variant="outline" onClick={() => setShowFormModal(false)}>
                  {t('learning:classes.cancel')}
                </Button>
                <Button type="submit" variant="primary" disabled={saving}>
                  {t('learning:classes.save')}
                </Button>
              </div>
            </form>
          </Card>
        </div>
      )}

      {confirmCancelExam && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="w-full max-w-md border-rule bg-surface space-y-4">
            <CardTitle className="border-b border-rule pb-3">
              {t('learning:exams.confirmCancelTitle')}
            </CardTitle>
            <p className="text-sm text-muted-foreground">
              {t('learning:exams.confirmCancelBody', { title: confirmCancelExam.title })}
            </p>
            <div className="flex justify-end gap-2 pt-2">
              <Button variant="outline" onClick={() => setConfirmCancelExam(null)}>
                {t('learning:classes.cancel')}
              </Button>
              <Button variant="danger" onClick={() => void handleConfirmCancel()}>
                {t('learning:exams.confirmCancelAction')}
              </Button>
            </div>
          </Card>
        </div>
      )}

      {adjustmentsExam && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="max-h-[90vh] w-full max-w-2xl overflow-y-auto border-rule bg-surface space-y-4">
            <div className="flex items-center justify-between border-b border-rule pb-3">
              <CardTitle>
                {t('learning:exams.timeAdjustments')} — {adjustmentsExam.title}
              </CardTitle>
              <button
                type="button"
                onClick={() => setAdjustmentsExam(null)}
                className="text-muted-foreground hover:text-foreground"
              >
                <X className="size-5" />
              </button>
            </div>

            {adjError && <ProblemAlert problem={adjError} ns="learning" />}

            <form onSubmit={(e) => void handleSubmitExtraTime(e)} className="space-y-3 border border-rule p-3">
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                <div className="sm:col-span-2 space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.extraTimeStudent')}
                  </label>
                  <select
                    value={adjStudentId}
                    onChange={(e) => setAdjStudentId(e.target.value)}
                    required
                    className="w-full border border-rule bg-canvas px-3 py-1.5 text-sm"
                  >
                    {linkedStudents.map((s) => (
                      <option key={s.userId} value={s.userId ?? ''}>
                        {s.studentIdNumber ? `${s.studentIdNumber} — ` : ''}{s.fullName}
                      </option>
                    ))}
                  </select>
                </div>
                <div className="space-y-1">
                  <label className="block font-mono text-xs text-muted-foreground">
                    {t('learning:exams.extraTimeMinutes')}
                  </label>
                  <input
                    type="number"
                    min={1}
                    max={adjustmentsExam.extraTimeMaxMinutes}
                    value={adjMinutes}
                    onChange={(e) => setAdjMinutes(Number(e.target.value))}
                    required
                    className="w-full border border-rule bg-canvas px-3 py-1.5 font-mono text-sm"
                  />
                </div>
              </div>
              <div className="space-y-1">
                <label className="block font-mono text-xs text-muted-foreground">
                  {t('learning:exams.extraTimeReason')}
                </label>
                <input
                  type="text"
                  value={adjReason}
                  onChange={(e) => setAdjReason(e.target.value)}
                  placeholder={t('learning:exams.placeholders.reason')}
                  required
                  className="w-full border border-rule bg-canvas px-3 py-1.5 text-sm"
                />
              </div>
              <div className="flex justify-end">
                <Button type="submit" variant="primary" size="sm" disabled={!adjStudentId}>
                  {canManage ? t('learning:exams.grantExtraTime') : t('learning:exams.proposeExtraTime')}
                </Button>
              </div>
            </form>

            {adjustments.length === 0 ? (
              <p className="py-4 text-center font-mono text-xs text-muted-foreground">
                {t('learning:exams.noTimeAdjustments')}
              </p>
            ) : (
              <div className="space-y-2">
                {adjustments.map((adj) => (
                  <div
                    key={adj.id}
                    className="flex flex-wrap items-center justify-between gap-2 border border-rule px-3 py-2 text-xs font-mono"
                  >
                    <div className="space-y-0.5">
                      <div className="font-semibold">
                        {adj.studentName ?? adj.userId} ·{' '}
                        {t('learning:exams.adjustmentMinutesBadge', { minutes: adj.minutes })} ·{' '}
                        {t(`learning:exams.adjustmentType.${adj.adjustmentType}`)} ·{' '}
                        {t(`learning:exams.adjustmentStatus.${adj.status}`)}
                      </div>
                      <div className="text-muted-foreground">{adj.reason}</div>
                    </div>
                    {canManage && adj.status === 'PENDING' && (
                      <div className="flex gap-2">
                        <Button
                          variant="primary"
                          size="sm"
                          onClick={() => void handleDecideAdjustment(adj.id, true)}
                        >
                          <Check className="size-3.5" />
                          {t('learning:exams.approveAdjustment')}
                        </Button>
                        <Button
                          variant="outline"
                          size="sm"
                          onClick={() => void handleDecideAdjustment(adj.id, false)}
                        >
                          {t('learning:exams.rejectAdjustment')}
                        </Button>
                      </div>
                    )}
                  </div>
                ))}
              </div>
            )}
          </Card>
        </div>
      )}
    </div>
  )
}
