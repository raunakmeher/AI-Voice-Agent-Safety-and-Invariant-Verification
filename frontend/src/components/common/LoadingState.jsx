export default function LoadingState({ label = 'Loading records' }) {
  return (
    <div className="rounded-md border border-line bg-panel px-4 py-8 text-sm text-muted" role="status">
      {label}
    </div>
  )
}
