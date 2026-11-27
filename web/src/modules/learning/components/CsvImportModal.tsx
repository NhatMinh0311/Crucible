import { useState, type ChangeEvent } from 'react'
import { useTranslation } from 'react-i18next'
import { Upload, AlertTriangle, CheckCircle, X } from 'lucide-react'
import type { ApiProblem } from '@/shell/i18n/problem'
import { Button } from '@/shell/ui/button'
import { Card, CardTitle } from '@/shell/ui/card'
import { ProblemAlert } from '@/shell/ui/problem-alert'
import {
  previewCsvMembers,
  importCsvMembers,
  type CsvPreviewResponse,
  type CsvRowError,
} from '../api/classApi'

const MAX_CSV_FILE_BYTES = 2 * 1024 * 1024

interface Props {
  classId: string
  isOpen: boolean
  onClose: () => void
  onSuccess: (importedCount: number) => void
}

export function CsvImportModal({ classId, isOpen, onClose, onSuccess }: Props) {
  const { t } = useTranslation(['learning', 'shell'])
  const [file, setFile] = useState<File | null>(null)
  const [preview, setPreview] = useState<CsvPreviewResponse | null>(null)
  const [skipErrors, setSkipErrors] = useState(false)
  const [loading, setLoading] = useState(false)
  const [errorProblem, setErrorProblem] = useState<ApiProblem | null>(null)

  if (!isOpen) return null

  const handleFileChange = (e: ChangeEvent<HTMLInputElement>) => {
    if (e.target.files && e.target.files[0]) {
      const selected = e.target.files[0]
      setFile(selected)
      setPreview(null)
      setSkipErrors(false)
      if (selected.size > MAX_CSV_FILE_BYTES) {
        setErrorProblem({ status: 413, code: 'PAYLOAD_TOO_LARGE' })
      } else {
        setErrorProblem(null)
      }
    }
  }

  const handlePreview = async () => {
    if (!file) return
    if (file.size > MAX_CSV_FILE_BYTES) {
      setErrorProblem({ status: 413, code: 'PAYLOAD_TOO_LARGE' })
      return
    }
    setLoading(true)
    setErrorProblem(null)
    try {
      const res = await previewCsvMembers(classId, file)
      setPreview(res)
      setSkipErrors(false)
    } catch (err: unknown) {
      setErrorProblem(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setLoading(false)
    }
  }

  const handleCommit = async () => {
    if (!file) return
    if (file.size > MAX_CSV_FILE_BYTES) {
      setErrorProblem({ status: 413, code: 'PAYLOAD_TOO_LARGE' })
      return
    }
    setLoading(true)
    setErrorProblem(null)
    try {
      const res = await importCsvMembers(classId, file, skipErrors)
      onSuccess(res.importedCount)
      onClose()
    } catch (err: unknown) {
      setErrorProblem(typeof err === 'object' && err ? (err as ApiProblem) : {})
    } finally {
      setLoading(false)
    }
  }

  const formatFieldName = (field: CsvRowError['field']) => {
    switch (field) {
      case 'student_id':
        return t('learning:common.studentId')
      case 'full_name':
        return t('learning:common.fullName')
      case 'email':
        return t('learning:common.email')
      default:
        return field
    }
  }

  const formatRowError = (err: CsvRowError) => {
    return t(`learning:csv.rowErrors.${err.code}`, { value: err.value ?? '' })
  }

  const canCommit = Boolean(
    preview && preview.validRows > 0 && (preview.errorRows === 0 || skipErrors),
  )

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4">
      <Card className="w-full max-w-2xl bg-surface border-rule max-h-[90vh] overflow-y-auto">
        <div className="flex items-center justify-between border-b border-rule pb-3">
          <CardTitle>{t('learning:csv.title')}</CardTitle>
          <button onClick={onClose} className="text-muted-foreground hover:text-foreground">
            <X className="size-5" />
          </button>
        </div>

        <div className="mt-4 space-y-4">
          <label className="flex flex-col items-center justify-center border-2 border-dashed border-rule p-6 hover:bg-accent/40 cursor-pointer">
            <Upload className="size-8 text-primary mb-2" />
            <span className="text-sm font-medium">{file ? file.name : t('learning:csv.dragDrop')}</span>
            <input type="file" accept=".csv" onChange={handleFileChange} className="hidden" />
          </label>

          {errorProblem && <ProblemAlert problem={errorProblem} ns="learning" />}

          {file && !preview && (
            <div className="flex justify-end gap-2">
              <Button variant="outline" onClick={onClose}>{t('learning:classes.cancel')}</Button>
              <Button variant="primary" disabled={loading} onClick={handlePreview}>
                {t('learning:csv.preview')}
              </Button>
            </div>
          )}

          {preview && (
            <div className="space-y-4">
              <div className="flex flex-wrap items-center gap-4 text-sm font-mono">
                <span className="flex items-center gap-1.5 text-success">
                  <CheckCircle className="size-4" />
                  {t('learning:csv.valid')}: {preview.validRows} / {preview.totalRows}
                </span>
                <span className="text-xs text-muted-foreground">
                  ({t('learning:csv.newRows')}: {preview.newRows} · {t('learning:csv.updatedRows')}: {preview.updatedRows})
                </span>
                {preview.errorRows > 0 && (
                  <span className="flex items-center gap-1.5 text-danger font-bold">
                    <AlertTriangle className="size-4" />
                    {t('learning:csv.errors')}: {preview.errorRows}
                  </span>
                )}
              </div>

              {preview.validStudents.length > 0 && (
                <div className="border border-rule bg-background p-3 max-h-48 overflow-y-auto">
                  <table className="w-full text-xs font-mono">
                    <thead>
                      <tr className="border-b border-rule text-left text-muted-foreground">
                        <th className="pb-1">{t('learning:csv.line')}</th>
                        <th className="pb-1">{t('learning:common.studentId')}</th>
                        <th className="pb-1">{t('learning:common.fullName')}</th>
                        <th className="pb-1">{t('learning:common.email')}</th>
                        <th className="pb-1">{t('learning:csv.action')}</th>
                      </tr>
                    </thead>
                    <tbody>
                      {preview.validStudents.map((row) => (
                        <tr key={row.line} className="border-b border-rule/40">
                          <td className="py-1">{row.line}</td>
                          <td className="py-1 font-bold">{row.studentId}</td>
                          <td className="py-1 font-sans">{row.fullName}</td>
                          <td className="py-1 text-muted-foreground">{row.email}</td>
                          <td className="py-1">
                            <span
                              className={`inline-block px-1.5 py-0.5 border text-[11px] font-bold ${
                                row.action === 'UPDATE'
                                  ? 'border-signal text-signal'
                                  : 'border-primary text-primary'
                              }`}
                            >
                              {row.action === 'UPDATE'
                                ? t('learning:csv.actionUpdate')
                                : t('learning:csv.actionCreate')}
                            </span>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}

              {preview.errors.length > 0 && (
                <div className="border border-signal bg-signal-soft/20 p-3 max-h-48 overflow-y-auto">
                  <table className="w-full text-xs font-mono">
                    <thead>
                      <tr className="border-b border-signal/40 text-left">
                        <th className="pb-1">{t('learning:csv.line')}</th>
                        <th className="pb-1">{t('learning:csv.field')}</th>
                        <th className="pb-1">{t('learning:csv.message')}</th>
                      </tr>
                    </thead>
                    <tbody>
                      {preview.errors.map((err, idx) => (
                        <tr key={idx} className="border-b border-signal/20">
                          <td className="py-1">{err.line}</td>
                          <td className="py-1">{formatFieldName(err.field)}</td>
                          <td className="py-1">{formatRowError(err)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}

              {preview.errorRows > 0 && preview.validRows > 0 && (
                <label className="flex items-center gap-2 text-xs font-mono cursor-pointer">
                  <input
                    type="checkbox"
                    checked={skipErrors}
                    onChange={(e) => setSkipErrors(e.target.checked)}
                    className="size-4 accent-primary"
                  />
                  <span>{t('learning:csv.skipErrors')}</span>
                </label>
              )}

              <div className="flex justify-end gap-2 pt-2">
                <Button variant="outline" onClick={onClose}>{t('learning:classes.cancel')}</Button>
                <Button
                  variant="primary"
                  disabled={loading || !canCommit}
                  onClick={handleCommit}
                >
                  {t('learning:csv.commit')}
                </Button>
              </div>
            </div>
          )}
        </div>
      </Card>
    </div>
  )
}
