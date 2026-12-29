import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import * as integrityApi from '../api/integrityApi'
import { GradebookTab } from './GradebookTab'

vi.mock('../api/integrityApi', () => ({
  fetchClassGradebook: vi.fn(),
  fetchClassGradebookCsv: vi.fn(),
  fetchExamRegradeRequests: vi.fn(),
  publishExamGrades: vi.fn(),
  updateRegradeRequest: vi.fn(),
}))

describe('GradebookTab (SCR-30, L10, L11, L14)', () => {
  beforeEach(async () => {
    await initI18n('vi')
    vi.clearAllMocks()
  })

  afterEach(() => {
    cleanup()
  })

  it('hiển thị bảng điểm, nút công bố điểm kỳ thi và danh sách phúc khảo', async () => {
    vi.mocked(integrityApi.fetchClassGradebook).mockResolvedValue({
      classId: 'cls-1',
      classCode: 'IT4080',
      className: 'An toàn hệ thống',
      canPublish: true,
      columns: [
        { id: 'exam-1', type: 'EXAM', title: 'Thi cuối kỳ', maxScore: 100, status: 'ENDED' },
      ],
      rows: [
        {
          memberId: 'm-1',
          userId: 'u-1',
          studentIdNumber: '20220001',
          fullName: 'Nguyễn Văn A',
          email: 'sva@hust.edu.vn',
          cells: [{ columnId: 'exam-1', attemptId: 'att-1', score: 85, maxScore: 100, state: 'GRADED' }],
        },
      ],
    })
    vi.mocked(integrityApi.fetchExamRegradeRequests).mockResolvedValue([])
    vi.mocked(integrityApi.publishExamGrades).mockResolvedValue({
      id: 'exam-1',
      classId: 'cls-1',
      labId: 'lab-1',
      versionId: 'ver-1',
      labTitle: 'Lab 1',
      labSlug: 'lab-1',
      profile: 'small',
      title: 'Thi cuối kỳ',
      startTime: '2026-12-29T01:00:00Z',
      endTime: '2026-12-29T02:30:00Z',
      entryDeadline: '2026-12-29T01:15:00Z',
      waitingRoomOpensAt: '2026-12-29T00:45:00Z',
      feedbackMode: 'DISABLED',
      hintsEnabled: false,
      reservationRef: 'exam:exam-1',
      reservedSlots: 1,
      studentCount: 1,
      shortfallSlots: 0,
      maxDurationMinutes: 180,
      autoCompensationMaxMinutes: 15,
      extraTimeMaxMinutes: 30,
      waitingRoomMinutes: 15,
      regradeWindowDays: 7,
      status: 'PUBLISHED',
      createdAt: '2026-12-29T00:00:00Z',
      updatedAt: '2026-12-29T00:00:00Z',
    })
    vi.spyOn(window, 'confirm').mockReturnValue(true)

    render(<GradebookTab classId="cls-1" />)

    expect(await screen.findByText('SCR-30')).toBeTruthy()
    expect(screen.getByText('Nguyễn Văn A')).toBeTruthy()
    expect(screen.getByText('85')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /Công bố điểm/i }))

    await waitFor(() => {
      expect(integrityApi.publishExamGrades).toHaveBeenCalledWith('exam-1')
    })
  })
})
