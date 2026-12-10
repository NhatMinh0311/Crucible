import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import { LearningPathTab } from './LearningPathTab'
import * as learningPathApi from '../api/learningPathApi'

vi.mock('../api/learningPathApi', () => ({
  fetchClassLearningPath: vi.fn(),
  saveClassLearningPath: vi.fn(),
  startLearningPathAttempt: vi.fn(),
  fetchAvailableLabs: vi.fn(),
}))

const i18n = initI18n('vi')

const samplePath: learningPathApi.LearningPathResponse = {
  id: '00000000-0000-0000-0000-000000000010',
  classId: '00000000-0000-0000-0000-000000000001',
  title: 'Lộ trình Linux',
  description: 'Hoàn thành theo thứ tự',
  items: [
    {
      id: '00000000-0000-0000-0000-000000000101',
      labId: '00000000-0000-0000-0000-000000000201',
      labTitle: 'Bài 1: Người dùng và Nginx',
      labSlug: 'linux-user-nginx',
      maxScore: 100,
      stepCount: 4,
      itemOrder: 1,
      minScore: 70,
      unlocked: true,
      completed: false,
      attemptCount: 0,
      completedStudentCount: 3,
      totalStudentCount: 10,
    },
    {
      id: '00000000-0000-0000-0000-000000000102',
      labId: '00000000-0000-0000-0000-000000000202',
      labTitle: 'Bài 2: Tường lửa Linux',
      labSlug: 'harden-server',
      maxScore: 100,
      stepCount: 5,
      itemOrder: 2,
      minScore: 80,
      prerequisiteItemId: '00000000-0000-0000-0000-000000000101',
      unlocked: false,
      completed: false,
      attemptCount: 0,
      completedStudentCount: 1,
      totalStudentCount: 10,
    },
  ],
}

beforeEach(async () => {
  await i18n.changeLanguage('vi')
  vi.clearAllMocks()
})

afterEach(() => {
  cleanup()
})

describe('LearningPathTab (SCR-11, SCR-22, AC-L1.1)', () => {
  it('hiển thị ProblemAlert khi tải lộ trình thất bại thay vì trạng thái rỗng', async () => {
    vi.mocked(learningPathApi.fetchClassLearningPath).mockRejectedValue({
      code: 'NOT_FOUND',
      traceId: 'trace-err-1',
    })

    render(<LearningPathTab classId="00000000-0000-0000-0000-000000000001" canManage={false} />)

    await waitFor(() => {
      expect(screen.getByRole('alert')).toBeTruthy()
    })
    expect(screen.getByText('Không tìm thấy dữ liệu yêu cầu hoặc tài khoản không có quyền xem.')).toBeTruthy()
    expect(screen.getByText(/Mã tra cứu: trace-er/)).toBeTruthy()
    expect(screen.queryByText('Chưa có bài lab nào trong lộ trình luyện tập của lớp.')).toBeNull()
  })

  it('sinh viên thấy chặng mở khóa/bị khóa, không thấy nút cấu hình và hiển thị lỗi PREREQUISITE_NOT_MET khi API từ chối', async () => {
    vi.mocked(learningPathApi.fetchClassLearningPath).mockResolvedValue(samplePath)
    vi.mocked(learningPathApi.startLearningPathAttempt).mockRejectedValue({
      code: 'PREREQUISITE_NOT_MET',
      traceId: 'trace-prereq-1',
    })

    render(
      <LearningPathTab
        classId={samplePath.classId}
        canManage={false}
        canViewProgress={false}
        canStartAttempt={true}
      />
    )

    await waitFor(() => {
      expect(screen.getByText('Bài 1: Người dùng và Nginx')).toBeTruthy()
    })
    expect(screen.queryByRole('button', { name: /Cấu hình lộ trình/ })).toBeNull()
    expect(screen.queryByText(/Tiến độ lớp/)).toBeNull()

    const startButtons = screen.getAllByRole('button', { name: /Bắt đầu làm bài/ })
    expect(startButtons).toHaveLength(2)
    expect((startButtons[0] as HTMLButtonElement).disabled).toBe(false)
    expect((startButtons[1] as HTMLButtonElement).disabled).toBe(true)

    fireEvent.click(startButtons[0]!)
    await waitFor(() => {
      expect(screen.getByRole('alert')).toBeTruthy()
    })
    expect(learningPathApi.startLearningPathAttempt).toHaveBeenCalledWith(
      samplePath.items[0]!.id,
      expect.stringMatching(/^[0-9a-f-]{36}$/i),
    )
    expect(screen.getByText(/đạt đủ ngưỡng điểm của bài tiên quyết/)).toBeTruthy()
  })

  it('trợ giảng thấy tiến độ lớp nhưng không thấy nút cấu hình hay nút bắt đầu làm bài', async () => {
    vi.mocked(learningPathApi.fetchClassLearningPath).mockResolvedValue(samplePath)

    render(
      <LearningPathTab
        classId={samplePath.classId}
        canManage={false}
        canViewProgress={true}
        canStartAttempt={false}
      />
    )

    await waitFor(() => {
      expect(screen.getByText('Tiến độ lớp: 3 / 10 SV hoàn thành')).toBeTruthy()
    })
    expect(screen.queryByRole('button', { name: /Cấu hình lộ trình/ })).toBeNull()
    expect(screen.queryByRole('button', { name: /Bắt đầu làm bài/ })).toBeNull()
  })

  it('giảng viên thấy nút cấu hình và có thể mở hộp thoại sắp xếp lại thứ tự chặng', async () => {
    vi.mocked(learningPathApi.fetchClassLearningPath).mockResolvedValue(samplePath)
    vi.mocked(learningPathApi.fetchAvailableLabs).mockResolvedValue([
      {
        labId: '00000000-0000-0000-0000-000000000201',
        versionId: '00000000-0000-0000-0000-000000000301',
        version: 1,
        slug: 'linux-user-nginx',
        title: 'Bài 1: Người dùng và Nginx',
        maxScore: 100,
        stepCount: 4,
        profile: 'small',
      },
      {
        labId: '00000000-0000-0000-0000-000000000202',
        versionId: '00000000-0000-0000-0000-000000000302',
        version: 1,
        slug: 'harden-server',
        title: 'Bài 2: Tường lửa Linux',
        maxScore: 100,
        stepCount: 5,
        profile: 'small',
      },
    ])

    render(
      <LearningPathTab
        classId={samplePath.classId}
        canManage={true}
        canViewProgress={true}
        canStartAttempt={false}
      />
    )

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Cấu hình lộ trình/ })).toBeTruthy()
    })
    fireEvent.click(screen.getByRole('button', { name: /Cấu hình lộ trình/ }))

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Thêm chặng bài lab/ })).toBeTruthy()
    })
    expect(screen.getAllByRole('button', { name: 'Lên' })).toHaveLength(2)
    expect(screen.getAllByRole('button', { name: 'Xuống' })).toHaveLength(2)
  })
})
