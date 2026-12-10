import { useState, type KeyboardEvent } from 'react'

import { compactWon, won } from '../../lib/format'
import { niceScale, useWidth } from './useWidth'

interface Segment {
  name: string
  value: number
  color: string
}

interface Column {
  label: string
  title: string
  total: number
  segments: Segment[]
  detail?: string
}

interface Props {
  columns: Column[]
  highlight: number
  reference?: { value: number; label: string }
  ariaLabel: string
  onSelect: (i: number) => void
}

const M = { top: 24, right: 12, bottom: 24, left: 52 }
const HEIGHT = 320

/** 양수와 음수는 0선을 기준으로 각각 쌓는다. */
export default function ColumnChart({ columns, highlight, reference, ariaLabel, onSelect }: Props) {
  const [ref, width] = useWidth<HTMLDivElement>()
  const [hover, setHover] = useState<number | null>(null)
  const [segment, setSegment] = useState<Segment | null>(null)
  const plotW = Math.max(10, width - M.left - M.right)
  const plotH = HEIGHT - M.top - M.bottom

  const stacks = columns.map(({ segments }) => {
    let positive = 0
    let negative = 0
    const layers = segments.map((s) => {
      const start = s.value > 0 ? positive : negative
      const end = start + s.value
      if (s.value > 0) positive = end
      else negative = end
      return { ...s, start, end }
    })
    return { layers, positive, negative }
  })
  const high = Math.max(0, reference?.value ?? 0, ...stacks.map((s) => s.positive))
  const low = Math.min(0, reference?.value ?? 0, ...stacks.map((s) => s.negative))
  const step = Math.max(1, niceScale(high - low).step)
  const firstTick = Math.floor(low / step)
  const lastTick = high === low ? 1 : Math.ceil(high / step)
  const ticks = Array.from({ length: lastTick - firstTick + 1 }, (_, i) => (firstTick + i) * step)

  const y = (v: number) => M.top + ((lastTick - v / step) / (lastTick - firstTick)) * plotH
  const band = plotW / Math.max(1, columns.length)
  const barW = Math.min(32, Math.max(1, band - 6))
  const cx = (i: number) => M.left + band * (i + 0.5)
  const labelEvery = Math.max(1, Math.ceil(34 / band))

  const clearHover = () => {
    setHover(null)
    setSegment(null)
  }
  const select = (i: number) => {
    clearHover()
    onSelect(i)
  }
  const onKey = (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.key === 'ArrowRight') setHover((h) => Math.min(columns.length - 1, (h ?? -1) + 1))
    else if (e.key === 'ArrowLeft') setHover((h) => Math.max(0, (h ?? columns.length) - 1))
    else if (e.key === 'Escape') setHover(null)
    else if (e.key === 'Enter' && hover != null) select(hover)
    else return
    setSegment(null)
    e.preventDefault()
  }

  const active = hover == null ? undefined : columns[hover]
  return (
    <div ref={ref} className="chart" tabIndex={0} role="img" aria-label={ariaLabel} onKeyDown={onKey} onBlur={clearHover}>
      <svg height={HEIGHT} viewBox={`0 0 ${width} ${HEIGHT}`} aria-hidden="true">
        {ticks.map((t) => (
          <g key={t}>
            <line className={t === 0 ? 'axis-line' : 'grid-line'} x1={M.left} x2={M.left + plotW} y1={y(t)} y2={y(t)} />
            <text className="tick-label" x={M.left - 8} y={y(t) + 4} textAnchor="end">
              {compactWon(t)}
            </text>
          </g>
        ))}
        {stacks.map(({ layers, positive }, i) => (
          <g
            key={columns[i].title}
            onPointerEnter={() => setHover(i)}
            onPointerLeave={clearHover}
            onClick={() => select(i)}
            style={{ cursor: 'pointer' }}
          >
            <rect x={cx(i) - band / 2} y={M.top} width={band} height={plotH} fill="transparent" />
            {layers.map(({ name, value, color, start, end }, j) => {
              const top = y(Math.max(start, end))
              const height = y(Math.min(start, end)) - top
              return (
                <rect
                  key={j}
                  x={cx(i) - barW / 2}
                  y={top}
                  width={barW}
                  height={height}
                  fill={color}
                  fillOpacity={i === highlight || i === hover ? 1 : 0.68}
                  stroke="var(--surface-chart)"
                  strokeWidth={Math.min(1, height / 2)}
                  onPointerEnter={() => setSegment({ name, value, color })}
                  onPointerLeave={() => setSegment(null)}
                />
              )
            })}
            {i === highlight && (
              <text className="end-label" x={cx(i)} y={y(positive) - 6} textAnchor="middle">
                {compactWon(columns[i].total)}
              </text>
            )}
          </g>
        ))}
        {reference && (
          <g pointerEvents="none">
            <line x1={M.left} x2={M.left + plotW} y1={y(reference.value)} y2={y(reference.value)} stroke="var(--series-context)" strokeWidth={2} />
            <text className="tick-label" x={M.left + 4} y={y(reference.value) - 4}>
              {reference.label} {compactWon(reference.value)}
            </text>
          </g>
        )}
        {columns.map(({ label, title }, i) =>
          (i - highlight) % labelEvery === 0 && (
            <text
              key={title}
              className={i === highlight ? 'tick-label selected-tick' : 'tick-label'}
              x={cx(i)}
              y={HEIGHT - 6}
              textAnchor="middle"
            >
              {label}
            </text>
          ),
        )}
      </svg>
      {hover != null && active && (
        <div className="chart-tooltip stack-tooltip" style={{ left: Math.min(cx(hover), Math.max(0, width - 240)), top: 0 }}>
          <div className="tt-title">{active.title}</div>
          <div className="tt-row">
            <span className="tt-name">합계</span>
            <span className="tt-value">{won(active.total)}원</span>
          </div>
          {segment && (
            <div className="tt-row">
              <i className="swatch" style={{ background: segment.color }} />
              <span className="tt-name">{segment.name}</span>
              <span className="tt-value">{won(segment.value)}원</span>
            </div>
          )}
          {active.detail && <div className="tt-name">{active.detail}</div>}
        </div>
      )}
    </div>
  )
}
