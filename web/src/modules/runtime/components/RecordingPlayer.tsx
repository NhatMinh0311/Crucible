import * as AsciinemaPlayer from 'asciinema-player'
import 'asciinema-player/dist/bundle/asciinema-player.css'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { getRecording } from '../api/runtimeApi'

const RETRIES_404 = 5
const RETRY_DELAY_MS = 2000

/** Phát lại bản ghi asciicast của phiên đã kết thúc: phát, tạm dừng, tua, đổi tốc độ (spec 015 FR-018). */
export function RecordingPlayer({ sessionId }: { sessionId: string }) {
  const { t } = useTranslation('runtime')
  const host = useRef<HTMLDivElement>(null)
  // Đường dẫn có chữ ký hết hạn sau 5 phút: không làm mới, không giữ trong bộ nhớ đệm.
  const rec = useQuery({
    queryKey: ['recording', sessionId],
    queryFn: () => getRecording(sessionId),
    gcTime: 0,
    staleTime: Infinity,
    // Bản ghi được chốt sau khi phiên kết thúc, chậm hơn lúc giao diện thấy pha TERMINATED vài giây: 404 thì thử lại.
    retry: (count, err) => (err as ApiProblem).status === 404 && count < RETRIES_404,
    retryDelay: RETRY_DELAY_MS,
    refetchOnWindowFocus: false,
  })
  const url = rec.data?.url

  useEffect(() => {
    if (!url || !host.current) return
    const player = AsciinemaPlayer.create(url, host.current, {
      // Tải ngay khi mở: đường dẫn ký hết hạn sau 5 phút, không đợi người xem bấm phát.
      preload: true,
      fit: 'width',
      terminalFontFamily: '"IBM Plex Mono", monospace',
    })
    return () => player.dispose()
  }, [url])

  if (rec.isError) {
    const problem = rec.error as ApiProblem
    return (
      <div className="space-y-2">
        {problem.status === 404 ? (
          // Hết lượt thử mà vẫn 404: phiên không có đầu ra terminal, hoặc bản ghi đã quá thời hạn giữ.
          <p role="status" className="border border-rule bg-muted px-3 py-2 text-sm">{t('recording.notAvailable')}</p>
        ) : (
          <ProblemAlert problem={problem} ns="runtime" />
        )}
        <Button size="sm" variant="outline" onClick={() => void rec.refetch()}>{t('common.retry')}</Button>
      </div>
    )
  }
  if (rec.isPending)
    return (
      <p role="status" className="label-mono text-muted-foreground">
        {rec.failureCount > 0 ? t('recording.processing') : t('common.loading')}
      </p>
    )
  return <div ref={host} data-testid="recording-player" className="border border-rule bg-terminal" />
}
