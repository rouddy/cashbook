interface Props {
  categories: { id: number | null; name: string; color?: string }[]
  hidden: ReadonlySet<number | null>
  onChange: (hidden: Set<number | null>) => void
}

export default function CategoryFilter({ categories, hidden, onChange }: Props) {
  const selectedCount = categories.filter(({ id }) => !hidden.has(id)).length
  return (
    <details
      className="category-filter"
      onBlur={(e) => {
        if (!e.currentTarget.contains(e.relatedTarget)) e.currentTarget.open = false
      }}
      onKeyDown={(e) => {
        if (e.key === 'Escape' && e.currentTarget.open) {
          e.currentTarget.open = false
          e.currentTarget.querySelector('summary')?.focus()
        }
      }}
    >
      <summary className="btn sm">
        {selectedCount === categories.length ? '카테고리 전체' : `카테고리 ${selectedCount}개`}
        <span aria-hidden="true">▾</span>
      </summary>
      <div className="category-filter-menu" role="group" aria-label="표시할 카테고리">
        <button type="button" className="btn sm ghost" onClick={() => onChange(new Set())}>전체 선택</button>
        <button type="button" className="btn sm ghost" onClick={() => onChange(new Set(categories.map(({ id }) => id)))}>전체 해제</button>
        <div className="category-filter-options">
          {categories.map(({ id, name, color }) => (
            <label key={id ?? 'uncategorized'}>
              <input
                type="checkbox"
                checked={!hidden.has(id)}
                onChange={() => {
                  const next = new Set(hidden)
                  if (!next.delete(id)) next.add(id)
                  onChange(next)
                }}
              />
              {color && <i className="swatch" aria-hidden="true" style={{ background: color }} />}
              {name}
            </label>
          ))}
        </div>
      </div>
    </details>
  )
}
