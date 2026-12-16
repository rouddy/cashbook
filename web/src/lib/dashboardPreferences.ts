import { useState } from 'react'

import { useQueryParam } from './month'

function readPreference(key: string): string | null {
  try {
    return window.localStorage.getItem(key)
  } catch {
    return null
  }
}

function writePreference(key: string, value: string) {
  try {
    window.localStorage.setItem(key, value)
  } catch {
    // 저장소가 차단되어도 화면에서는 선택을 바꿀 수 있다.
  }
}

export function useDashboardParam(
  userId: number,
  name: string,
  fallback: string,
  isValid: (value: string) => boolean,
): [string, (value: string) => void] {
  const key = `cashbook:dashboard:${userId}:${name}`
  const [param, setParam] = useQueryParam(name, '')
  const [saved, setSaved] = useState(() => readPreference(key))
  const value = isValid(param) ? param : saved !== null && isValid(saved) ? saved : fallback

  return [value, (next) => {
    writePreference(key, next)
    setSaved(next)
    setParam(next)
  }]
}

export function useHiddenCategories(userId: number, chart: 'daily' | 'history', ledgerId: number | null) {
  const key = `cashbook:dashboard:${userId}:${chart}:${ledgerId ?? 'all'}`
  const [hidden, setHidden] = useState(() => {
    try {
      const ids: unknown = JSON.parse(readPreference(key) ?? '[]')
      if (Array.isArray(ids)) {
        return new Set(ids.filter((id): id is number | null => id === null || (typeof id === 'number' && Number.isSafeInteger(id))))
      }
    } catch {
      // 읽을 수 없는 값이면 전체 카테고리를 표시한다.
    }
    return new Set<number | null>()
  })

  return [hidden, (next: Set<number | null>) => {
    writePreference(key, JSON.stringify([...next]))
    setHidden(next)
  }] as const
}
