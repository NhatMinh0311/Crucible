import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import { AssignmentsTab } from './AssignmentsTab'
import * as assignmentApi from '../api/assignmentApi'
import * as learningPathApi from '../api/learningPathApi'

vi.mock('../api/assignmentApi', () => ({
  fetchClassAssignments: vi.fn(),
  createClassAssignment: vi.fn(),
  updateAssignment: vi.fn(),
  grantAssignmentExtension: vi.fn(),
  startAssignmentAttempt: vi.fn(),
}))

vi.mock('../api/learningPathApi', () => ({
  fetchAvailableLabs: vi.fn(),
}))

const i18n = initI18n('vi')

const sampleAssignment: assignmentApi.AssignmentItem = {
  id: '00000000-0000-0000-0000-000000000501',
  classId: '00000000-0000-0000-0000-000000000001',
  labId: '00000000-0000-0000-0000-000000000201',
  labTitle: 'Bài 1: Người dùng và Nginx',
  labSlug: 'linux-user-nginx',
  maxScore: 100,
  profile: 'small',
  title: 'Bài tập tuần 3',
  description: 'Cấu hình nginx đúng cổng',
  dueAt: '2026-12-20T16:59:00Z',
  effectiveDueAt: '2026-12-20T16:59:00Z',
  finalCutoffAt: '2026-12-22T16:59:00Z',
  maxAttempts: 2,
  latePolicy: 'ALLOW_LATE',
  latePenaltyPerDay: 0.2,
  maxLateDays: 2,
  usedAttempts: 1,
  bestScore: 76,
  canStart: true,
  submittedStudentCount: 12,
  totalStudentCount: 30,
  createdAt: '2026-12-08T00:00:00Z',
  updatedAt: '2026-12-08T00:00:00Z',
}

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  vi.clearAllMocks()
})

afterEach(() => {
  cleanup()
})

describe('AssignmentsTab (SCR-11, SCR-22, AC-L1.2, AC-L1.6)', () => {
  it('hiển thị ProblemAlert khi tải danh sách bài tập lỗi', async () => {
    vi.mocked(assignmentApi.fetchClassAssignments).mockRejectedValue({
      code: 'NOT_FOUND',
      traceId: 'trace-assign-1',
    })

    render(<AssignmentsTab classId="00000000-0000-0000-0000-000000000001" members={[]} canManage={false} />)

    await waitFor(() => {
      expect(screen.getByRole('alert')).toBeTruthy()
    })
    expect(screen.getByText(/Mã tra cứu: trace-as/)).toBeTruthy()
  })

  it('sinh viên thấy số lượt, điểm cao nhất và nhận thông báo lỗi ATTEMPT_LIMIT khi API từ chối', async () => {
    vi.mocked(assignmentApi.fetchClassAssignments).mockResolvedValue([sampleAssignment])
    vi.mocked(assignmentApi.startAssignmentAttempt).mockRejectedValue({
      code: 'ATTEMPT_LIMIT',
      traceId: 'trace-lim-1',
    })

    render(
      <AssignmentsTab
        classId={sampleAssignment.classId}
        members={[]}
        canManage={false}
        canViewProgress={false}
        canStartAttempt={true}
      />
    )

    await waitFor(() => {
      expect(screen.getByText('Bài tập tuần 3')).toBeTruthy()
    })
    expect(screen.getByText('Số lượt: 1 / 2')).toBeTruthy()
    expect(screen.getByText('Điểm cao nhất: 76 / 100')).toBeTruthy()
    expect(screen.queryByRole('button', { name: /Giao bài tập mới/ })).toBeNull()

    fireEvent.click(screen.getByRole('button', { name: /Bắt đầu bài tập/ }))
    await waitFor(() => {
      expect(screen.getByText(/sử dụng hết số lượt làm bài tối đa/)).toBeTruthy()
    })
  })

  it('giảng viên nhận hộp cảnh báo tải cao điểm (202) và xác nhận lưu lại với confirmCapacityWarning=true (AC-L1.6)', async () => {
    vi.mocked(assignmentApi.fetchClassAssignments).mockResolvedValue([])
    vi.mocked(learningPathApi.fetchAvailableLabs).mockResolvedValue([
      {
        labId: '00000000-0000-0000-0000-000000000201',
        versionId: '00000000-0000-0000-0000-000000000301',
        version: 1,
        slug: 'linux-user-nginx',
        title: 'Bài 1',
        maxScore: 100,
        stepCount: 4,
        profile: 'small',
      },
    ])
    vi.mocked(assignmentApi.createClassAssignment)
      .mockResolvedValueOnce({
        saved: false,
        capacityWarning: {
          estimatedSessions: 25,
          availableSlots: 15,
          overlappingAssignmentSessions: 5,
          effectiveAvailableSlots: 10,
          classMaxConcurrentSessions: 20,
          exceedsClusterCapacity: true,
          exceedsClassLimit: true,
          profile: 'small',
          windowFrom: '2026-12-20T13:59:00Z',
          windowTo: '2026-12-20T16:59:00Z',
        },
      })
      .mockResolvedValueOnce({
        saved: true,
        assignment: sampleAssignment,
      })

    render(
      <AssignmentsTab
        classId={sampleAssignment.classId}
        members={[]}
        canManage={true}
        canViewProgress={true}
        canStartAttempt={false}
      />
    )

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Giao bài tập mới/ })).toBeTruthy()
    })
    fireEvent.click(screen.getByRole('button', { name: /Giao bài tập mới/ }))

    await waitFor(() => {
      expect(screen.getByPlaceholderText(/Bài tập tuần 3/)).toBeTruthy()
    })
    fireEvent.change(screen.getByPlaceholderText(/Bài tập tuần 3/), { target: { value: 'Bài tập kiểm tra tải' } })
    fireEvent.click(screen.getByRole('button', { name: 'Lưu' }))

    await waitFor(() => {
      expect(screen.getByText('Cảnh báo tải cao điểm trước hạn nộp')).toBeTruthy()
    })
    expect(screen.getByText('Số phiên ước tính chạy cùng lúc: 25')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Xác nhận lưu bất chấp cảnh báo' }))
    await waitFor(() => {
      expect(assignmentApi.createClassAssignment).toHaveBeenCalledTimes(2)
    })
    expect(vi.mocked(assignmentApi.createClassAssignment).mock.calls[1]?.[1].confirmCapacityWarning).toBe(true)
  })

  it('hiển thị lưu ý về lượt đang chạy khi mở hộp thoại cấp gia hạn riêng', async () => {
    vi.mocked(assignmentApi.fetchClassAssignments).mockResolvedValue([sampleAssignment])

    render(
      <AssignmentsTab
        classId={sampleAssignment.classId}
        members={[]}
        canManage={true}
        canViewProgress={true}
        canStartAttempt={false}
      />
    )

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Gia hạn riêng/ })).toBeTruthy()
    })
    fireEvent.click(screen.getByRole('button', { name: /Gia hạn riêng/ }))
    await waitFor(() => {
      expect(screen.getByText(/áp dụng đầy đủ cho lượt làm bài tạo mới/)).toBeTruthy()
    })
  })
})
