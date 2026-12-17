import * as AsciinemaPlayer from 'asciinema-player'
import 'asciinema-player/dist/bundle/asciinema-player.css'
import { useQuery } from '@tanstack/react-query'
import { useEffect, useRef } from 'react'
import { useTranslation } from 'react-i18next'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import { getRecording } from '../api/runtimeApi'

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
    retry: false,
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

  // Bản ghi có sau khi phiên kết thúc và phần đệm được đẩy lên kho (404 trong vài giây đầu): cho thử lại.
  if (rec.isError)
    return (
      <div className="space-y-2">
        <ProblemAlert problem={rec.error as ApiProblem} ns="runtime" />
        <Button size="sm" variant="outline" onClick={() => void rec.refetch()}>{t('common.retry')}</Button>
      </div>
    )
  if (rec.isPending) return <p className="label-mono text-muted-foreground">{t('common.loading')}</p>
  return <div ref={host} data-testid="recording-player" className="border border-rule bg-terminal" />
}
