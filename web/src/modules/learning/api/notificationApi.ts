import { learningApi } from '@/shell/api/client'
import type { components } from '@/shell/api/generated/learning'

export type NotificationItem = components['schemas']['NotificationItem']
export type NotificationListResponse = components['schemas']['NotificationListResponse']
export type MarkAllNotificationsReadResponse = components['schemas']['MarkAllNotificationsReadResponse']

export async function fetchNotifications(options?: {
  unreadOnly?: boolean
  page?: number
  size?: number
}): Promise<NotificationListResponse> {
  const { data, error } = await learningApi.GET('/v1/notifications', {
    params: {
      query: {
        unreadOnly: options?.unreadOnly ?? false,
        page: options?.page ?? 0,
        size: options?.size ?? 30,
      },
    },
  })
  if (error || !data) throw error
  return data
}

export async function markNotificationRead(notificationId: string): Promise<NotificationItem> {
  const { data, error } = await learningApi.PATCH('/v1/notifications/{notificationId}/read', {
    params: { path: { notificationId } },
  })
  if (error || !data) throw error
  return data
}

export async function markAllNotificationsRead(): Promise<MarkAllNotificationsReadResponse> {
  const { data, error } = await learningApi.POST('/v1/notifications/read-all')
  if (error || !data) throw error
  return data
}
