export function resolvePeriodKeyInTimeZone(
  periodType: 'MONTH' | 'QUARTER' | 'YEAR',
  timeZone?: string,
  referenceIso?: string,
): string {
  const parsedRef = referenceIso ? new Date(referenceIso) : new Date()
  const refDate = Number.isNaN(parsedRef.getTime()) ? new Date() : parsedRef
  const requestedZone = timeZone?.trim() || 'Asia/Shanghai'

  let parts: Intl.DateTimeFormatPart[]
  try {
    parts = new Intl.DateTimeFormat('en-US', {
      timeZone: requestedZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    }).formatToParts(refDate)
  }
  catch {
    parts = new Intl.DateTimeFormat('en-US', {
      timeZone: 'Asia/Shanghai',
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
    }).formatToParts(refDate)
  }

  const year = Number(parts.find((part) => part.type === 'year')?.value)
  const month = Number(parts.find((part) => part.type === 'month')?.value)
  if (periodType === 'YEAR') return String(year)
  if (periodType === 'MONTH') return `${year}-${String(month).padStart(2, '0')}`
  const quarter = Math.floor((month - 1) / 3) + 1
  return `${year}-Q${quarter}`
}
