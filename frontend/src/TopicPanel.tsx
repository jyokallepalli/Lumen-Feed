import { useEffect, useState } from 'react'
import { clearTopic, fetchMyTopics, fetchPopularTopics, setTopic } from './api'

type Props = { onChanged: () => void; onError: (message: string) => void }

type Stage = 0 | 1 | -1

/** Topics are the tags written for videos. Each chip cycles: neutral, more of this, less of this. */
export default function TopicPanel({ onChanged, onError }: Props) {
  const [popular, setPopular] = useState<string[]>([])
  const [chosen, setChosen] = useState<Record<string, Stage>>({})
  const [loaded, setLoaded] = useState(false)

  useEffect(() => {
    Promise.all([fetchPopularTopics(), fetchMyTopics()])
      .then(([top, mine]) => {
        setPopular(top.map((t) => t.topic))
        setChosen(Object.fromEntries(mine.map((c) => [c.topic, c.weight])))
        setLoaded(true)
      })
      .catch((e) => onError((e as Error).message))
  }, [onError])

  async function cycle(topic: string) {
    const now = chosen[topic] ?? 0
    const next: Stage = now === 0 ? 1 : now === 1 ? -1 : 0
    try {
      if (next === 0) await clearTopic(topic)
      else await setTopic(topic, next)
      setChosen((c) => ({ ...c, [topic]: next }))
      onChanged()
    } catch (e) {
      onError((e as Error).message)
    }
  }

  if (!loaded) return null
  const topics = [...new Set([...popular, ...Object.keys(chosen)])].sort()
  if (topics.length === 0) return null
  return (
    <section className="card topics">
      <h2>Topics</h2>
      <p className="hint">Tap once for more of a topic, twice for less, three times to reset.</p>
      <div className="chips">
        {topics.map((topic) => {
          const stage = chosen[topic] ?? 0
          const label = stage === 1 ? 'more' : stage === -1 ? 'less' : 'neutral'
          return (
            <button
              key={topic}
              type="button"
              className={`chip topic ${label}`}
              aria-label={`${topic}: ${label}. Tap to change`}
              onClick={() => cycle(topic)}
            >
              {stage === 1 ? '+ ' : stage === -1 ? '− ' : ''}
              {topic}
            </button>
          )
        })}
      </div>
    </section>
  )
}
