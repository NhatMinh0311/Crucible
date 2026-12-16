import { learningApi } from '@/shell/api/client'
import type { components } from '@/shell/api/generated/learning'

export type AssignmentItem = components['schemas']['AssignmentItem']
export type CreateAssignmentRequest = components['schemas']['CreateAssignmentRequest']
export type UpdateAssignmentRequest = components['schemas']['UpdateAssignmentRequest']
export type GrantAssignmentExtensionRequest = components['schemas']['GrantAssignmentExtensionRequest']
export type AssignmentExtensionItem = components['schemas']['AssignmentExtensionItem']
export type AssignmentCapacityWarning = components['schemas']['AssignmentCapacityWarning']
export type AssignmentMutationResponse = components['schemas']['AssignmentMutationResponse']
export type AssignmentAttemptResponse = components['schemas']['AssignmentAttemptResponse']
export type LatePolicy = components['schemas']['LatePolicy']

export async function fetchClassAssignments(classId: string): Promise<AssignmentItem[]> {
  const { data, error } = await learningApi.GET('/v1/classes/{classId}/assignments', {
    params: { path: { classId } },
  })
  if (error) throw error
  return data ?? []
}

export async function createClassAssignment(
  classId: string,
  body: CreateAssignmentRequest
): Promise<AssignmentMutationResponse> {
  const { data, error } = await learningApi.POST('/v1/classes/{classId}/assignments', {
    params: { path: { classId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function updateAssignment(
  assignmentId: string,
  body: UpdateAssignmentRequest
): Promise<AssignmentMutationResponse> {
  const { data, error } = await learningApi.PATCH('/v1/assignments/{assignmentId}', {
    params: { path: { assignmentId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function grantAssignmentExtension(
  assignmentId: string,
  body: GrantAssignmentExtensionRequest
): Promise<AssignmentExtensionItem> {
  const { data, error } = await learningApi.POST('/v1/assignments/{assignmentId}/extensions', {
    params: { path: { assignmentId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function startAssignmentAttempt(
  assignmentId: string,
  idempotencyKey?: string
): Promise<AssignmentAttemptResponse> {
  const { data, error } = await learningApi.POST('/v1/assignments/{assignmentId}/attempts', {
    params: {
      path: { assignmentId },
      header: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
    },
  })
  if (error || !data) throw error
  return data
}
