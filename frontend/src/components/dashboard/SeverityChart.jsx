import { Bar, BarChart, CartesianGrid, Cell, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'

import { isViolation, SEVERITIES } from '../../utils/status.js'

import { ChartFrame } from './ComplianceChart.jsx'

const colors = {
  CRITICAL: '#e35d6a',
  HIGH: '#e35d6a',
  MEDIUM: '#e0aa4b',
  LOW: '#6cb4f0',
  INFO: '#8ea0bd',
}

export default function SeverityChart({ runs }) {
  const findings = runs.flatMap((run) => run.results ?? []).filter(isViolation)
  const data = SEVERITIES.map((severity) => ({
    name: severity,
    count: findings.filter((finding) => finding.severity === severity).length,
  }))
  return (
    <ChartFrame title="Severity distribution" caption="Failed and warning findings only. Passing results are excluded.">
      <ResponsiveContainer width="100%" height={240}>
        <BarChart data={data} margin={{ top: 8, right: 8, left: 0, bottom: 0 }}>
          <CartesianGrid stroke="#2a3b57" vertical={false} />
          <XAxis dataKey="name" tick={{ fill: '#8ea0bd', fontSize: 12 }} />
          <YAxis allowDecimals={false} tick={{ fill: '#8ea0bd', fontSize: 12 }} width={32} />
          <Tooltip
            content={({ active, payload, label }) => active && payload?.length ? (
              <div className="rounded border border-line bg-ink px-2 py-1 text-xs">
                <p>{label}</p>
                <p className="font-mono">{payload[0].value}</p>
              </div>
            ) : null}
          />
          <Bar dataKey="count" radius={[3, 3, 0, 0]}>
            {data.map((entry) => (
              <Cell key={entry.name} fill={colors[entry.name]} />
            ))}
          </Bar>
        </BarChart>
      </ResponsiveContainer>
    </ChartFrame>
  )
}
