import { learningApi } from '@/shell/api/client'
import type { components } from '@/shell/api/generated/learning'

export type ExamItem = components['schemas']['ExamItem']
export type CreateExamRequest = components['schemas']['CreateExamRequest']
export type UpdateExamRequest = components['schemas']['UpdateExamRequest']
export type ExamFeedbackMode = components['schemas']['ExamFeedbackMode']
export type ExamStatus = components['schemas']['ExamStatus']
export type ExamConnectionCheckResponse = components['schemas']['ExamConnectionCheckResponse']
export type ExamAttemptResponse = components['schemas']['ExamAttemptResponse']
export type ExamTimeAdjustmentItem = components['schemas']['ExamTimeAdjustmentItem']
export type CreateExamTimeAdjustmentRequest = components['schemas']['CreateExamTimeAdjustmentRequest']
export type DecideExamTimeAdjustmentRequest = components['schemas']['DecideExamTimeAdjustmentRequest']
export type CapacityShortage = components['schemas']['CapacityShortage']
export type CapacityWindowSuggestion = components['schemas']['CapacityWindowSuggestion']
export type ExamMonitorResponse = components['schemas']['ExamMonitorResponse']
export type ExamMonitorSummary = components['schemas']['ExamMonitorSummary']
export type ExamMonitorParticipant = components['schemas']['ExamMonitorParticipant']
export type ExamViewTicketResponse = components['schemas']['ExamViewTicketResponse']
export type AttemptRecordingResponse = components['schemas']['AttemptRecordingResponse']

export interface ExamProblemWithCapacity {
  status?: number
  code?: string
  detail?: string
  traceId?: string
  capacity?: CapacityShortage
  suggestedWindows?: CapacityWindowSuggestion[]
}

export async function fetchClassExams(classId: string): Promise<ExamItem[]> {
  const { data, error } = await learningApi.GET('/v1/classes/{classId}/exams', {
    params: { path: { classId } },
  })
  if (error) throw error
  return data ?? []
}

export async function fetchExam(examId: string): Promise<ExamItem> {
  const { data, error } = await learningApi.GET('/v1/exams/{examId}', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function createClassExam(classId: string, body: CreateExamRequest): Promise<ExamItem> {
  const { data, error } = await learningApi.POST('/v1/classes/{classId}/exams', {
    params: { path: { classId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function updateExam(examId: string, body: UpdateExamRequest): Promise<ExamItem> {
  const { data, error } = await learningApi.PATCH('/v1/exams/{examId}', {
    params: { path: { examId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function cancelExam(examId: string): Promise<void> {
  const { error } = await learningApi.DELETE('/v1/exams/{examId}', {
    params: { path: { examId } },
  })
  if (error) throw error
}

export async function syncExamReservation(examId: string): Promise<ExamItem> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/reservation-sync', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function startExamConnectionCheck(examId: string): Promise<ExamConnectionCheckResponse> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/connection-check', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function startExamAttempt(examId: string): Promise<ExamAttemptResponse> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/attempts', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function submitExamAttempt(examId: string): Promise<ExamAttemptResponse> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/submit', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function fetchExamTimeAdjustments(examId: string): Promise<ExamTimeAdjustmentItem[]> {
  const { data, error } = await learningApi.GET('/v1/exams/{examId}/time-adjustments', {
    params: { path: { examId } },
  })
  if (error) throw error
  return data ?? []
}

export async function createExamTimeAdjustment(
  examId: string,
  body: CreateExamTimeAdjustmentRequest,
): Promise<ExamTimeAdjustmentItem> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/time-adjustments', {
    params: { path: { examId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function decideExamTimeAdjustment(
  adjustmentId: string,
  body: DecideExamTimeAdjustmentRequest,
): Promise<ExamTimeAdjustmentItem> {
  const { data, error } = await learningApi.PATCH('/v1/exam-time-adjustments/{adjustmentId}', {
    params: { path: { adjustmentId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function fetchExamMonitor(examId: string): Promise<ExamMonitorResponse> {
  const { data, error } = await learningApi.GET('/v1/exams/{examId}/monitor', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function createExamParticipantViewTicket(
  examId: string,
  userId: string,
): Promise<ExamViewTicketResponse> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/participants/{userId}/view-ticket', {
    params: { path: { examId, userId } },
  })
  if (error || !data) throw error
  return data
}

export async function fetchAttemptRecording(attemptId: string): Promise<AttemptRecordingResponse> {
  const { data, error } = await learningApi.GET('/v1/attempts/{attemptId}/recording', {
    params: { path: { attemptId } },
  })
  if (error || !data) throw error
  return data
}
