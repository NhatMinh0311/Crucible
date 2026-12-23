import { useCallback, useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Link } from 'react-router'
import { Bell, Check, CheckCheck, ExternalLink } from 'lucide-react'
import { useFormat } from '@/shell/i18n/format'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  fetchNotifications,
  markAllNotificationsRead,
  markNotificationRead,
  type NotificationItem,
} from '../api/notificationApi'

export function NotificationsPage() {
  const { t, i18n } = useTranslation(['learning', 'shell'])
  const fmt = useFormat()

  const [items, setItems] = useState<NotificationItem[]>([])
  const [unreadCount, setUnreadCount] = useState(0)
  const [unreadOnly, setUnreadOnly] = useState(false)
  const [loading, setLoading] = useState(true)
  const [busyId, setBusyId] = useState<string | null>(null)
  const [markingAll, setMarkingAll] = useState(false)
  const [loadError, setLoadError] = useState<ApiProblem | null>(null)
  const [actionError, setActionError] = useState<ApiProblem | null>(null)
  const [notice, setNotice] = useState<string | null>(null)

  const loadNotifications = useCallback(async (onlyUnread: boolean) => {
    try {
      setLoading(true)
      setLoadError(null)
      const data = await fetchNotifications({ unreadOnly: onlyUnread, page: 0, size: 50 })
      setItems(data.items)
      setUnreadCount(data.unreadCount)
    } catch (err: unknown) {
      setLoadError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void loadNotifications(unreadOnly)
  }, [loadNotifications, unreadOnly])

  const resolveText = (key: string, params: Record<string, string>, fallback: string): string => {
    const fullKey = `learning:${key}`
    if (i18n.exists(fullKey)) {
      return String(t(fullKey as never, params as never))
    }
    return fallback
  }

  const handleMarkRead = async (item: NotificationItem) => {
    if (item.isRead) return
    setActionError(null)
    setNotice(null)
    setBusyId(item.id)
    try {
      const updated = await markNotificationRead(item.id)
      setItems((prev) =>
        unreadOnly
          ? prev.filter((n) => n.id !== updated.id)
          : prev.map((n) => (n.id === updated.id ? updated : n)),
      )
      setUnreadCount((prev) => Math.max(0, prev - 1))
    } catch (err: unknown) {
      setActionError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setBusyId(null)
    }
  }

  const handleMarkAllRead = async () => {
    if (unreadCount === 0) return
    setActionError(null)
    setNotice(null)
    setMarkingAll(true)
    try {
      const res = await markAllNotificationsRead()
      setUnreadCount(0)
      setItems((prev) => (unreadOnly ? [] : prev.map((n) => ({ ...n, isRead: true }))))
      setNotice(t('learning:notifications.markedAllSuccess', { count: res.updatedCount }))
    } catch (err: unknown) {
      setActionError(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setMarkingAll(false)
    }
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-start justify-between gap-4 border-b border-rule pb-4">
        <div className="space-y-1">
          <div className="flex items-center gap-2">
            <span className="border border-rule bg-surface px-1.5 py-0.5 font-mono text-xs text-muted-foreground">
              {t('learning:notifications.screenCode')}
            </span>
            {unreadCount > 0 && (
              <span className="border border-primary/40 bg-primary/10 px-2 py-0.5 font-mono text-xs font-semibold text-primary">
                {t('learning:notifications.unreadBadge', { count: unreadCount })}
              </span>
            )}
          </div>
          <h1 className="font-display text-2xl font-bold tracking-tight">
            {t('learning:notifications.title')}
          </h1>
          <p className="text-sm text-muted-foreground">{t('learning:notifications.subtitle')}</p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <div className="inline-flex border border-rule bg-surface">
            <button
              type="button"
              onClick={() => setUnreadOnly(false)}
              className={`px-3 py-1.5 text-xs font-mono transition-colors ${
                !unreadOnly
                  ? 'bg-primary text-primary-foreground font-semibold'
                  : 'text-muted-foreground hover:text-foreground'
              }`}
            >
              {t('learning:notifications.filterAll')}
            </button>
            <button
              type="button"
              onClick={() => setUnreadOnly(true)}
              className={`border-l border-rule px-3 py-1.5 text-xs font-mono transition-colors ${
                unreadOnly
                  ? 'bg-primary text-primary-foreground font-semibold'
                  : 'text-muted-foreground hover:text-foreground'
              }`}
            >
              {t('learning:notifications.filterUnread')}
            </button>
          </div>

          <Button
            variant="outline"
            disabled={unreadCount === 0 || markingAll}
            onClick={() => void handleMarkAllRead()}
          >
            <CheckCheck className="size-4" />
            {t('learning:notifications.markAllRead')}
          </Button>
        </div>
      </div>

      {loadError && <ProblemAlert problem={loadError} ns="learning" />}
      {actionError && <ProblemAlert problem={actionError} ns="learning" />}
      {notice && (
        <div className="border border-success/40 bg-success/10 px-4 py-3 text-sm text-success">
          {notice}
        </div>
      )}

      {loading ? (
        <div className="py-12 text-center font-mono text-sm text-muted-foreground">
          {t('learning:common.loading')}
        </div>
      ) : !loadError && items.length === 0 ? (
        <Card className="py-12 text-center">
          <Bell className="mx-auto mb-3 size-10 text-muted-foreground" />
          <p className="text-sm text-muted-foreground">
            {unreadOnly ? t('learning:notifications.emptyUnread') : t('learning:notifications.empty')}
          </p>
        </Card>
      ) : (
        <div className="space-y-3">
          {items.map((item) => {
            const titleText = resolveText(item.titleKey, item.params ?? {}, item.title)
            const bodyText = resolveText(item.bodyKey, item.params ?? {}, item.body)
            return (
              <Card
                key={item.id}
                className={`border-l-4 ${
                  item.isRead ? 'border-l-rule bg-surface/60' : 'border-l-primary bg-surface'
                }`}
              >
                <div className="flex flex-wrap items-start justify-between gap-4">
                  <div className="min-w-0 flex-1 space-y-1.5">
                    <div className="flex flex-wrap items-center gap-2 font-mono text-xs">
                      <span
                        className={`border px-1.5 py-0.5 ${
                          item.isRead
                            ? 'border-rule text-muted-foreground'
                            : 'border-primary/40 bg-primary/10 font-semibold text-primary'
                        }`}
                      >
                        {item.isRead
                          ? t('learning:notifications.readStatus')
                          : t('learning:notifications.unreadStatus')}
                      </span>
                      <span className="text-muted-foreground">{fmt.dateTime(item.createdAt)}</span>
                    </div>

                    <h2 className="font-display text-base font-semibold tracking-tight">
                      {titleText}
                    </h2>
                    <p className="text-sm text-muted-foreground">{bodyText}</p>
                  </div>

                  <div className="flex shrink-0 flex-wrap items-center gap-2">
                    {item.linkPath && (
                      <Link
                        to={item.linkPath}
                        onClick={() => {
                          if (!item.isRead) {
                            void handleMarkRead(item)
                          }
                        }}
                        className="inline-flex items-center gap-1.5 border border-rule bg-surface px-3 py-1.5 font-mono text-xs text-foreground hover:border-primary hover:text-primary"
                      >
                        <ExternalLink className="size-3.5" />
                        {t('learning:notifications.openLink')}
                      </Link>
                    )}

                    {!item.isRead && (
                      <Button
                        variant="outline"
                        disabled={busyId === item.id}
                        onClick={() => void handleMarkRead(item)}
                      >
                        <Check className="size-3.5" />
                        {t('learning:notifications.markRead')}
                      </Button>
                    )}
                  </div>
                </div>
              </Card>
            )
          })}
        </div>
      )}
    </div>
  )
}
