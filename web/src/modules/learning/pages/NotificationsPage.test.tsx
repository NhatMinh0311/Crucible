import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import * as notificationApi from '../api/notificationApi'
import { NotificationsPage } from './NotificationsPage'

vi.mock('../api/notificationApi', () => ({
  fetchNotifications: vi.fn(),
  markNotificationRead: vi.fn(),
  markAllNotificationsRead: vi.fn(),
}))

const i18n = initI18n('vi')

const sampleNotification: notificationApi.NotificationItem = {
  id: '11111111-1111-1111-1111-111111111111',
  type: 'ASSIGNMENT_CREATED',
  titleKey: 'notifications.templates.ASSIGNMENT_CREATED.title',
  bodyKey: 'notifications.templates.ASSIGNMENT_CREATED.body',
  title: '[Crucible] Bài tập mới: Bài tập Nginx',
  body: 'Lớp Hệ điều hành vừa có bài tập mới "Bài tập Nginx".',
  params: {
    className: 'Hệ điều hành',
    assignmentTitle: 'Bài tập Nginx',
    dueAt: '20/12/2026 23:59',
  },
  linkPath: '/classes/22222222-2222-2222-2222-222222222222',
  isRead: false,
  createdAt: '2026-12-09T03:00:00Z',
}

describe('NotificationsPage (SCR-02, L15, AC-P2.1, AC-P2.4)', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('vi')
    vi.clearAllMocks()
  })

  afterEach(() => {
    cleanup()
  })

  it('hiển thị mã màn hình SCR-02, danh sách thông báo tiếng Việt và chuyển sang tiếng Anh khi đổi ngôn ngữ (AC-P2.1)', async () => {
    vi.mocked(notificationApi.fetchNotifications).mockResolvedValue({
      items: [sampleNotification],
      unreadCount: 1,
      page: 0,
      size: 50,
      total: 1,
    })

    render(
      <MemoryRouter>
        <NotificationsPage />
      </MemoryRouter>,
    )

    expect(screen.getByText('SCR-02')).toBeTruthy()
    expect(await screen.findByText('Bài tập mới: Bài tập Nginx')).toBeTruthy()
    expect(screen.getByText(/1 chưa đọc/)).toBeTruthy()

    await i18n.changeLanguage('en')
    expect(await screen.findByText('New assignment: Bài tập Nginx')).toBeTruthy()
    expect(screen.getByText(/1 unread/)).toBeTruthy()
  })

  it('đánh dấu đã đọc từng thông báo và đánh dấu tất cả đã đọc (L15)', async () => {
    vi.mocked(notificationApi.fetchNotifications).mockResolvedValue({
      items: [sampleNotification],
      unreadCount: 1,
      page: 0,
      size: 50,
      total: 1,
    })
    vi.mocked(notificationApi.markNotificationRead).mockResolvedValue({
      ...sampleNotification,
      isRead: true,
    })

    render(
      <MemoryRouter>
        <NotificationsPage />
      </MemoryRouter>,
    )

    const markBtn = await screen.findByRole('button', { name: /Đánh dấu đã đọc/ })
    fireEvent.click(markBtn)

    await waitFor(() => {
      expect(notificationApi.markNotificationRead).toHaveBeenCalledWith(sampleNotification.id)
    })
    expect(await screen.findByText('Đã đọc')).toBeTruthy()
  })

  it('lọc thông báo chưa đọc và đánh dấu tất cả đã đọc', async () => {
    vi.mocked(notificationApi.fetchNotifications).mockResolvedValue({
      items: [sampleNotification],
      unreadCount: 1,
      page: 0,
      size: 50,
      total: 1,
    })
    vi.mocked(notificationApi.markAllNotificationsRead).mockResolvedValue({ updatedCount: 1 })

    render(
      <MemoryRouter>
        <NotificationsPage />
      </MemoryRouter>,
    )

    await screen.findByText('Bài tập mới: Bài tập Nginx')
    fireEvent.click(screen.getByRole('button', { name: 'Chưa đọc' }))

    await waitFor(() => {
      expect(notificationApi.fetchNotifications).toHaveBeenLastCalledWith({
        unreadOnly: true,
        page: 0,
        size: 50,
      })
    })

    fireEvent.click(screen.getByRole('button', { name: /Đánh dấu tất cả đã đọc/ }))
    await waitFor(() => {
      expect(notificationApi.markAllNotificationsRead).toHaveBeenCalledTimes(1)
    })
    expect(await screen.findByText('Đã đánh dấu 1 thông báo là đã đọc.')).toBeTruthy()
  })

  it('hiển thị ProblemAlert kèm mã tra cứu khi tải thông báo thất bại', async () => {
    vi.mocked(notificationApi.fetchNotifications).mockRejectedValue({
      status: 500,
      code: 'INTERNAL',
      detail: 'Lỗi máy chủ',
      traceId: 'trace-err-9999',
    })

    render(
      <MemoryRouter>
        <NotificationsPage />
      </MemoryRouter>,
    )

    expect(await screen.findByText(/Mã tra cứu: trace-er/)).toBeTruthy()
  })
})
