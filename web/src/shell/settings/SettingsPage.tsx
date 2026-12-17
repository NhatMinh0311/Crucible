import { useQueries, useQuery, useQueryClient } from '@tanstack/react-query'
import { History, RotateCcw, X } from 'lucide-react'
import { useState } from 'react'
import { useTranslation } from 'react-i18next'
import { useFormat } from '../i18n/format'
import type { ApiProblem } from '../i18n/problem'
import { Button } from '../ui/button'
import { Card, CardTitle } from '../ui/card'
import { cn } from '../ui/cn'
import { ProblemAlert } from '../ui/problem-alert'
import { useDialog } from '../ui/use-dialog'
import { GROUPS, inGroup, parseValue, pendingChanges, unitKey, validateValue, type Group, type GroupId } from './model'
import { listSettingChanges, listSettings, updateSetting, type Setting, type SettingsModule } from './settingsApi'

const MODULES: SettingsModule[] = ['runtime', 'content', 'learning']

/** SCR-42 Tham số hệ thống (spec 016, CR-DOC-11 mục 7.6, UC22). */
export function SettingsPage() {
  const { t } = useTranslation('shell')
  const qc = useQueryClient()
  const [tab, setTab] = useState<GroupId>('sessions')
  const [drafts, setDrafts] = useState<Record<string, string>>({})
  const [errors, setErrors] = useState<Record<string, ApiProblem>>({})
  const [confirming, setConfirming] = useState(false)
  const [saving, setSaving] = useState(false)
  const [historyOf, setHistoryOf] = useState<{ module: SettingsModule; setting: Setting } | null>(null)

  const queries = useQueries({
    queries: MODULES.map((m) => ({ queryKey: ['settings', m], queryFn: () => listSettings(m), retry: false })),
  })
  const byModule = Object.fromEntries(MODULES.map((m, i) => [m, queries[i]!])) as Record<SettingsModule, (typeof queries)[number]>
  const all: { module: SettingsModule; setting: Setting }[] = MODULES.flatMap((m) => (byModule[m].data ?? []).map((s) => ({ module: m, setting: s })))
  const changes = pendingChanges(all.map((x) => x.setting), drafts)
  const invalid = all.some((x) => drafts[x.setting.key] !== undefined && validateValue(x.setting, drafts[x.setting.key]!) !== null)
  const group = GROUPS.find((g) => g.id === tab)!

  const save = async () => {
    setSaving(true)
    const failed: Record<string, ApiProblem> = {}
    const saved = new Set<string>()
    for (const c of changes) {
      const owner = all.find((x) => x.setting.key === c.setting.key)!.module
      try {
        await updateSetting(owner, c.setting.key, c.value)
        saved.add(c.setting.key)
      } catch (e) {
        failed[c.setting.key] = e as ApiProblem
        // Mất kết nối: dừng gửi; thay đổi chưa gửi giữ nguyên để lưu lại (review PR #98).
        if (!(e as ApiProblem).status) break
      }
    }
    setErrors(failed)
    setDrafts((d) => Object.fromEntries(Object.entries(d).filter(([k]) => !saved.has(k))))
    setSaving(false)
    setConfirming(false)
    await qc.invalidateQueries({ queryKey: ['settings'] })
  }

  return (
    <div className="space-y-6">
      <div className="border-b border-rule pb-4">
        <h1 className="font-display text-2xl font-bold tracking-tight">{t('settings.title')}</h1>
        <p className="mt-1 text-sm text-muted-foreground">{t('settings.subtitle')}</p>
      </div>
      <div role="tablist" aria-label={t('settings.title')} className="flex flex-wrap border-b border-rule">
        {GROUPS.map((g, i) => (
          <button
            key={g.id}
            id={`settings-tab-${g.id}`}
            type="button"
            role="tab"
            aria-selected={tab === g.id}
            aria-controls={tab === g.id ? 'settings-panel' : undefined}
            tabIndex={tab === g.id ? 0 : -1}
            onClick={() => setTab(g.id)}
            onKeyDown={(e) => {
              const next = { ArrowRight: i + 1, ArrowLeft: i - 1, Home: 0, End: GROUPS.length - 1 }[e.key]
              if (next === undefined) return
              e.preventDefault()
              const target = GROUPS[(next + GROUPS.length) % GROUPS.length]!
              setTab(target.id)
              document.getElementById(`settings-tab-${target.id}`)?.focus()
            }}
            className={cn('label-mono -mb-px border border-transparent px-4 py-2.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring', tab === g.id ? 'border-rule border-b-surface bg-surface text-primary' : 'text-muted-foreground hover:text-foreground')}
          >
            {t(`settings.groups.${g.id}`)}
          </button>
        ))}
      </div>
      <div role="tabpanel" id="settings-panel" aria-labelledby={`settings-tab-${tab}`} className="space-y-3">
        <GroupPanel
          group={group}
          query={byModule[group.module]}
          drafts={drafts}
          errors={errors}
          onDraft={(key, v) => {
            setDrafts((d) => {
              const next = { ...d }
              if (v === undefined) delete next[key]
              else next[key] = v
              return next
            })
            // Sửa lại ô thì bỏ lỗi của lần lưu trước.
            setErrors((e) => {
              const next = { ...e }
              delete next[key]
              return next
            })
          }}
          onHistory={(setting) => setHistoryOf({ module: group.module, setting })}
        />
      </div>
      <div className="flex items-center justify-end gap-2 border-t border-rule pt-4">
        {invalid && <span className="mr-auto text-sm text-danger">{t('settings.fixInvalid')}</span>}
        <Button variant="outline" disabled={Object.keys(drafts).length === 0 || saving} onClick={() => { setDrafts({}); setErrors({}) }}>
          {t('settings.discard')}
        </Button>
        <Button disabled={changes.length === 0 || invalid || saving} onClick={() => setConfirming(true)}>
          {t('settings.save', { count: changes.length })}
        </Button>
      </div>
      {confirming && <ConfirmDialog changes={changes} saving={saving} onConfirm={() => void save()} onClose={() => !saving && setConfirming(false)} />}
      {historyOf && <HistoryDialog module={historyOf.module} setting={historyOf.setting} onClose={() => setHistoryOf(null)} />}
    </div>
  )
}

function GroupPanel({ group, query, drafts, errors, onDraft, onHistory }: {
  group: Group
  query: { data?: Setting[]; error: unknown; isPending: boolean; isError: boolean; refetch: () => unknown }
  drafts: Record<string, string>
  errors: Record<string, ApiProblem>
  onDraft: (key: string, value: string | undefined) => void
  onHistory: (s: Setting) => void
}) {
  const { t } = useTranslation('shell')
  const fmt = useFormat()
  const effect = <p className="border border-rule bg-accent px-3 py-2 text-sm">{t(`settings.effect.${group.id}`)}</p>
  if (query.isPending) return <p className="label-mono text-muted-foreground">{t('settings.loading')}</p>
  if (query.isError) {
    const problem = query.error as ApiProblem
    // Spec 016 FR-008: module chưa cung cấp API tham số thì chỉ báo, không coi là lỗi. Module chưa hiện thực trả 501
    // hoặc 404 (chưa có route), tùy khung của dịch vụ.
    if (problem.status === 501 || problem.status === 404)
      return (
        <>
          {effect}
          <Card data-testid="module-unavailable" className="text-sm text-muted-foreground">
            {t('settings.unavailable', { module: t(`settings.modules.${group.module}`) })}
          </Card>
        </>
      )
    return (
      <div className="space-y-2">
        <ProblemAlert problem={problem} ns={group.module} />
        <Button size="sm" variant="outline" onClick={() => void query.refetch()}>{t('settings.retry')}</Button>
      </div>
    )
  }
  const items = (query.data ?? []).filter((s) => inGroup(group, s))
  return (
    <>
      {effect}
      <div className="overflow-x-auto border border-rule">
        <table className="w-full text-sm">
          <thead className="bg-muted">
            <tr className="label-mono text-left text-muted-foreground">
              <th className="px-3 py-2 font-medium">{t('settings.columns.name')}</th>
              <th className="px-3 py-2 font-medium">{t('settings.columns.value')}</th>
              <th className="px-3 py-2 text-right font-medium">{t('settings.columns.default')}</th>
              <th className="px-3 py-2 text-right font-medium">{t('settings.columns.range')}</th>
              <th className="px-3 py-2 font-medium">{t('settings.columns.lastChange')}</th>
              <th className="px-3 py-2" />
            </tr>
          </thead>
          <tbody>
            {items.map((s) => {
              const draft = drafts[s.key]
              // RATIO hiển thị theo ngôn ngữ (0,8 ở tiếng Việt); số nguyên giữ dạng chữ số để sửa không vướng dấu nghìn.
              const shown = draft ?? (s.unit === 'RATIO' ? fmt.number(s.value) : String(s.value))
              const err = draft !== undefined ? validateValue(s, draft) : null
              const current = draft !== undefined && err === null ? parseValue(draft) : s.value
              const unit = t(`settings.unit.${unitKey(s)}`)
              const inputId = `setting-${s.key}`
              return (
                <tr key={s.key} className="border-t border-rule/60 align-top" data-testid={inputId}>
                  <td className="px-3 py-2">
                    <label htmlFor={inputId} className="font-medium">{t(`settings.keys.${s.key}`, { defaultValue: s.description })}</label>
                    <div className="font-mono text-xs text-muted-foreground">{s.key}</div>
                  </td>
                  <td className="px-3 py-2">
                    <span className="flex items-center gap-2">
                      <input
                        id={inputId}
                        inputMode={s.unit === 'RATIO' ? 'decimal' : 'numeric'}
                        className={cn('h-8 w-24 border bg-surface px-2 text-right font-mono focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring', err ? 'border-danger' : 'border-rule')}
                        value={shown}
                        aria-invalid={err !== null}
                        aria-describedby={err ? `${inputId}-error` : undefined}
                        onChange={(e) => onDraft(s.key, e.target.value)}
                      />
                      <span className="text-xs text-muted-foreground">{unit}</span>
                      {current !== s.defaultValue && (
                        <span className="label-mono bg-signal-soft px-1.5 text-signal">{t('settings.changedFromDefault')}</span>
                      )}
                    </span>
                    {err && <p id={`${inputId}-error`} className="mt-1 text-xs text-danger">{t(`settings.errors.${err}`, { min: fmt.number(s.minimum), max: fmt.number(s.maximum) })}</p>}
                    {errors[s.key] && <ProblemAlert className="mt-1" problem={errors[s.key]} ns={group.module} />}
                  </td>
                  <td className="px-3 py-2 text-right font-mono">{fmt.number(s.defaultValue)}</td>
                  <td className="px-3 py-2 text-right font-mono">{fmt.number(s.minimum)}–{fmt.number(s.maximum)}</td>
                  <td className="px-3 py-2 font-mono text-xs">
                    {s.updatedAt ? <>{s.updatedBy?.slice(0, 8)}, {fmt.dateTime(s.updatedAt)}</> : '—'}
                  </td>
                  <td className="whitespace-nowrap px-3 py-2 text-right">
                    {draft !== undefined && (
                      <Button size="sm" variant="ghost" title={t('settings.undo')} onClick={() => onDraft(s.key, undefined)}>
                        <RotateCcw className="size-4" aria-hidden />
                        <span className="sr-only">{t('settings.undo')}</span>
                      </Button>
                    )}
                    <Button size="sm" variant="ghost" title={t('settings.history')} onClick={() => onHistory(s)}>
                      <History className="size-4" aria-hidden />
                      <span className="sr-only">{t('settings.history')}</span>
                    </Button>
                  </td>
                </tr>
              )
            })}
          </tbody>
        </table>
      </div>
    </>
  )
}

function ConfirmDialog({ changes, saving, onConfirm, onClose }: {
  changes: { setting: Setting; value: number }[]
  saving: boolean
  onConfirm: () => void
  onClose: () => void
}) {
  const { t } = useTranslation('shell')
  const fmt = useFormat()
  const ref = useDialog<HTMLDivElement>(onClose)
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4" role="dialog" aria-modal="true" aria-labelledby="settings-confirm-title">
      <div ref={ref} tabIndex={-1} className="w-full max-w-lg outline-none">
        <Card className="space-y-4">
          <CardTitle id="settings-confirm-title">{t('settings.confirmTitle')}</CardTitle>
          <table className="w-full text-sm">
            <thead>
              <tr className="label-mono text-left text-muted-foreground">
                <th className="font-medium">{t('settings.columns.name')}</th>
                <th className="text-right font-medium">{t('settings.columns.old')}</th>
                <th className="text-right font-medium">{t('settings.columns.new')}</th>
              </tr>
            </thead>
            <tbody>
              {changes.map((c) => (
                <tr key={c.setting.key} data-testid={`confirm-${c.setting.key}`}>
                  <td>{t(`settings.keys.${c.setting.key}`, { defaultValue: c.setting.description })}</td>
                  <td className="text-right font-mono">{fmt.number(c.setting.value)}</td>
                  <td className="text-right font-mono font-semibold">{fmt.number(c.value)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <div className="flex justify-end gap-2">
            <Button variant="outline" onClick={onClose} disabled={saving}>{t('settings.cancel')}</Button>
            <Button onClick={onConfirm} disabled={saving}>{t('settings.confirm')}</Button>
          </div>
        </Card>
      </div>
    </div>
  )
}

const HISTORY_PAGE = 10

function HistoryDialog({ module, setting, onClose }: { module: SettingsModule; setting: Setting; onClose: () => void }) {
  const { t } = useTranslation('shell')
  const fmt = useFormat()
  const ref = useDialog<HTMLDivElement>(onClose)
  const [page, setPage] = useState(0)
  const q = useQuery({
    queryKey: ['settings', module, 'history', setting.key, page],
    queryFn: () => listSettingChanges(module, setting.key, page, HISTORY_PAGE),
    retry: false,
  })
  const items = q.data ?? []
  // Trang đủ HISTORY_PAGE dòng có thể là trang cuối: xem trước trang sau để bật nút.
  const next = useQuery({
    queryKey: ['settings', module, 'history', setting.key, page + 1],
    queryFn: () => listSettingChanges(module, setting.key, page + 1, HISTORY_PAGE),
    enabled: items.length === HISTORY_PAGE,
    retry: false,
  })
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4" role="dialog" aria-modal="true" aria-labelledby="settings-history-title">
      <div ref={ref} tabIndex={-1} className="w-full max-w-lg outline-none">
        <Card className="space-y-3">
          <div className="flex items-center justify-between">
            <CardTitle id="settings-history-title">{t('settings.historyTitle', { name: t(`settings.keys.${setting.key}`, { defaultValue: setting.key }) })}</CardTitle>
            <Button size="sm" variant="ghost" onClick={onClose} aria-label={t('settings.close')}>
              <X className="size-4" aria-hidden />
            </Button>
          </div>
          {q.isError && <ProblemAlert problem={q.error as ApiProblem} ns={module} />}
          <table className="w-full text-sm">
            <thead>
              <tr className="label-mono text-left text-muted-foreground">
                <th className="font-medium">{t('settings.columns.changedAt')}</th>
                <th className="font-medium">{t('settings.columns.changedBy')}</th>
                <th className="text-right font-medium">{t('settings.columns.old')}</th>
                <th className="text-right font-medium">{t('settings.columns.new')}</th>
              </tr>
            </thead>
            <tbody>
              {items.length === 0 && (
                !q.isError && (
                  <tr><td colSpan={4} className="py-4 text-center text-muted-foreground">{q.isPending ? t('settings.loading') : t('settings.noHistory')}</td></tr>
                )
              )}
              {items.map((c) => (
                <tr key={`${c.changedAt}-${c.newValue}`} className="border-t border-rule/60">
                  <td className="py-1 font-mono">{fmt.dateTime(c.changedAt)}</td>
                  <td className="py-1 font-mono" title={c.changedBy}>{c.changedBy.slice(0, 8)}</td>
                  <td className="py-1 text-right font-mono">{fmt.number(c.oldValue)}</td>
                  <td className="py-1 text-right font-mono">{fmt.number(c.newValue)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <div className="flex justify-end gap-2">
            <Button size="sm" variant="outline" disabled={page === 0} onClick={() => setPage((p) => p - 1)}>{t('settings.prev')}</Button>
            <Button size="sm" variant="outline" disabled={(next.data ?? []).length === 0} onClick={() => setPage((p) => p + 1)}>{t('settings.next')}</Button>
          </div>
        </Card>
      </div>
    </div>
  )
}
