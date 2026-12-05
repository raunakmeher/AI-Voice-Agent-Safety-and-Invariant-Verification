export default function ErrorState({ error, onRetry }) {
  const details = error?.fieldErrors ?? []
  return (
    <div className="rounded-md border border-critical/40 bg-panel px-4 py-4" role="alert">
      <p className="text-sm font-medium text-critical">The request could not be completed</p>
      <p className="mt-1 text-sm text-text">{error?.message || 'The backend is unavailable.'}</p>
      {error?.status ? (
        <p className="mt-1 font-mono text-xs text-muted">HTTP {error.status}</p>
      ) : null}
      {details.length > 0 ? (
        <ul className="mt-3 space-y-1 text-sm text-muted">
          {details.map((item) => (
            <li key={`${item.field}-${item.message}`}>
              {item.field}: {item.message}
            </li>
          ))}
        </ul>
      ) : null}
      {onRetry ? (
        <button
          type="button"
          onClick={onRetry}
          className="mt-3 rounded-md border border-line px-3 py-1.5 text-sm text-text hover:bg-panel-2"
        >
          Try again
        </button>
      ) : null}
    </div>
  )
}
