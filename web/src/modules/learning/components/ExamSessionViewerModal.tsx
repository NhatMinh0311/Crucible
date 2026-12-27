import { FitAddon } from '@xterm/addon-fit'
import { Terminal as XTerm } from '@xterm/xterm'
import '@xterm/xterm/css/xterm.css'
import * as AsciinemaPlayer from 'asciinema-player'
import 'asciinema-player/dist/bundle/asciinema-player.css'
import { Eye, PlayCircle, RefreshCw, X } from 'lucide-react'
import { useCallback, useEffect, useRef, useState } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  createExamParticipantViewTicket,
  fetchAttemptRecording,
  type AttemptRecordingResponse,
} from '../api/examApi'

export type SessionViewerMode =
  | { kind: 'live'; examId: string; userId: string; studentName: string }
  | { kind: 'recording'; attemptId: string; studentName: string }

interface ExamSessionViewerModalProps {
  mode: SessionViewerMode
  onClose: () => void
}

/**
 * Màn hình SCR-28: Xem trực tiếp terminal chỉ đọc qua vé VIEW hoặc phát lại bản ghi asciicast
 * (L07, L08, AC-L2.5, AC-L2.9, BR-M3.11).
 */
export function ExamSessionViewerModal({ mode, onClose }: ExamSessionViewerModalProps) {
  const { t } = useTranslation('learning')
  const liveHostRef = useRef<HTMLDivElement>(null)
  const recHostRef = useRef<HTMLDivElement>(null)

  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<ApiProblem | null>(null)
  const [liveStatus, setLiveStatus] = useState<'connecting' | 'connected' | 'disconnected'>('connecting')
  const [recording, setRecording] = useState<AttemptRecordingResponse | null>(null)
  const [reloadTick, setReloadTick] = useState(0)

  const retry = useCallback(() => {
    setReloadTick((v) => v + 1)
  }, [])

  // Chế độ xem trực tiếp chỉ đọc (SCR-28 Live View)
  useEffect(() => {
    if (mode.kind !== 'live') return
    let disposed = false
    let ws: WebSocket | null = null
    let term: XTerm | null = null

    async function connectLive() {
      if (mode.kind !== 'live') return
      setLoading(true)
      setError(null)
      setLiveStatus('connecting')
      try {
        const ticketResp = await createExamParticipantViewTicket(mode.examId, mode.userId)
        if (disposed) return
        setLoading(false)

        if (liveHostRef.current) {
          term = new XTerm({
            disableStdin: true,
            cursorBlink: false,
            fontFamily: '"IBM Plex Mono", monospace',
            fontSize: 13,
          })
          const fit = new FitAddon()
          term.loadAddon(fit)
          term.open(liveHostRef.current)
          try {
            fit.fit()
          } catch {
            // Bỏ qua trong môi trường jsdom không có kích thước khung thật
          }
        }

        const wsUrl = ticketResp.wsUrl.startsWith('ws')
          ? ticketResp.wsUrl
          : `${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}${ticketResp.wsUrl}`

        ws = new WebSocket(wsUrl)
        ws.binaryType = 'arraybuffer'
        ws.onopen = () => {
          if (!disposed) setLiveStatus('connected')
        }
        ws.onmessage = (ev) => {
          if (disposed || !term) return
          if (typeof ev.data === 'string') {
            term.write(ev.data)
          } else if (ev.data instanceof ArrayBuffer) {
            term.write(new Uint8Array(ev.data))
          }
        }
        ws.onclose = () => {
          if (!disposed) setLiveStatus('disconnected')
        }
      } catch (err) {
        if (!disposed) {
          setLoading(false)
          setError(err as ApiProblem)
        }
      }
    }

    void connectLive()
    return () => {
      disposed = true
      ws?.close()
      term?.dispose()
    }
  }, [mode, reloadTick])

  // Chế độ phát lại bản ghi asciicast (SCR-28 Recording Playback)
  useEffect(() => {
    if (mode.kind !== 'recording') return
    let disposed = false
    let player: { dispose: () => void } | null = null

    async function loadRecording() {
      if (mode.kind !== 'recording') return
      setLoading(true)
      setError(null)
      setRecording(null)
      try {
        const rec = await fetchAttemptRecording(mode.attemptId)
        if (disposed) return
        setRecording(rec)
        setLoading(false)
        if (recHostRef.current && rec.url) {
          player = AsciinemaPlayer.create(rec.url, recHostRef.current, {
            preload: true,
            fit: 'width',
            terminalFontFamily: '"IBM Plex Mono", monospace',
          })
        }
      } catch (err) {
        if (!disposed) {
          setLoading(false)
          setError(err as ApiProblem)
        }
      }
    }

    void loadRecording()
    return () => {
      disposed = true
      player?.dispose()
    }
  }, [mode, reloadTick])

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/50 p-4"
      role="dialog"
      aria-modal="true"
      data-testid="scr-28-viewer"
    >
      <div className="flex w-full max-w-4xl flex-col border border-rule bg-surface">
        <div className="flex items-center justify-between border-b border-rule px-5 py-3">
          <div className="space-y-0.5">
            <div className="flex items-center gap-2">
              <span className="border border-rule px-1.5 py-0.5 font-mono text-[11px] font-semibold text-muted-foreground">
                {t('exams.viewer.screenCode')}
              </span>
              {mode.kind === 'live' ? (
                <Eye className="size-4 text-primary" />
              ) : (
                <PlayCircle className="size-4 text-primary" />
              )}
              <h2 className="font-display text-base font-bold tracking-tight">
                {mode.kind === 'live'
                  ? t('exams.viewer.liveTitle')
                  : t('exams.viewer.recordingTitle')}
              </h2>
            </div>
            <p className="font-mono text-xs text-muted-foreground">
              {t('exams.viewer.studentLabel', { name: mode.studentName })}
            </p>
          </div>
          <Button variant="outline" size="sm" onClick={onClose}>
            <X className="size-4" />
            {t('exams.viewer.close')}
          </Button>
        </div>

        <div className="space-y-3 p-5">
          {mode.kind === 'live' && (
            <div className="border border-rule bg-muted px-3 py-2 font-mono text-xs text-muted-foreground">
              {t('exams.viewer.readOnlyBanner')}
            </div>
          )}

          {error && (
            <div className="space-y-2">
              {mode.kind === 'recording' && error.status === 404 ? (
                <p role="status" className="border border-rule bg-muted px-3 py-2 text-sm">
                  {t('exams.viewer.recordingNotAvailable')}
                </p>
              ) : (
                <ProblemAlert problem={error} ns="learning" />
              )}
              <Button variant="outline" size="sm" onClick={retry}>
                <RefreshCw className="size-3.5" />
                {t('exams.viewer.retry')}
              </Button>
            </div>
          )}

          {loading && !error && (
            <p role="status" className="font-mono text-xs text-muted-foreground">
              {mode.kind === 'live'
                ? t('exams.viewer.connecting')
                : t('exams.viewer.loadingRecording')}
            </p>
          )}

          {mode.kind === 'live' && !error && (
            <div className="space-y-2">
              <div className="font-mono text-xs text-muted-foreground">
                {liveStatus === 'connected'
                  ? t('exams.viewer.connected')
                  : liveStatus === 'disconnected'
                    ? t('exams.viewer.disconnected')
                    : t('exams.viewer.connecting')}
              </div>
              <div
                ref={liveHostRef}
                data-testid="live-terminal-host"
                className="min-h-[360px] w-full border border-rule bg-terminal p-2"
              />
            </div>
          )}

          {mode.kind === 'recording' && !error && (
            <div className="space-y-2">
              {recording && (
                <div className="font-mono text-xs text-muted-foreground">
                  {t('exams.viewer.durationLabel', { seconds: recording.durationSeconds })}
                </div>
              )}
              <div
                ref={recHostRef}
                data-testid="recording-player-host"
                className="min-h-[320px] w-full border border-rule bg-terminal"
              />
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
