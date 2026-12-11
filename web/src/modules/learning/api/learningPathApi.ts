import { learningApi } from '@/shell/api/client'
import type { components } from '@/shell/api/generated/learning'

export type LearningPathResponse = components['schemas']['LearningPathResponse']
export type LearningPathItemView = components['schemas']['LearningPathItemView']
export type SaveLearningPathRequest = components['schemas']['SaveLearningPathRequest']
export type SaveLearningPathItemInput = components['schemas']['SaveLearningPathItemInput']
export type LearningAttemptResponse = components['schemas']['LearningAttemptResponse']
export type PublishedLabSummary = components['schemas']['PublishedLabSummary']

export async function fetchClassLearningPath(classId: string): Promise<LearningPathResponse> {
  const { data, error } = await learningApi.GET('/v1/classes/{classId}/learning-paths', {
    params: { path: { classId } },
  })
  if (error || !data) throw error
  return data
}

export async function saveClassLearningPath(classId: string, body: SaveLearningPathRequest): Promise<LearningPathResponse> {
  const { data, error } = await learningApi.PUT('/v1/classes/{classId}/learning-paths', {
    params: { path: { classId } },
    body,
  })
  if (error || !data) throw error
  return data
}

export async function startLearningPathAttempt(
  itemId: string,
  idempotencyKey?: string,
): Promise<LearningAttemptResponse> {
  const { data, error } = await learningApi.POST('/v1/learning-path-items/{itemId}/attempts', {
    params: {
      path: { itemId },
      header: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
    },
  })
  if (error || !data) throw error
  return data
}

export async function fetchAvailableLabs(): Promise<PublishedLabSummary[]> {
  const { data, error } = await learningApi.GET('/v1/published-labs')
  if (error) throw error
  return data ?? []
}
