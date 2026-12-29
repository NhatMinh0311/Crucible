import { learningApi } from '@/shell/api/client'
import type { components } from '@/shell/api/generated/learning'

export type ExamItem = components['schemas']['ExamItem']
export type CheatingSignalItem = components['schemas']['CheatingSignalItem']
export type IncidentReportItem = components['schemas']['IncidentReportItem']
export type ExamCheatingOverviewResponse = components['schemas']['ExamCheatingOverviewResponse']
export type CreateIncidentReportRequest = components['schemas']['CreateIncidentReportRequest']
export type DecideIncidentReportRequest = components['schemas']['DecideIncidentReportRequest']
export type IncidentConclusion = components['schemas']['IncidentConclusion']
export type RegradeRequestItem = components['schemas']['RegradeRequestItem']
export type CreateRegradeRequest = components['schemas']['CreateRegradeRequest']
export type UpdateRegradeRequest = components['schemas']['UpdateRegradeRequest']
export type ClassGradebookResponse = components['schemas']['ClassGradebookResponse']

export async function publishExamGrades(examId: string): Promise<ExamItem> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/publish', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function fetchExamCheatingOverview(examId: string): Promise<ExamCheatingOverviewResponse> {
  const { data, error } = await learningApi.GET('/v1/exams/{examId}/cheating-signals', {
    params: { path: { examId } },
  })
  if (error || !data) throw error
  return data
}

export async function createIncidentReport(
  examId: string,
  body: CreateIncidentReportRequest,
): Promise<IncidentReportItem> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/incident-reports', {
    params: { path: { examId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function decideIncidentReport(
  reportId: string,
  body: DecideIncidentReportRequest,
): Promise<IncidentReportItem> {
  const { data, error } = await learningApi.PATCH('/v1/incident-reports/{reportId}', {
    params: { path: { reportId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function fetchExamRegradeRequests(examId: string): Promise<RegradeRequestItem[]> {
  const { data, error } = await learningApi.GET('/v1/exams/{examId}/regrade-requests', {
    params: { path: { examId } },
  })
  if (error) throw error
  return data ?? []
}

export async function submitRegradeRequest(
  examId: string,
  body: CreateRegradeRequest,
): Promise<RegradeRequestItem> {
  const { data, error } = await learningApi.POST('/v1/exams/{examId}/regrade-requests', {
    params: { path: { examId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function updateRegradeRequest(
  requestId: string,
  body: UpdateRegradeRequest,
): Promise<RegradeRequestItem> {
  const { data, error } = await learningApi.PATCH('/v1/regrade-requests/{requestId}', {
    params: { path: { requestId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function fetchClassGradebook(classId: string): Promise<ClassGradebookResponse> {
  const { data, error } = await learningApi.GET('/v1/classes/{classId}/gradebook', {
    params: { path: { classId } },
  })
  if (error || !data) throw error
  return data
}

export async function fetchClassGradebookCsv(classId: string): Promise<string> {
  const { data, error } = await learningApi.GET('/v1/classes/{classId}/gradebook/csv', {
    params: { path: { classId } },
    parseAs: 'text',
  })
  if (error || typeof data !== 'string') throw error
  return data
}
