import { useState } from 'react'
import { Link } from 'react-router-dom'

import { useGql, useMutate } from '../api/hooks'
import { ADMIN_APP_RULES, DELETE_ORPHAN_APP_RULE, SET_APP_RULE_GLOBALIZED } from '../api/queries'
import { ErrorBox, Loading, Panel } from '../components/Common'

interface AppRule {
  id: string
  ownerId: number | null
  source: 'SMS' | 'NOTIFICATION'
  name: string
  globalized: boolean
  revision: number
  definition: {
    senders: string[]
    titleContains: string
    keywords: string
    parseMode: 'TEMPLATE' | 'REGEX' | 'SERVER'
    format: string
    sendRawIfUnmatched: boolean
    cancel: boolean
  }
}

const MODE_LABEL = { TEMPLATE: '템플릿', REGEX: '정규식', SERVER: '서버 해석' }

export default function AdminAppRules() {
  const [offset, setOffset] = useState(0)
  const { data, error, isFetching, refetch } = useGql<{ adminAppRules: { rules: AppRule[]; hasMore: boolean } }>(
    ['adminAppRules', offset],
    ADMIN_APP_RULES,
    { offset },
  )
  const { run, pending } = useMutate()
  const page = data?.adminAppRules
  const busy = pending || isFetching

  async function toggle(rule: AppRule) {
    await run(SET_APP_RULE_GLOBALIZED, { id: rule.id, revision: rule.revision, globalized: !rule.globalized })
  }

  async function remove(rule: AppRule) {
    if (!window.confirm(`'${rule.name}' 규칙을 서버에서 삭제할까요?`)) return
    await run(DELETE_ORPHAN_APP_RULE, { id: rule.id })
  }

  return (
    <div className="stack" style={{ maxWidth: 1100 }}>
      <div className="page-head">
        <h1>자동 입력 규칙 관리</h1>
        <div className="row">
          <Link className="btn" to="/settings">설정</Link>
          <button className="btn" disabled={busy} onClick={() => refetch()}>새로고침</button>
        </div>
      </div>
      {error ? <ErrorBox error={error} /> : !page ? <Loading /> : (
        <Panel title="규칙 목록" sub="공개한 규칙은 다른 계정도 검색하고 가져올 수 있습니다." flush>
          {page.rules.length === 0 ? <p style={{ padding: 16 }}>표시할 규칙이 없습니다.</p> : (
            <div style={{ overflowX: 'auto' }}>
              <table className="table">
                <thead>
                  <tr><th>규칙</th><th>종류</th><th>업로더</th><th>공개 상태</th><th>관리</th></tr>
                </thead>
                <tbody>
                  {page.rules.map((rule) => (
                    <tr key={rule.id}>
                      <td>
                        <b style={{ overflowWrap: 'anywhere' }}>{rule.name}</b>
                        <RuleDefinition rule={rule} />
                      </td>
                      <td className="nowrap">{rule.source === 'SMS' ? '문자' : '앱 알림'}</td>
                      <td className="nowrap">{rule.ownerId == null ? '연결 해제' : `계정 #${rule.ownerId}`}</td>
                      <td>{rule.globalized ? '공개' : '비공개'}</td>
                      <td className="nowrap">
                        <button className="btn sm" disabled={busy} onClick={() => toggle(rule)}>
                          {rule.globalized ? '공개 취소' : '공개'}
                        </button>
                        {rule.ownerId == null && (
                          <button className="btn sm ghost danger" disabled={busy} onClick={() => remove(rule)}>삭제</button>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
          {(offset > 0 || page.hasMore) && (
            <div className="row" style={{ padding: 12, justifyContent: 'flex-end' }}>
              <button className="btn sm" disabled={busy || offset === 0} onClick={() => setOffset(Math.max(0, offset - 30))}>이전</button>
              <button className="btn sm" disabled={busy || !page.hasMore} onClick={() => setOffset(offset + page.rules.length)}>다음</button>
            </div>
          )}
        </Panel>
      )}
    </div>
  )
}

function RuleDefinition({ rule }: { rule: AppRule }) {
  const def = rule.definition
  return (
    <details className="small">
      <summary>조건과 형식</summary>
      <dl style={{ overflowWrap: 'anywhere' }}>
        {def.senders.length > 0 && <><dt>발신 번호</dt><dd>{def.senders.join(', ')}</dd></>}
        {def.titleContains && <><dt>알림 제목에 포함</dt><dd>{def.titleContains}</dd></>}
        {def.keywords && <><dt>본문에 포함할 단어</dt><dd>{def.keywords}</dd></>}
        <dt>해석 방식</dt><dd>{MODE_LABEL[def.parseMode]}</dd>
        {def.parseMode !== 'SERVER' && <><dt>형식</dt><dd style={{ whiteSpace: 'pre-wrap' }}>{def.format}</dd></>}
        {def.sendRawIfUnmatched && <dd>형식이 맞지 않아도 원문 전송</dd>}
        {def.cancel && <dd>취소·환불</dd>}
      </dl>
    </details>
  )
}
