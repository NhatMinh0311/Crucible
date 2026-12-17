// Gọi runtime-api cho giao diện của M1 (spec 015). Kiểu sinh từ contracts/runtime-api.yaml.
import { runtimeApi } from '@/shell/api/client'
import type { components, operations } from '@/shell/api/generated/runtime'

type S = components['schemas']
export type Session = S['Session']
export type AdminSession = S['AdminSession']
export type Phase = S['Phase']
export type Priority = S['Priority']
export type Profile = S['Profile']
export type LabStatus = S['LabStatus']
export type ProfileCapacity = S['ProfileCapacity']
export type Reservation = S['Reservation']
export type ReservationCreate = S['ReservationCreate']
export type ResourceViolation = S['ResourceViolation']
export type TerminalTicket = S['TerminalTicket']
export type SessionCreate = S['SessionCreate']
export type ListSessionsQuery = NonNullable<operations['listSessions']['parameters']['query']>
export type CapacityWindowsQuery = operations['findCapacityWindows']['parameters']['query']

/** Phiên chưa kết thúc (CR-MOD-M1 mục 3). */
export const ACTIVE_PHASES: Phase[] = ['PENDING', 'PROVISIONING', 'READY', 'EXPIRING']
export const PROFILES: Profile[] = ['small', 'medium']
export const PRIORITIES: Priority[] = ['EXAM', 'PRACTICE', 'LAB_CI']

/** Lỗi API ném ra nguyên dạng Problem để ProblemAlert dịch theo `code`. */
function unwrap<T>(r: { data?: T; error?: unknown }): T {
  if (r.error !== undefined || r.data === undefined) throw r.error ?? {}
  return r.data
}

/** openapi-fetch ném lại lỗi của fetch khi không có phản hồi: đổi thành đối tượng rỗng để báo lỗi mạng (errors.network). */
async function send<T>(p: Promise<T>): Promise<T> {
  try {
    return await p
  } catch {
    throw {}
  }
}

const idempotencyKey = () => crypto.randomUUID()

export async function listSessions(query: ListSessionsQuery) {
  return unwrap(await send(runtimeApi.GET('/v1/sessions', { params: { query } })))
}

export async function getSession(sessionId: string) {
  return unwrap(await send(runtimeApi.GET('/v1/sessions/{sessionId}', { params: { path: { sessionId } } })))
}

export async function createSession(body: SessionCreate) {
  return unwrap(await send(runtimeApi.POST('/v1/sessions', { params: { header: { 'Idempotency-Key': idempotencyKey() } }, body })))
}

export async function extendSession(sessionId: string, minutes: number) {
  return unwrap(await send(runtimeApi.POST('/v1/sessions/{sessionId}/extend', { params: { path: { sessionId } }, body: { minutes } })))
}

export async function terminateSession(sessionId: string) {
  return unwrap(
    await send(runtimeApi.POST('/v1/sessions/{sessionId}/terminate', { params: { path: { sessionId } }, body: { reason: 'ADMIN' } })),
  )
}

export async function createTerminalTicket(sessionId: string) {
  return unwrap(await send(runtimeApi.POST('/v1/sessions/{sessionId}/terminal-tickets', { params: { path: { sessionId } } })))
}

export async function createViewTicket(sessionId: string, viewerUserId: string) {
  return unwrap(
    await send(runtimeApi.POST('/v1/sessions/{sessionId}/view-tickets', { params: { path: { sessionId } }, body: { viewerUserId } })),
  )
}

export async function getRecording(sessionId: string) {
  return unwrap(await send(runtimeApi.GET('/v1/sessions/{sessionId}/recording', { params: { path: { sessionId } } })))
}

export async function getLabStatus() {
  return unwrap(await send(runtimeApi.GET('/v1/lab')))
}

export async function listReservations(from: Date, to: Date) {
  return unwrap(await send(runtimeApi.GET('/v1/reservations', { params: { query: { from: from.toISOString(), to: to.toISOString() } } })))
}

export async function createReservation(body: ReservationCreate) {
  return unwrap(await send(runtimeApi.POST('/v1/reservations', { params: { header: { 'Idempotency-Key': idempotencyKey() } }, body })))
}

export async function resizeReservation(reservationId: string, body: { slots?: number; startsAt?: string; endsAt?: string }) {
  return unwrap(await send(runtimeApi.PATCH('/v1/reservations/{reservationId}', { params: { path: { reservationId } }, body })))
}

export async function cancelReservation(reservationId: string) {
  const r = await send(runtimeApi.DELETE('/v1/reservations/{reservationId}', { params: { path: { reservationId } } }))
  if (r.error !== undefined) throw r.error ?? {}
}

export async function findCapacityWindows(query: CapacityWindowsQuery) {
  return unwrap(await send(runtimeApi.GET('/v1/capacity/windows', { params: { query } })))
}

export async function listViolations(ownerUserId?: string) {
  return unwrap(await send(runtimeApi.GET('/v1/resource-violations', { params: { query: ownerUserId ? { ownerUserId } : {} } })))
}

export type QuotaAccount = S['QuotaAccount']
export type QuotaAccountPut = operations['putQuotaAccount']['requestBody']['content']['application/json']

export async function listQuotaAccounts(query: { rootOnly?: boolean; parentRef?: string }) {
  return unwrap(await send(runtimeApi.GET('/v1/quota-accounts', { params: { query } })))
}

export async function putQuotaAccount(quotaAccountRef: string, body: QuotaAccountPut) {
  return unwrap(await send(runtimeApi.PUT('/v1/quota-accounts/{quotaAccountRef}', { params: { path: { quotaAccountRef } }, body })))
}

// Phục vụ trình diễn M1 (spec 018).
export type ExecRequest = S['ExecRequest']
export type ExecResult = operations['execInSession']['responses']['200']['content']['application/json']
export type SessionEvent = S['SessionEvent']
export type SessionUsage = S['SessionUsage']
export type RenderedEnvironment = S['RenderedEnvironment']

export async function execInSession(sessionId: string, body: ExecRequest) {
  return unwrap(await send(runtimeApi.POST('/v1/sessions/{sessionId}/exec', { params: { path: { sessionId } }, body })))
}

export async function listSessionEvents(sessionId: string) {
  return unwrap(await send(runtimeApi.GET('/v1/sessions/{sessionId}/events', { params: { path: { sessionId } } })))
}

export async function getCapacity(query: { profile: Profile; from: string; to: string }) {
  return unwrap(await send(runtimeApi.GET('/v1/capacity', { params: { query } })))
}
