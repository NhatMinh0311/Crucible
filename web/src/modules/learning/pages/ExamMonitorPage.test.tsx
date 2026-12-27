import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import * as examApi from '../api/examApi'
import { ExamMonitorPage } from './ExamMonitorPage'

vi.mock('@xterm/xterm', () => ({
  Terminal: class {
    loadAddon() {}
    open() {}
    write() {}
    dispose() {}
  },
}))

vi.mock('@xterm/addon-fit', () => ({
  FitAddon: class {
    fit() {}
  },
}))

vi.mock('asciinema-player', () => ({
  create: vi.fn(() => ({ dispose: vi.fn() })),
}))

vi.mock('../api/examApi', () => ({
  fetchExamMonitor: vi.fn(),
  createExamParticipantViewTicket: vi.fn(),
  fetchAttemptRecording: vi.fn(),
  createExamTimeAdjustment: vi.fn(),
  decideExamTimeAdjustment: vi.fn(),
}))

describe('ExamMonitorPage (SCR-27, SCR-28, AC-L2.5, AC-L2.6, AC-L2.10)', () => {
  beforeEach(async () => {
    await initI18n('vi')
    vi.clearAllMocks()
  })

  afterEach(() => {
    cleanup()
  })

  it('hiển thị tiến độ chấm ngầm, cảnh báo CPU và mở hộp thoại xem bản ghi SCR-28', async () => {
    vi.mocked(examApi.fetchExamMonitor).mockResolvedValue({
      examId: 'exam-1',
      classId: 'class-1',
      title: 'Thi giữa kỳ Linux',
      status: 'IN_PROGRESS',
      startTime: '2026-12-27T01:00:00Z',
      endTime: '2026-12-27T02:30:00Z',
      entryDeadline: '2026-12-27T01:15:00Z',
      feedbackMode: 'DISABLED',
      autoCompensationMaxMinutes: 15,
      extraTimeMaxMinutes: 30,
      canManageExtraTime: true,
      summary: {
        totalStudents: 1,
        notStartedCount: 0,
        activeCount: 1,
        lostCount: 0,
        submittedCount: 0,
        gradedCount: 0,
        cpuAlertCount: 1,
        pendingExtraTimeProposals: 0,
      },
      participants: [
        {
          memberId: 'mem-1',
          userId: 'user-1',
          studentIdNumber: '20220101',
          fullName: 'Nguyễn Văn A',
          email: 'sva@hust.edu.vn',
          attemptId: 'att-1',
          sessionId: 'sess-1',
          state: 'ACTIVE',
          stepsPassed: 2,
          stepsTotal: 4,
          rawScore: 50,
          maxScore: 100,
          lastStepCheckedAt: '2026-12-27T01:10:00Z',
          autoCompensatedSeconds: 0,
          extraTimeMinutes: 0,
          cpuAlertAt: '2026-12-27T01:12:00Z',
          cpuRatio: 0.94,
          recordingAvailable: true,
          cheatingSignalCount: 0,
        },
      ],
      pendingTimeAdjustments: [],
    })

    vi.mocked(examApi.fetchAttemptRecording).mockResolvedValue({
      url: 'https://crucible.local/api/runtime/v1/recordings/sess-1?expires=999&sig=abc',
      expiresAt: '2026-12-27T01:20:00Z',
      durationSeconds: 320,
      sessionId: 'sess-1',
      attemptId: 'att-1',
    })

    render(
      <MemoryRouter initialEntries={['/exams/exam-1/monitor']}>
        <Routes>
          <Route path="/exams/:examId/monitor" element={<ExamMonitorPage />} />
        </Routes>
      </MemoryRouter>,
    )

    expect(await screen.findByText('SCR-27')).toBeTruthy()
    expect(screen.getByText('Nguyễn Văn A')).toBeTruthy()
    expect(screen.getByText('2/4 bước')).toBeTruthy()
    expect(screen.getByTestId('cpu-alert-badge')).toBeTruthy()
    expect(screen.getByText(/94%/)).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /Xem bản ghi/i }))

    await waitFor(() => {
      expect(examApi.fetchAttemptRecording).toHaveBeenCalledWith('att-1')
    })
    expect(await screen.findByTestId('scr-28-viewer')).toBeTruthy()
    expect(await screen.findByText(/320/)).toBeTruthy()
  })
})
