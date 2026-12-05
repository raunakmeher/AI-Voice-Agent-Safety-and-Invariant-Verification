export default function MetricCard({ label, value, detail }) {
  return (
    <article className="rounded-md border border-line bg-panel px-4 py-3">
      <p className="text-xs uppercase tracking-wide text-muted">{label}</p>
      <p className="mt-2 font-mono text-2xl text-text">{value == null ? '—' : format(value)}</p>
      {detail ? <p className="mt-1 text-xs text-muted">{detail}</p> : null}
    </article>
  )
}

function format(value) {
  if (typeof value !== 'number') {
    return value
  }
  return new Intl.NumberFormat().format(value)
}
