import { useEffect, useState } from 'react'
import { fetchMetrics, type Metrics } from './api'

/** A few live totals from the server: what an operator would glance at. */
export default function StatusPanel() {
  const [metrics, setMetrics] = useState<Metrics | null>(null)
  const [error, setError] = useState('')

  useEffect(() => {
    fetchMetrics().then(setMetrics).catch((e) => setError((e as Error).message))
  }, [])

  if (error) return <p role="alert">{error}</p>
  if (!metrics) return <p className="hint">Loading…</p>
  const runs = metrics.workflowRuns
  const gateway = metrics.llm
  return (
    <div className="status">
      <dl>
        <dt>Accounts</dt>
        <dd>{metrics.users}</dd>
        <dt>Live videos</dt>
        <dd>{metrics.videos}</dd>
        <dt>Views counted</dt>
        <dd>{metrics.views}</dd>
        <dt>Comments</dt>
        <dd>{metrics.comments}</dd>
      </dl>
      <h3>Upload pipeline</h3>
      <dl>
        {Object.entries(runs).map(([name, n]) => (
          <div key={name} className="row">
            <dt>{name.toLowerCase()}</dt>
            <dd>{n}</dd>
          </div>
        ))}
      </dl>
      <h3>Language-model gateway</h3>
      <dl>
        {Object.entries(gateway).map(([name, n]) => (
          <div key={name} className="row">
            <dt>{name}</dt>
            <dd>{n}</dd>
          </div>
        ))}
      </dl>
    </div>
  )
}
