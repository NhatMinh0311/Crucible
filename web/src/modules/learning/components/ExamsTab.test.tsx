import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import * as examApi from '../api/examApi'
import * as learningPathApi from '../api/learningPathApi'
import { ExamsTab } from './ExamsTab'

vi.mock('../api/examApi', () => ({
  fetchClassExams: vi.fn(),
  createClassExam: vi.fn(),
  updateExam: vi.fn(),
  cancelExam: vi.fn(),
  syncExamReservation: vi.fn(),
  fetchExamTimeAdjustments: vi.fn(),
  createExamTimeAdjustment: vi.fn(),
  decideExamTimeAdjustment: vi.fn(),
}))

vi.mock('../api/learningPathApi', () => ({
  fetchAvailableLabs: vi.fn(),
}))

const i18n = initI18n('vi')

const sampleExam: examApi.ExamItem = {
  id: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
  classId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
  labId: 'cccccccc-cccc-cccc-cccc-cccccccccccc',
  versionId: 'dddddddd-dddd-dddd-dddd-dddddddddddd',
  labTitle: 'Lab Nginx',
  labSlug: 'lab-nginx',
  profile: 'small',
  title: 'Thi giữa kỳ Linux',
  startTime: '2026-12-20T02:00:00Z',
  endTime: '2026-12-20T03:30:00Z',
  entryDeadline: '2026-12-20T02:30:00Z',
  waitingRoomOpensAt: '2026-12-20T01:45:00Z',
  feedbackMode: 'RECORDED_ONLY',
  hintsEnabled: false,
  reservationRef: 'exam:aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
  reservedSlots: 25,
  shortfallSlots: 5,
  shortfallReason: 'CAPACITY_UNAVAILABLE',
  studentCount: 30,
  maxDurationMinutes: 180,
  autoCompensationMaxMinutes: 15,
  extraTimeMaxMinutes: 30,
  waitingRoomMinutes: 15,
  regradeWindowDays: 7,
  status: 'SCHEDULED',
  createdAt: '2026-12-09T03:00:00Z',
  updatedAt: '2026-12-09T03:00:00Z',
}

describe('ExamsTab (SCR-26, AC-L2.1, AC-L2.13)', () => {
  beforeEach(async () => {
    await i18n.changeLanguage('vi')
    vi.clearAllMocks()
    vi.mocked(learningPathApi.fetchAvailableLabs).mockResolvedValue([
      {
        labId: sampleExam.labId,
        versionId: sampleExam.versionId,
        version: 1,
        slug: 'lab-nginx',
        title: 'Lab Nginx',
        maxScore: 100,
        stepCount: 3,
        profile: 'small',
      },
    ])
  })

  afterEach(() => {
    cleanup()
  })

  it('hiển thị cảnh báo thiếu chỗ đặt trước và cho giảng viên bấm Thử lại đặt trước (AC-L2.13)', async () => {
    vi.mocked(examApi.fetchClassExams).mockResolvedValue([sampleExam])
    vi.mocked(examApi.syncExamReservation).mockResolvedValue({
      ...sampleExam,
      reservedSlots: 30,
      shortfallSlots: 0,
      shortfallReason: undefined,
    })

    render(
      <MemoryRouter>
        <ExamsTab classId={sampleExam.classId} myRole="INSTRUCTOR" isAdmin={false} members={[]} />
      </MemoryRouter>,
    )

    expect(screen.getByText('SCR-26')).toBeTruthy()
    expect(await screen.findByText(/Thiếu 5 chỗ đặt trước/)).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /Thử lại đặt trước/ }))

    await waitFor(() => {
      expect(examApi.syncExamReservation).toHaveBeenCalledWith(sampleExam.id)
    })
    expect(await screen.findByText('Đã đồng bộ đủ số chỗ đặt trước.')).toBeTruthy()
  })

  it('hiển thị số chỗ thiếu và tối đa 3 khung giờ gợi ý khi lên lịch gặp 409 CAPACITY_UNAVAILABLE (AC-L2.1)', async () => {
    vi.mocked(examApi.fetchClassExams).mockResolvedValue([])
    vi.mocked(examApi.createClassExam).mockRejectedValue({
      status: 409,
      code: 'CAPACITY_UNAVAILABLE',
      detail: 'Không đủ chỗ',
      traceId: 'trace-cap-001',
      capacity: { profile: 'small', requiredSlots: 35, availableSlots: 20 },
      suggestedWindows: [
        {
          startsAt: '2026-12-21T02:00:00Z',
          endsAt: '2026-12-21T03:30:00Z',
          availableSlots: 45,
        },
      ],
    })

    render(
      <MemoryRouter>
        <ExamsTab classId={sampleExam.classId} myRole="INSTRUCTOR" isAdmin={false} members={[]} />
      </MemoryRouter>,
    )

    fireEvent.click(await screen.findByRole('button', { name: /Lên lịch kỳ thi/ }))
    fireEvent.change(screen.getByPlaceholderText(/Thi giữa kỳ/), {
      target: { value: 'Thi cuối kỳ' },
    })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu' }))

    expect(await screen.findByText(/Cần 35 chỗ \(small\), hiện chỉ còn 20 chỗ khả dụng/)).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Chọn khung giờ này' })).toBeTruthy()
  })
})
