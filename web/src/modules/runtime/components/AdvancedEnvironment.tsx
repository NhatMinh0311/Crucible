import { Plus, Trash2 } from 'lucide-react'
import { useEffect, useState } from 'react'
import { useTranslation } from 'react-i18next'
import { Button } from '@/shell/ui/button'
import { cn } from '@/shell/ui/cn'

/** Phần "Nâng cao" của phiên thử (spec 018 FR-010, phục vụ trình diễn): mạng, capability, tệp, setup, cpuIntensive. */
export type Advanced = {
  network: 'none' | 'mirror'
  netAdmin: boolean
  cpuIntensive: boolean
  files: { path: string; content: string; mode: string }[]
  setup: string
}

export const DEFAULT_ADVANCED: Advanced = { network: 'none', netAdmin: false, cpuIntensive: false, files: [], setup: '' }

const MAX_FILES = 20
const MAX_SETUP = 65536

/** Lỗi của phần nâng cao; rỗng khi hợp lệ. Đường dẫn tuyệt đối, quyền dạng bát phân 3–4 chữ số. */
export function advancedErrors(a: Advanced): string[] {
  const errs: string[] = []
  if (a.files.length > MAX_FILES) errs.push('files')
  if (a.files.some((f) => !f.path.startsWith('/') || !/^[0-7]{3,4}$/.test(f.mode))) errs.push('file')
  if (a.setup.length > MAX_SETUP) errs.push('setup')
  return errs
}

/** Phần environment ghép vào createSession; bỏ trường rỗng để thân yêu cầu giống bài lab tối giản. */
export function advancedEnvironment(a: Advanced) {
  return {
    network: a.network,
    cpuIntensive: a.cpuIntensive,
    ...(a.netAdmin ? { capabilities: ['NET_ADMIN' as const] } : {}),
    ...(a.files.length ? { files: a.files } : {}),
    ...(a.setup.trim() ? { setup: a.setup } : {}),
  }
}

export function AdvancedEnvironment({ value, onChange }: { value: Advanced; onChange: (v: Advanced) => void }) {
  const { t } = useTranslation('runtime')
  const field = 'h-9 w-full border border-rule bg-surface px-2 font-mono focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring'
  const set = (patch: Partial<Advanced>) => onChange({ ...value, ...patch })
  // Trạng thái đóng/mở do người dùng quyết; chỉ tự mở khi vừa xuất hiện lỗi (nút Tạo phiên bị khóa vì nó). Gán `open` theo
  // lỗi trực tiếp làm phần này đóng lại ngay khi gõ ký tự đầu hoặc xóa tệp (thuộc tính bị gỡ).
  const [open, setOpen] = useState(false)
  const hasErrors = advancedErrors(value).length > 0
  useEffect(() => {
    if (hasErrors) setOpen(true)
  }, [hasErrors])
  const setFile = (i: number, patch: Partial<Advanced['files'][number]>) =>
    set({ files: value.files.map((f, j) => (j === i ? { ...f, ...patch } : f)) })
  return (
    <details className="border border-rule px-3 py-2 text-sm" open={open} onToggle={(e) => setOpen(e.currentTarget.open)}>
      <summary className="label-mono cursor-pointer text-muted-foreground">{t('advanced.title')}</summary>
      <div className="mt-3 space-y-3">
        <p className="text-xs text-muted-foreground">{t('advanced.note')}</p>
        <label className="block space-y-1">
          <span className="label-mono block text-muted-foreground">{t('advanced.network')}</span>
          <select className={field} value={value.network} onChange={(e) => set({ network: e.target.value as Advanced['network'] })}>
            <option value="none">{t('advanced.networkNone')}</option>
            <option value="mirror">{t('advanced.networkMirror')}</option>
          </select>
        </label>
        <label className="flex items-center gap-2">
          <input type="checkbox" checked={value.netAdmin} onChange={(e) => set({ netAdmin: e.target.checked })} />
          {t('advanced.netAdmin')}
        </label>
        <label className="flex items-center gap-2">
          <input type="checkbox" checked={value.cpuIntensive} onChange={(e) => set({ cpuIntensive: e.target.checked })} />
          {t('advanced.cpuIntensive')}
        </label>
        <div className="space-y-2">
          <span className="label-mono block text-muted-foreground">{t('advanced.files', { max: MAX_FILES })}</span>
          {value.files.map((f, i) => {
            const bad = !f.path.startsWith('/') || !/^[0-7]{3,4}$/.test(f.mode)
            return (
              <div key={i} className={cn('space-y-1 border p-2', bad ? 'border-danger' : 'border-rule/60')}>
                <div className="flex gap-1">
                  <input className={field} aria-label={t('advanced.filePath', { n: i + 1 })} placeholder={t('advanced.pathPlaceholder')} value={f.path}
                    onChange={(e) => setFile(i, { path: e.target.value })} />
                  <input className={cn(field, 'w-20')} aria-label={t('advanced.fileMode', { n: i + 1 })} value={f.mode}
                    onChange={(e) => setFile(i, { mode: e.target.value })} />
                  <Button size="sm" variant="ghost" aria-label={t('advanced.removeFile', { n: i + 1 })}
                    onClick={() => set({ files: value.files.filter((_, j) => j !== i) })}>
                    <Trash2 className="size-4" aria-hidden />
                  </Button>
                </div>
                <textarea className="h-20 w-full border border-rule bg-surface p-2 font-mono text-xs" aria-label={t('advanced.fileContent', { n: i + 1 })}
                  value={f.content} onChange={(e) => setFile(i, { content: e.target.value })} />
              </div>
            )
          })}
          <Button size="sm" variant="outline" disabled={value.files.length >= MAX_FILES}
            onClick={() => set({ files: [...value.files, { path: '', content: '', mode: '0644' }] })}>
            <Plus className="size-4" aria-hidden />
            {t('advanced.addFile')}
          </Button>
        </div>
        <label className="block space-y-1">
          <span className="label-mono block text-muted-foreground">{t('advanced.setup')}</span>
          <textarea className={cn('h-24 w-full border bg-surface p-2 font-mono text-xs', value.setup.length > MAX_SETUP ? 'border-danger' : 'border-rule')}
            placeholder={t('advanced.setupPlaceholder')} value={value.setup} onChange={(e) => set({ setup: e.target.value })} />
        </label>
      </div>
    </details>
  )
}
