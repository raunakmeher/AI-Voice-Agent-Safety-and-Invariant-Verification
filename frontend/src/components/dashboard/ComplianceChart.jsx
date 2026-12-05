import { Bar, BarChart, CartesianGrid, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'

import { AUDIT_STATUSES } from '../../utils/status.js'

const colors = {
  COMPLIANT: '#3dbe86',
  NON_COMPLIANT: '#e35d6a',
  REQUIRES_REVIEW: '#e0aa4b',
  INCOMPLETE: '#6cb4f0',
}

export default function ComplianceChart({ runs }) {
  const data = AUDIT_STATUSES.map((status) => ({
    name: status.replaceAll('_', ' '),
    status,
    count: runs.filter((run) => run.auditStatus === status).length,
  }))
  return (
    <ChartFrame title="Compliance distribution" caption="Latest audit status for calls opened in this browser session.">
      <ResponsiveContainer width="100%" height={240}>
        <BarChart data={data} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
          <CartesianGrid stroke="#2a3b57" vertical={false} />
          <XAxis dataKey="name" tick={{ fill: '#8ea0bd', fontSize: 11 }} interval={0} angle={-18} height={56} />
          <YAxis allowDecimals={false} tick={{ fill: '#8ea0bd', fontSize: 12 }} width={32} />
          <Tooltip content={<DarkTooltip />} />
          <Bar dataKey="count" radius={[3, 3, 0, 0]}>
            {data.map((entry) => (
              <Cell key={entry.status} fill={colors[entry.status]} />
            ))}
          </Bar>
        </BarChart>
      </ResponsiveContainer>
    </ChartFrame>
  )
}

export function ChartFrame({ title, caption, children }) {
  return (
    <section className="rounded-md border border-line bg-panel p-4">
      <h2 className="text-sm font-medium">{title}</h2>
      <p className="mt-1 text-xs text-muted">{caption}</p>
      <div className="mt-3">{children}</div>
    </section>
  )
}

function DarkTooltip({ active, payload, label }) {
  if (!active || !payload?.length) {
    return null
  }
  return (
    <div className="rounded border border-line bg-ink px-2 py-1 text-xs">
      <p>{label}</p>
      <p className="font-mono">{payload[0].value}</p>
    </div>
  )
}
