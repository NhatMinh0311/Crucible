// Giao diện của M3 Lớp học, lộ trình và thi. Chủ module sở hữu thư mục này (CR-DOC-07 mục 4).
import { GraduationCap } from 'lucide-react'
import type { RouteObject } from 'react-router'
import type { RouteHandle } from '@/shell/auth/RoleGate'
import type { NavItem } from '@/shell/navigation'
import { ClassListPage } from './pages/ClassListPage'
import { ClassDetailPage } from './pages/ClassDetailPage'
import { NotificationsPage } from './pages/NotificationsPage'
import { ExamLobbyPage } from './pages/ExamLobbyPage'
import { ExamMonitorPage } from './pages/ExamMonitorPage'
import { ExamIntegrityPage } from './pages/ExamIntegrityPage'
import { ExamResultPage } from './pages/ExamResultPage'

export const learningNav: NavItem[] = [{ to: '/classes', labelKey: 'learning:nav.classes', icon: GraduationCap, roles: ['STUDENT', 'INSTRUCTOR'] }]

export const learningRoutes: RouteObject[] = [
  { path: 'notifications', element: <NotificationsPage /> },
  { path: 'classes', handle: { roles: ['STUDENT', 'INSTRUCTOR'] } satisfies RouteHandle, element: <ClassListPage /> },
  { path: 'classes/:classId', handle: { roles: ['STUDENT', 'INSTRUCTOR'] } satisfies RouteHandle, element: <ClassDetailPage /> },
  { path: 'exams/:examId/lobby', handle: { roles: ['STUDENT', 'INSTRUCTOR'] } satisfies RouteHandle, element: <ExamLobbyPage /> },
  { path: 'exams/:examId/monitor', handle: { roles: ['STUDENT', 'INSTRUCTOR'] } satisfies RouteHandle, element: <ExamMonitorPage /> },
  { path: 'exams/:examId/integrity', handle: { roles: ['STUDENT', 'INSTRUCTOR'] } satisfies RouteHandle, element: <ExamIntegrityPage /> },
  { path: 'exams/:examId/result', handle: { roles: ['STUDENT', 'INSTRUCTOR'] } satisfies RouteHandle, element: <ExamResultPage /> },
]
