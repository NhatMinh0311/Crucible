import { useState, useEffect } from 'react'
import { useTranslation } from 'react-i18next'
import { Lock, Unlock, CheckCircle, Play, Plus, Trash2, Settings, ArrowUp, ArrowDown } from 'lucide-react'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  fetchClassLearningPath,
  saveClassLearningPath,
  startLearningPathAttempt,
  fetchAvailableLabs,
  type LearningPathResponse,
  type SaveLearningPathItemInput,
  type PublishedLabSummary,
  type LearningAttemptResponse,
} from '../api/learningPathApi'

interface Props {
  classId: string
  canManage: boolean
  canViewProgress?: boolean
  canStartAttempt?: boolean
}

export function LearningPathTab({
  classId,
  canManage,
  canViewProgress = canManage,
  canStartAttempt = !canViewProgress,
}: Props) {
  const { t } = useTranslation(['learning', 'shell'])
  const [pathData, setPathData] = useState<LearningPathResponse | null>(null)
  const [availableLabs, setAvailableLabs] = useState<PublishedLabSummary[]>([])
  const [loading, setLoading] = useState(true)
  const [loadError, setLoadError] = useState<ApiProblem | null>(null)
  const [startingItemId, setStartingItemId] = useState<string | null>(null)
  const [showEditModal, setShowEditModal] = useState(false)
  const [editTitle, setEditTitle] = useState('')
  const [editDescription, setEditDescription] = useState('')
  const [editItems, setEditItems] = useState<SaveLearningPathItemInput[]>([])
  const [errorProblem, setErrorProblem] = useState<ApiProblem | null>(null)
  const [startedAttempt, setStartedAttempt] = useState<LearningAttemptResponse | null>(null)

  const loadRoadmap = async () => {
    try {
      setLoading(true)
      setLoadError(null)
      const data = await fetchClassLearningPath(classId)
      setPathData(data)
    } catch (err: unknown) {
      setLoadError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void loadRoadmap()
  }, [classId])

  const openConfigureModal = async () => {
    setErrorProblem(null)
    setEditTitle(pathData?.title ?? '')
    setEditDescription(pathData?.description ?? '')
    setEditItems(
      pathData?.items.map((i) => ({
        labId: i.labId,
        minScore: i.minScore,
      })) ?? []
    )
    setShowEditModal(true)
    try {
      const labs = await fetchAvailableLabs()
      setAvailableLabs(labs)
    } catch {
      setAvailableLabs([])
    }
  }

  const handleAddDraftStep = () => {
    const usedIds = new Set(editItems.map((it) => it.labId))
    const unusedLab = availableLabs.find((lab) => !usedIds.has(lab.labId))
    const defaultLabId = unusedLab?.labId ?? availableLabs[0]?.labId ?? ''
    setEditItems((prev) => [...prev, { labId: defaultLabId, minScore: 70 }])
  }

  const handleRemoveDraftStep = (index: number) => {
    setEditItems((prev) => prev.filter((_, idx) => idx !== index))
  }

  const handleMoveDraftStep = (index: number, direction: -1 | 1) => {
    const target = index + direction
    setEditItems((prev) => {
      if (target < 0 || target >= prev.length) return prev
      const current = prev[index]
      const other = prev[target]
      if (!current || !other) return prev
      const next = [...prev]
      next[index] = other
      next[target] = current
      return next
    })
  }

  const handleSavePath = async (e: React.FormEvent) => {
    e.preventDefault()
    setErrorProblem(null)
    try {
      const saved = await saveClassLearningPath(classId, {
        title: editTitle,
        description: editDescription || undefined,
        items: editItems,
      })
      setPathData(saved)
      setShowEditModal(false)
    } catch (err: unknown) {
      setErrorProblem(typeof err === 'object' && err ? (err as ApiProblem) : {})
    }
  }

  const handleStartAttempt = async (itemId: string) => {
    setErrorProblem(null)
    setStartedAttempt(null)
    setStartingItemId(itemId)
    const idempotencyKey =
      typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
        ? crypto.randomUUID()
        : undefined
    try {
      const attempt = await startLearningPathAttempt(itemId, idempotencyKey)
      setStartedAttempt(attempt)
      await loadRoadmap()
    } catch (err: unknown) {
      setErrorProblem(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setStartingItemId(null)
    }
  }

  if (loading && !pathData) {
    return <div className="py-12 text-center font-mono text-sm text-muted-foreground">{t('learning:common.loading')}</div>
  }

  if (loadError && !pathData) {
    return (
      <div className="space-y-4">
        <ProblemAlert problem={loadError} ns="learning" />
      </div>
    )
  }

  const items = pathData?.items ?? []

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <div>
          <h2 className="font-display text-lg font-semibold tracking-tight">
            {pathData?.title || t('learning:roadmap.title')}
          </h2>
          {pathData?.description && (
            <p className="text-xs font-mono text-muted-foreground mt-0.5">{pathData.description}</p>
          )}
        </div>
        {canManage && (
          <Button variant="outline" size="sm" onClick={() => void openConfigureModal()}>
            <Settings className="size-4" />
            {t('learning:roadmap.editPath')}
          </Button>
        )}
      </div>

      {loadError && <ProblemAlert problem={loadError} ns="learning" />}

      {startedAttempt && (
        <div className="border border-success bg-surface px-4 py-3 text-sm font-mono text-success flex items-center gap-2">
          <CheckCircle className="size-4 shrink-0" />
          <span>
            {t('learning:roadmap.attemptStarted', {
              number: startedAttempt.attemptNumber,
              attemptId: startedAttempt.attemptId,
            })}
          </span>
        </div>
      )}

      {errorProblem && !showEditModal && <ProblemAlert problem={errorProblem} ns="learning" />}

      {items.length === 0 ? (
        <Card className="text-center py-12">
          <p className="text-sm font-mono text-muted-foreground">{t('learning:classes.roadmapPlaceholder')}</p>
        </Card>
      ) : (
        <div className="space-y-3">
          {items.map((item) => (
            <Card key={item.id} className="flex flex-col md:flex-row md:items-center justify-between gap-4">
              <div className="space-y-1.5">
                <div className="flex items-center gap-2.5 text-xs font-mono">
                  <span className="px-2 py-0.5 border border-rule font-bold text-primary">
                    {t('learning:roadmap.stepOrder', { order: item.itemOrder })}
                  </span>
                  <span className="text-muted-foreground">{item.labSlug}</span>
                  {canStartAttempt &&
                    (item.completed ? (
                      <span className="inline-flex items-center gap-1 text-success font-bold">
                        <CheckCircle className="size-3.5" />
                        {t('learning:roadmap.completed')}
                      </span>
                    ) : item.unlocked ? (
                      <span className="inline-flex items-center gap-1 text-primary font-semibold">
                        <Unlock className="size-3.5" />
                        {t('learning:roadmap.unlocked')}
                      </span>
                    ) : (
                      <span className="inline-flex items-center gap-1 text-muted-foreground">
                        <Lock className="size-3.5" />
                        {t('learning:roadmap.locked')}
                      </span>
                    ))}
                </div>

                <CardTitle className="text-base">{item.labTitle}</CardTitle>

                <div className="flex flex-wrap items-center gap-4 text-xs font-mono text-muted-foreground">
                  {canStartAttempt && (
                    <>
                      <span>
                        {item.bestScore !== undefined && item.bestScore !== null
                          ? t('learning:roadmap.bestScore', { score: item.bestScore, maxScore: item.maxScore })
                          : t('learning:roadmap.noScore')}
                      </span>
                      <span>{t('learning:roadmap.attempts', { count: item.attemptCount })}</span>
                    </>
                  )}
                  <span>
                    {t('learning:roadmap.minScore')}: {item.minScore}
                  </span>
                  {canViewProgress &&
                    item.completedStudentCount !== undefined &&
                    item.totalStudentCount !== undefined && (
                      <span className="text-primary font-semibold">
                        {t('learning:roadmap.classProgress', {
                          completed: item.completedStudentCount,
                          total: item.totalStudentCount,
                        })}
                      </span>
                    )}
                </div>
              </div>

              {canStartAttempt && (
                <div className="flex items-center gap-2 shrink-0">
                  <Button
                    variant={item.unlocked ? 'primary' : 'outline'}
                    size="sm"
                    disabled={!item.unlocked || startingItemId === item.id}
                    onClick={() => void handleStartAttempt(item.id)}
                  >
                    <Play className="size-4" />
                    {item.activeAttemptId ? t('learning:roadmap.continueAttempt') : t('learning:roadmap.startAttempt')}
                  </Button>
                </div>
              )}
            </Card>
          ))}
        </div>
      )}

      {showEditModal && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
          <Card className="w-full max-w-2xl bg-surface border-rule max-h-[90vh] overflow-y-auto">
            <CardTitle className="border-b border-rule pb-3">{t('learning:roadmap.editPath')}</CardTitle>
            <form onSubmit={handleSavePath} className="mt-4 space-y-4">
              {errorProblem && <ProblemAlert problem={errorProblem} ns="learning" />}
              <div>
                <label className="block text-xs font-mono mb-1">{t('learning:roadmap.pathTitle')}</label>
                <input
                  required
                  maxLength={255}
                  value={editTitle}
                  onChange={(e) => setEditTitle(e.target.value)}
                  placeholder={t('learning:roadmap.placeholders.title')}
                  className="w-full h-10 px-3 border border-rule bg-background text-sm focus:border-primary focus:outline-none"
                />
              </div>
              <div>
                <label className="block text-xs font-mono mb-1">{t('learning:roadmap.pathDescription')}</label>
                <input
                  maxLength={2000}
                  value={editDescription}
                  onChange={(e) => setEditDescription(e.target.value)}
                  placeholder={t('learning:roadmap.placeholders.description')}
                  className="w-full h-10 px-3 border border-rule bg-background text-sm focus:border-primary focus:outline-none"
                />
              </div>

              <div className="space-y-3">
                <div className="flex items-center justify-between">
                  <span className="text-xs font-mono font-bold">{t('learning:roadmap.title')}</span>
                  <Button type="button" variant="outline" size="sm" onClick={handleAddDraftStep}>
                    <Plus className="size-3.5" />
                    {t('learning:roadmap.addStep')}
                  </Button>
                </div>

                {editItems.map((draft, idx) => {
                  const labKnown = availableLabs.some((lab) => lab.labId === draft.labId)
                  return (
                    <div key={idx} className="grid grid-cols-[1fr_8rem_auto] gap-2 items-end border border-rule p-3">
                      <div>
                        <label className="block text-xs font-mono mb-1">
                          {t('learning:roadmap.stepOrder', { order: idx + 1 })} — {t('learning:roadmap.labId')}
                        </label>
                        {availableLabs.length > 0 ? (
                          <select
                            value={draft.labId}
                            onChange={(e) => {
                              const val = e.target.value
                              setEditItems((prev) => prev.map((it, i) => (i === idx ? { ...it, labId: val } : it)))
                            }}
                            className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                          >
                            {!labKnown && draft.labId && (
                              <option value={draft.labId}>{draft.labId}</option>
                            )}
                            {availableLabs.map((lab) => (
                              <option key={lab.labId} value={lab.labId}>
                                {lab.title} ({lab.slug})
                              </option>
                            ))}
                          </select>
                        ) : (
                          <input
                            required
                            value={draft.labId}
                            onChange={(e) => {
                              const val = e.target.value
                              setEditItems((prev) => prev.map((it, i) => (i === idx ? { ...it, labId: val } : it)))
                            }}
                            placeholder={t('learning:roadmap.placeholders.labUuid')}
                            className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                          />
                        )}
                      </div>
                      <div>
                        <label className="block text-xs font-mono mb-1">{t('learning:roadmap.minScore')}</label>
                        <input
                          type="number"
                          min={0}
                          max={10000}
                          required
                          value={draft.minScore}
                          onChange={(e) => {
                            const val = Number(e.target.value)
                            setEditItems((prev) => prev.map((it, i) => (i === idx ? { ...it, minScore: val } : it)))
                          }}
                          className="w-full h-10 px-3 border border-rule bg-background text-xs font-mono focus:border-primary focus:outline-none"
                        />
                      </div>
                      <div className="flex items-center gap-1">
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          disabled={idx === 0}
                          aria-label={t('learning:roadmap.moveUp')}
                          onClick={() => handleMoveDraftStep(idx, -1)}
                        >
                          <ArrowUp className="size-3.5" />
                        </Button>
                        <Button
                          type="button"
                          variant="outline"
                          size="sm"
                          disabled={idx === editItems.length - 1}
                          aria-label={t('learning:roadmap.moveDown')}
                          onClick={() => handleMoveDraftStep(idx, 1)}
                        >
                          <ArrowDown className="size-3.5" />
                        </Button>
                        <Button type="button" variant="outline" size="sm" onClick={() => handleRemoveDraftStep(idx)}>
                          <Trash2 className="size-3.5" />
                          {t('learning:roadmap.removeStep')}
                        </Button>
                      </div>
                    </div>
                  )
                })}
              </div>

              <div className="flex justify-end gap-2 pt-2 border-t border-rule">
                <Button type="button" variant="outline" onClick={() => setShowEditModal(false)}>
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
    </div>
  )
}
