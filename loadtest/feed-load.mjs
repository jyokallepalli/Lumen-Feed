// Tiny load test for the "For you" feed. No packages needed (Node 20+).
//   node loadtest/feed-load.mjs [seconds=15] [concurrency=32] [baseUrl=http://localhost:8080]
// Each virtual visitor asks for the first page, then sometimes the second, over and over.
// It reports requests per second, latency percentiles, errors, and where pages came from.

const seconds = Number(process.argv[2] ?? 15)
const concurrency = Number(process.argv[3] ?? 32)
const base = process.argv[4] ?? 'http://localhost:8080'

const latencies = []
const sources = {}
let errors = 0
let requests = 0
const stopAt = Date.now() + seconds * 1000

async function get(path) {
  const started = performance.now()
  try {
    const response = await fetch(base + path)
    const body = await response.json()
    latencies.push(performance.now() - started)
    requests++
    if (!response.ok) {
      errors++
      return null
    }
    sources[body.source] = (sources[body.source] ?? 0) + 1
    return body
  } catch {
    errors++
    requests++
    return null
  }
}

async function visitor() {
  while (Date.now() < stopAt) {
    const first = await get('/api/feed?limit=10')
    if (first?.nextCursor && Math.random() < 0.5) {
      await get(`/api/feed?limit=10&after=${encodeURIComponent(first.nextCursor)}`)
    }
  }
}

function percentile(sorted, p) {
  return sorted.length ? sorted[Math.min(sorted.length - 1, Math.floor((p / 100) * sorted.length))] : NaN
}

const probe = await get('/api/feed?limit=1')
if (!probe) {
  console.error(`Could not read ${base}/api/feed. Is the backend running?`)
  process.exit(1)
}
latencies.length = 0
requests = 0
delete sources[probe.source]
sources[probe.source] = 0

console.log(`Running ${concurrency} visitors for ${seconds}s against ${base} ...`)
const started = Date.now()
await Promise.all(Array.from({ length: concurrency }, visitor))
const elapsed = (Date.now() - started) / 1000

latencies.sort((a, b) => a - b)
const ms = (n) => `${n.toFixed(1)} ms`
console.log(`requests      ${requests}  (${(requests / elapsed).toFixed(0)} per second)`)
console.log(`errors        ${errors}`)
console.log(`latency p50   ${ms(percentile(latencies, 50))}`)
console.log(`latency p95   ${ms(percentile(latencies, 95))}`)
console.log(`latency p99   ${ms(percentile(latencies, 99))}`)
console.log(`pages from    ${JSON.stringify(sources)}`)
