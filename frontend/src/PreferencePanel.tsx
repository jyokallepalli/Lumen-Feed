import { useEffect, useRef, useState } from 'react'
import { fetchPrefs, savePrefs, type Prefs } from './api'

const DEFAULTS: Prefs = { recency: 50, popularity: 50, following: 60, discovery: 30 }

const SLIDERS: { key: keyof Prefs; label: string; help: string }[] = [
  { key: 'recency', label: 'New', help: 'Videos posted recently' },
  { key: 'popularity', label: 'Popular', help: 'Videos many people like' },
  { key: 'following', label: 'People I follow', help: 'Videos from people you follow' },
  { key: 'discovery', label: 'Discover', help: 'Videos from people you do not follow yet' },
]

type Props = { onChanged: () => void; onError: (message: string) => void }

/** Four sliders. Saves a moment after you stop moving one, then asks the feed to reload. */
export default function PreferencePanel({ onChanged, onError }: Props) {
  const [prefs, setPrefs] = useState<Prefs | null>(null)
  const dirty = useRef(false)

  useEffect(() => {
    fetchPrefs().then(setPrefs).catch((e) => onError((e as Error).message))
  }, [onError])

  useEffect(() => {
    if (!prefs || !dirty.current) return
    const timer = setTimeout(() => {
      dirty.current = false
      savePrefs(prefs)
        .then(onChanged)
        .catch((e) => onError((e as Error).message))
    }, 400)
    return () => clearTimeout(timer)
  }, [prefs, onChanged, onError])

  function change(next: Prefs) {
    dirty.current = true
    setPrefs(next)
  }

  if (!prefs) return null
  return (
    <section className="card tune">
      <h2>Tune your feed</h2>
      <p className="hint">Move a slider and the feed re-ranks. Every video explains its score.</p>
      {SLIDERS.map(({ key, label, help }) => (
        <label key={key}>
          <span>
            {label} <small>{help}</small>
          </span>
          <input
            type="range"
            min={0}
            max={100}
            step={5}
            value={prefs[key]}
            aria-label={label}
            onChange={(e) => change({ ...prefs, [key]: Number(e.target.value) })}
          />
          <output>{prefs[key]}</output>
        </label>
      ))}
      <button type="button" className="secondary" onClick={() => change(DEFAULTS)}>
        Reset to defaults
      </button>
    </section>
  )
}
