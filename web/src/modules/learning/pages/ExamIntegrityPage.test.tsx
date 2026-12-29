import { cleanup, render, screen } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { initI18n } from '@/shell/i18n/i18n'
import * as integrityApi from '../api/integrityApi'
import { ExamIntegrityPage } from './ExamIntegrityPage'

vi.mock('../api/integrityApi', () => ({
  fetchExamCheatingOverview: vi.fn(),
  createIncidentReport: vi.fn(),
  decideIncidentReport: vi.fn(),
}))

describe('ExamIntegrityPage (SCR-29, AC-L3.1, AC-L3.2, AC-L3.4)', () => {
  beforeEach(async () => {
    await initI18n('vi')
    vi.clearAllMocks()
  })

  afterEach(() => {
    cleanup()
  })

  it('hiển thị tín hiệu VARIANT_LEAK và nút lập biên bản cho giảng viên', async () => {
    vi.mocked(integrityApi.fetchExamCheatingOverview).mockResolvedValue({
      examId: 'exam-1',
      classId: 'cls-1',
      title: 'Thi cuối kỳ',
      canDecide: true,
      signals: [
        {
          id: 'sig-1',
          examId: 'exam-1',
          userId: 'u-1',
          studentIdNumber: '20220001',
          fullName: 'Nguyễn Văn A',
          attemptId: 'att-1',
          signalType: 'VARIANT_LEAK',
          evidence: { paramName: 'flag_token', leakedValue: 'token_bob_2222' },
          detectedAt: '2026-12-29T01:20:00Z',
        },
      ],
      incidents: [],
    })

    render(
      <MemoryRouter initialEntries={['/exams/exam-1/integrity']}>
        <Routes>
          <Route path="/exams/:examId/integrity" element={<ExamIntegrityPage />} />
        </Routes>
      </MemoryRouter>,
    )

    expect(await screen.findByText('SCR-29')).toBeTruthy()
    expect(screen.getByText('Lộ giá trị biến thể')).toBeTruthy()
    expect(screen.getByRole('button', { name: /Lập biên bản/i })).toBeTruthy()
  })
})
