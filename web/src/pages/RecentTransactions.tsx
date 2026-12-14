import { useEffect } from 'react'
import { useSearchParams } from 'react-router-dom'

import { useGql, useRefData } from '../api/hooks'
import { RECENT_TRANSACTIONS_QUERY } from '../api/queries'
import type { TransactionPage } from '../api/types'
import { ErrorBox, Loading, Panel } from '../components/Common'
import TransactionGrid, { type GridColumn } from '../components/TransactionGrid'
import { won } from '../lib/format'

const PAGE_SIZE = 30
const COLUMNS: GridColumn[] = ['createdAt', 'date', 'description', 'amount', 'ledger', 'category', 'paymentMethod', 'memo']

export default function RecentTransactions() {
  const [params, setParams] = useSearchParams()
  const autoOnly = params.get('auto') === '1'
  const uncategorizedOnly = params.get('uncategorized') === '1'
  const requestedPage = Number(params.get('page') ?? 1)
  const page = Number.isInteger(requestedPage) && requestedPage >= 1 && requestedPage * PAGE_SIZE <= 2_147_483_647
    ? requestedPage
    : 1
  const offset = (page - 1) * PAGE_SIZE
  const filter = {
    statuses: ['CONFIRMED'],
    source: autoOnly ? 'API' : null,
    uncategorized: uncategorizedOnly || null,
  }
  const reference = useRefData()
  const { ref } = reference
  const recent = useGql<{ transactions: Pick<TransactionPage, 'items' | 'totalCount'> }>(
    ['recentTransactions', filter, offset],
    RECENT_TRANSACTIONS_QUERY,
    { filter, offset, limit: PAGE_SIZE },
    { enabled: !!ref, placeholderData: undefined },
  )
  const result = recent.data?.transactions
  const pageCount = result ? Math.max(1, Math.ceil(result.totalCount / PAGE_SIZE)) : undefined

  useEffect(() => {
    // 필터에 걸린 마지막 행을 편집해 페이지 수가 줄면 남은 마지막 쪽으로 돌아간다.
    if (pageCount != null && page > pageCount) {
      const next = new URLSearchParams(window.location.search)
      if (pageCount === 1) next.delete('page')
      else next.set('page', String(pageCount))
      setParams(next, { replace: true })
    }
  }, [page, pageCount, setParams])

  const setFilter = (name: 'auto' | 'uncategorized', checked: boolean) => {
    const next = new URLSearchParams(window.location.search)
    if (checked) next.set(name, '1')
    else next.delete(name)
    next.delete('page')
    setParams(next)
  }
  const goToPage = (nextPage: number) => {
    const next = new URLSearchParams(window.location.search)
    if (nextPage === 1) next.delete('page')
    else next.set('page', String(nextPage))
    setParams(next)
  }
  const refresh = () => {
    if (reference.error || !ref) void reference.refetch()
    else void recent.refetch()
  }

  return (
    <div className="stack">
      <div className="page-head">
        <h1>최근 내역</h1>
        <div className="filters">
          <label className="check">
            <input type="checkbox" checked={autoOnly} onChange={(e) => setFilter('auto', e.target.checked)} />
            자동 입력만
          </label>
          <label className="check">
            <input type="checkbox" checked={uncategorizedOnly} onChange={(e) => setFilter('uncategorized', e.target.checked)} />
            미분류만
          </label>
        </div>
        <span className="spacer" />
        <button className="btn sm" disabled={reference.isFetching || recent.isFetching} onClick={refresh}>새로 고침</button>
      </div>
      <Panel flush className={result && recent.isFetching ? 'refetching' : undefined}>
        {reference.error || recent.error ? <ErrorBox error={reference.error ?? recent.error} /> : !ref || !result ? <Loading /> : (
          <TransactionGrid
            key={`${autoOnly}:${uncategorizedOnly}:${page}`}
            rows={result.items}
            columns={COLUMNS}
            refMaps={ref}
            viewLedgerId={null}
            emptyText={autoOnly || uncategorizedOnly ? '조건에 맞는 거래가 없습니다' : '등록된 확정 거래가 없습니다'}
          />
        )}
      </Panel>
      <nav className="filters" aria-label="최근 내역 페이지">
        <button className="btn sm" disabled={page <= 1} onClick={() => goToPage(page - 1)}>이전</button>
        <span className="small text-2" aria-live="polite">{pageCount != null ? `${Math.min(page, pageCount)} / ${pageCount}쪽 · ${won(result?.totalCount)}건` : `${page}쪽`}</span>
        <button className="btn sm" disabled={pageCount == null || page >= pageCount} onClick={() => goToPage(page + 1)}>다음</button>
      </nav>
    </div>
  )
}
