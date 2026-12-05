export default function EmptyState({ title, detail }) {
  return (
    <div className="rounded-md border border-dashed border-line bg-panel px-4 py-8">
      <p className="text-sm font-medium text-text">{title}</p>
      {detail ? <p className="mt-1 max-w-2xl text-sm text-muted">{detail}</p> : null}
    </div>
  )
}
