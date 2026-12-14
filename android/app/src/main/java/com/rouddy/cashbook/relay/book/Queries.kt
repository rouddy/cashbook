package com.rouddy.cashbook.relay.book

/**
 * 앱이 쓰는 가계부 GraphQL 문서 (`POST /api/graphql`). 웹의 `web/src/api/queries.ts`와 같은 스키마를 쓴다.
 * 서버 스키마에서 이 필드들을 바꾸면 [BookModels.kt]와 함께 고친다.
 */
object Queries {
    private const val TX_FIELDS = "id ledgerId date amount categoryId paymentMethodId description memo member status " +
        "installmentMonths source rawText isIncome transferLedgerId splitParentId benefitIds createdAt"
    private const val EDITABLE_TX_FIELDS = "$TX_FIELDS splitWith { id } excludeFromPerformance"

    const val REF = """query Ref {
  ledgers { id name isDefault sortOrder }
  categories(includeArchived: true) { id ledgerId name kind archived }
  paymentMethods(includeArchived: true) { id name kind isCard archived lastUsedOn benefits { id name kind stackable } }
  members
}"""

    const val LEDGER_DASHBOARD = $$"""query LedgerDashboard($month: YearMonth!, $ledgerId: Int, $averageMonths: Int!, $from: NaiveDate!, $to: NaiveDate!) {
  monthlySummary(month: $month, ledgerId: $ledgerId, averageMonths: $averageMonths, historyMonths: 12) {
    month ledgerId averageMonthsUsed spending plannedSpending income plannedIncome transferIn plannedTransferIn
    transferOut plannedTransferOut averageSpending budgetTotal balance projectedBalance
    categories { categoryId ledgerId name kind confirmed planned count average budget }
    daily { day date spending cumulative projectedCumulative averageCumulative }
    history {
      month
      categorySpending { categoryId spending }
      plannedCategorySpending { categoryId spending }
    }
  }
  planned: transactions(filter: { from: $from, to: $to, statuses: [PLANNED], ledgerId: $ledgerId }, sort: DATE_ASC, limit: 100) {
    totalCount items { $$TX_FIELDS }
  }
}"""

    /** 월별 카드 실적과 오늘 기준 여유자금 */
    const val CARD_DASHBOARD = $$"""query CardDashboard($month: YearMonth!) {
  cardsMonthly(month: $month) {
    paymentMethodId spending plannedSpending performance projectedPerformance performanceSteps target remainingToTarget
    currentLimit limitUsed discountTotal pointTotal mileageTotal achievedTier { minSpending benefitLimit }
    nextTier { minSpending benefitLimit } remainingToNextTier
  }
  availableFunds {
    today accountsTotal balanceDate cardDue cardDuePlanned unreflectedOutflow plannedOutflow plannedInflow
    available availableAfterPlanned
    cards { paymentMethodId counted nextPayment { month periodStart periodEnd paymentDate confirmedAmount plannedAmount closed paid } }
  }
}"""

    const val TRANSACTIONS = $$"""query Recent($filter: TransactionFilter!, $offset: Int!, $limit: Int!) {
  transactions(filter: $filter, sort: DATE_DESC, offset: $offset, limit: $limit) { totalCount items { $$EDITABLE_TX_FIELDS } }
}"""

    const val SUGGESTIONS = $$"""query Suggest($query: String!, $since: NaiveDate) {
  descriptionSuggestions(query: $query, limit: 6, since: $since) {
    description ledgerId categoryId paymentMethodId member benefitIds lastAmount lastDate count
  }
}"""

    const val CREATE_TX = $$"""mutation CreateTx($input: TransactionInput!) {
  createTransaction(input: $input) { id description amount status }
}"""

    /** 바꿀 필드만 보낸다 (`TransactionPatch`, null이면 비움). 최근 내역 목록의 행을 바꿔 끼우도록 거래 전체를 돌려받는다 */
    const val UPDATE_TX = $$"""mutation UpdateTx($id: Int!, $input: TransactionPatch!) {
  updateTransaction(id: $id, input: $input) { $$EDITABLE_TX_FIELDS }
}"""

    const val CONFIRM_TX = $$"""mutation ConfirmTx($id: Int!) { confirmTransaction(id: $id) { id description amount status } }"""

    const val SKIP_TX = $$"""mutation SkipTx($id: Int!) { skipTransaction(id: $id) { id description amount status } }"""
}
