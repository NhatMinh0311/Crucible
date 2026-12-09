import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import * as examApi from '../api/examApi'
import { ExamLobbyPage } from './ExamLobbyPage'

vi.mock('../api/examApi', () => ({
  fetchExam: vi.fn(),
  startExamConnectionCheck: vi.fn(),
  startExamAttempt: vi.fn(),
  submitExamAttempt: vi.fn(),
}))

const i18n = initI18n('vi')

const examId = 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa'

const activeExam: examApi.ExamItem = {
  id: examId,
  classId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
  labId: 'cccccccc-cccc-cccc-cccc-cccccccccccc',
  versionId: 'dddddddd-dddd-dddd-dddd-dddddddddddd',
  labTitle: 'Lab Linux',
  labSlug: 'lab-linux',
  profile: 'small',
  title: 'Thi giữa kỳ',
  startTime: new Date(Date.now() - 10 * 60 * 1000).toISOString(),
  endTime: new Date(Date.now() + 50 * 60 * 1000).toISOString(),
  entryDeadline: new Date(Date.now() + 20 * 60 * 1000).toISOString(),
  waitingRoomOpensAt: new Date(Date.now() - 25 * 60 * 1000).toISOString(),
  feedbackMode: 'RECORDED_ONLY',
  hintsEnabled: false,
  reservationRef: `exam:${examId}`,
  reservedSlots: 30,
  shortfallSlots: 0,
  studentCount: 30,
  maxDurationMinutes: 180,
  autoCompensationMaxMinutes: 15,
  extraTimeMaxMinutes: 30,
  waitingRoomMinutes: 15,
  regradeWindowDays: 7,
  status: 'IN_PROGRESS',
  myAttempt: {
    attemptId: 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee',
    state: 'ACTIVE',
    startedAt: new Date(Date.now() - 5 * 60 * 1000).toISOString(),
    effectiveDeadline: new Date(Date.now() + 50 * 60 * 1000).toISOString(),
    autoCompensatedSeconds: 0,
    extraTimeMinutes: 0,
  },
  createdAt: new Date().toISOString(),
  updatedAt: new Date().toISOString(),
}

describe('ExamLobbyPage (SCR-13, AC-L2.8, BR-M3.13, BR-M3.25)', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('vi')
    vi.clearAllMocks()
  })

  afterEach(() => {
    cleanup()
  })

  it('bắt buộc xác nhận 2 bước trước khi gọi nộp bài thi sớm (AC-L2.8, BR-M3.13)', async () => {
    vi.mocked(examApi.fetchExam).mockResolvedValue(activeExam)
    vi.mocked(examApi.submitExamAttempt).mockResolvedValue({
      attemptId: activeExam.myAttempt!.attemptId,
      examId,
      classId: activeExam.classId,
      labId: activeExam.labId,
      versionId: activeExam.versionId,
      state: 'SUBMITTED',
      startedAt: activeExam.myAttempt!.startedAt,
      effectiveDeadline: activeExam.myAttempt!.effectiveDeadline,
      submittedAt: new Date().toISOString(),
      autoCompensatedSeconds: 0,
      extraTimeMinutes: 0,
    })

    render(
      <MemoryRouter initialEntries={[`/exams/${examId}/lobby`]}>
        <Routes>
          <Route path="/exams/:examId/lobby" element={<ExamLobbyPage />} />
        </Routes>
      </MemoryRouter>,
    )

    expect(screen.getByText('SCR-13')).toBeTruthy()
    fireEvent.click(await screen.findByRole('button', { name: /Nộp bài sớm/ }))

    // Bước xác nhận 1: chưa gọi submitExamAttempt
    expect(screen.getByText(/Bước 1\/2/)).toBeTruthy()
    expect(examApi.submitExamAttempt).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: 'Tiếp tục xác nhận' }))

    // Bước xác nhận 2: bấm nút nộp cuối cùng mới gọi API
    expect(screen.getByText(/Bước 2\/2/)).toBeTruthy()
    expect(examApi.submitExamAttempt).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: 'Nộp bài ngay' }))

    await waitFor(() => {
      expect(examApi.submitExamAttempt).toHaveBeenCalledWith(examId)
    })
  })

  it('cho phép kiểm tra kết nối 5 phút trong khung phòng chờ trước giờ bắt đầu (BR-M3.25)', async () => {
    const waitingExam: examApi.ExamItem = {
      ...activeExam,
      status: 'WAITING_ROOM',
      myAttempt: undefined,
      startTime: new Date(Date.now() + 10 * 60 * 1000).toISOString(),
      endTime: new Date(Date.now() + 100 * 60 * 1000).toISOString(),
      entryDeadline: new Date(Date.now() + 40 * 60 * 1000).toISOString(),
    }
    vi.mocked(examApi.fetchExam).mockResolvedValue(waitingExam)
    vi.mocked(examApi.startExamConnectionCheck).mockResolvedValue({
      attemptId: 'ffffffff-ffff-ffff-ffff-ffffffffffff',
      examId,
      labId: activeExam.labId,
      deadline: new Date(Date.now() + 5 * 60 * 1000).toISOString(),
    })

    render(
      <MemoryRouter initialEntries={[`/exams/${examId}/lobby`]}>
        <Routes>
          <Route path="/exams/:examId/lobby" element={<ExamLobbyPage />} />
        </Routes>
      </MemoryRouter>,
    )

    fireEvent.click(await screen.findByRole('button', { name: /Kiểm tra kết nối/ }))
    await waitFor(() => {
      expect(examApi.startExamConnectionCheck).toHaveBeenCalledWith(examId)
    })
    expect(await screen.findByText(/ffffffff-ffff-ffff-ffff-ffffffffffff/)).toBeTruthy()
  })
})
