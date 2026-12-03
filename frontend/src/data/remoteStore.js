import { api, apiErrorMessage } from '../api/client.js'
import { toMillis, overlaps, conflicts, timeToMinutes, minutesToTime, roundUp30 } from '../utils/time.js'

export const MAX_PENDING = 3
export const MAX_DURATION_HOURS = 4
export const MIN_ADVANCE_HOURS = 24
export const MAX_ADVANCE_DAYS = 30
export const MAX_ROOM_NAME = 80

export const ROOM_TYPES = {
  CLASSROOM: 'Classroom',
  MEETING: 'Meeting room',
  ACTIVITY: 'Activity space',
}

export const db = { users: [], rooms: [], reservations: [], blocks: [], notifications: [], loaded: false, loadError: '' }
let version = 0
const listeners = new Set()
let refreshPromise = null

const emit = () => {
  version += 1
  listeners.forEach((listener) => listener())
}

export const subscribe = (listener) => {
  listeners.add(listener)
  return () => listeners.delete(listener)
}
export const getVersion = () => version

export async function refreshStore() {
  if (refreshPromise) return refreshPromise
  refreshPromise = api.get('/bootstrap').then(({ data }) => {
    db.users = data.users || []
    db.rooms = data.rooms || []
    db.reservations = data.reservations || []
    db.blocks = data.blocks || []
    db.notifications = data.notifications || []
    db.loaded = true
    db.loadError = ''
    emit()
    return db
  }).catch((error) => {
    db.loaded = true
    db.loadError = apiErrorMessage(error)
    emit()
    throw error
  }).finally(() => { refreshPromise = null })
  return refreshPromise
}

export function clearStore() {
  db.users = []
  db.rooms = []
  db.reservations = []
  db.blocks = []
  db.notifications = []
  db.loaded = false
  db.loadError = ''
  emit()
}

export const fullName = (user) => [user?.firstName, user?.middleName, user?.lastName].filter(Boolean).join(' ')
export const roomById = (id) => db.rooms.find((room) => room.roomId === id)
export const reservationById = (id) => db.reservations.find((reservation) => reservation.reservationId === id)
export const userById = (id) => db.users.find((user) => user.uid === id)
export const notificationsFor = (userId) => db.notifications.filter((notice) => notice.userId === userId)
export const pendingAccounts = () => db.users.filter((user) => user.accountStatus === 'PENDING')

export function availabilityLabel(room) {
  if (room?.availabilityLabel) return { label: room.availabilityLabel, free: Boolean(room.free) }
  return { label: room?.isActive ? 'Free now' : 'Unavailable', free: Boolean(room?.isActive) }
}

export function findApprovedConflict(roomId, startMillis, endMillis, excludeId = null) {
  const room = roomById(roomId)
  if (!room) return null
  return db.reservations.find((reservation) => reservation.roomId === roomId &&
    reservation.status === 'APPROVED' && reservation.reservationId !== excludeId &&
    conflicts(startMillis, endMillis, reservation.startMillis, reservation.endMillis, room.bufferMinutes)) || null
}

export function findBlockConflict(roomId, startMillis, endMillis) {
  return db.blocks.find((block) => block.roomId === roomId &&
    overlaps(startMillis, endMillis, toMillis(block.date, block.startTime), toMillis(block.date, block.endTime))) || null
}

export function overlappingPending(reservation) {
  const room = roomById(reservation.roomId)
  if (!room) return []
  return db.reservations.filter((other) => other.status === 'PENDING' &&
    other.reservationId !== reservation.reservationId && other.roomId === reservation.roomId &&
    conflicts(reservation.startMillis, reservation.endMillis, other.startMillis, other.endMillis, room.bufferMinutes))
}

export function buildSlots(room, date) {
  if (!room) return []
  const slots = []
  for (let start = timeToMinutes(room.openTime); start < timeToMinutes(room.closeTime); start += 60) {
    const startTime = minutesToTime(start)
    const endTime = minutesToTime(Math.min(start + 60, timeToMinutes(room.closeTime)))
    const startMs = toMillis(date, startTime)
    const endMs = toMillis(date, endTime)
    const block = findBlockConflict(room.roomId, startMs, endMs)
    const approved = db.reservations.find((r) => r.roomId === room.roomId && r.status === 'APPROVED' &&
      overlaps(startMs, endMs, r.startMillis, r.endMillis))
    const pending = db.reservations.find((r) => r.roomId === room.roomId && r.status === 'PENDING' &&
      overlaps(startMs, endMs, r.startMillis, r.endMillis))
    if (block) slots.push({ startTime, endTime, status: 'BLOCKED', detail: `Blocked - ${block.reason}` })
    else if (approved) slots.push({ startTime, endTime, status: 'TAKEN', detail: `Taken - ${approved.organization}` })
    else if (pending) slots.push({ startTime, endTime, status: 'PENDING', detail: `Pending - ${pending.organization}` })
    else slots.push({ startTime, endTime, status: 'AVAILABLE', detail: 'Available' })
  }
  return slots
}

export function suggestRooms(original, date, start, end, attendees, equipmentNeeded = []) {
  const startMs = toMillis(date, start)
  const endMs = toMillis(date, end)
  return db.rooms.filter((room) => room.roomId !== original.roomId && room.isActive && room.type === original.type &&
    room.capacity >= attendees && equipmentNeeded.every((item) => (room.equipment || []).includes(item)) &&
    !findBlockConflict(room.roomId, startMs, endMs) && !findApprovedConflict(room.roomId, startMs, endMs))
}

function save(method, path, body) {
  const request = method === 'post' ? api.post(path, body) : method === 'patch' ? api.patch(path, body) : api.get(path)
  return request.then(async () => { await refreshStore(); return null }).catch(apiErrorMessage)
}

export async function createRequest({ room, organization, date, start, end, attendees, purpose, equipment }) {
  const { data } = await api.post('/reservations', {
    roomId: room.roomId, date, startTime: start, endTime: end, attendees, purpose, organization, equipment,
  })
  await refreshStore()
  return data
}

export async function updateRequest(reservationId, { room, organization, date, start, end, attendees, purpose, equipment }) {
  const { data } = await api.patch(`/reservations/${reservationId}`, {
    roomId: room.roomId, date, startTime: start, endTime: end, attendees, purpose, organization, equipment,
  })
  await refreshStore()
  return data
}

export async function approve(reservationId, remarks = '') {
  return save('post', `/admin/reservations/${reservationId}/approve`, { remarks })
}
export async function reject(reservationId, remarks) {
  return save('post', `/admin/reservations/${reservationId}/reject`, { remarks })
}
export async function cancel(reservationId, user, reason = null) {
  const isAdmin = user?.role === 'ADMIN'
  return save('post', isAdmin ? `/admin/reservations/${reservationId}/cancel` : `/reservations/${reservationId}/cancel`,
    isAdmin ? { reason } : {})
}
export async function approveAccount(uid) {
  return save('post', `/admin/accounts/${uid}/approve`, {})
}
export async function rejectAccount(uid, remarks) {
  return save('post', `/admin/accounts/${uid}/reject`, { remarks })
}
export async function addRoom(room) {
  return save('post', '/admin/rooms', room)
}
export async function setRoomActive(roomId, active) {
  return save('patch', `/admin/rooms/${roomId}/active`, { active })
}
export async function blockWholeDay(room, date, reason) {
  return save('post', `/admin/rooms/${room.roomId}/blocks`, { date, reason })
}
export async function markNotificationRead(id) {
  return save('post', `/notifications/${id}/read`, {})
}
export async function markAllRead() {
  return save('post', '/notifications/read-all', {})
}

export async function checkReservation(body, excludeReservationId = null) {
  try {
    const { data } = await api.post('/reservations/check', body, {
      params: excludeReservationId ? { excludeReservationId } : {},
    })
    return data
  } catch (error) {
    return { ok: false, message: apiErrorMessage(error), alternatives: [] }
  }
}

export function nextStartAfter(endTime, bufferMinutes) {
  return minutesToTime(roundUp30(timeToMinutes(endTime) + bufferMinutes))
}
