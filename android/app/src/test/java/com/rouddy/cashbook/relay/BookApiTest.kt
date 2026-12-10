package com.rouddy.cashbook.relay

import com.rouddy.cashbook.relay.book.BookApi
import com.rouddy.cashbook.relay.book.BookException
import com.rouddy.cashbook.relay.book.CardDashboard
import com.rouddy.cashbook.relay.book.LedgerDashboard
import com.rouddy.cashbook.relay.book.RecentFilter
import com.rouddy.cashbook.relay.book.RefData
import com.rouddy.cashbook.relay.book.Tx
import com.rouddy.cashbook.relay.ingest.CashbookApi
import com.rouddy.cashbook.relay.ingest.CashbookApi.Outcome
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class BookApiTest {
    private fun ok(body: String) = CashbookApi.classify(200, body)

    private inline fun expectError(kind: BookException.Kind, block: () -> Unit): BookException {
        try {
            block()
        } catch (e: BookException) {
            assertEquals(kind, e.kind)
            return e
        }
        fail("BookException($kind) 예상")
        throw AssertionError()
    }

    @Test
    fun parsesRefData() {
        // Queries.REF 응답 형태
        val ref = BookApi.interpret(
            ok(
                """{"data":{"ledgers":[{"id":1,"name":"가계부","isDefault":true,"sortOrder":0},{"id":2,"name":"용돈","isDefault":false,"sortOrder":1}],
                "categories":[{"id":10,"ledgerId":1,"name":"외식","kind":"EXPENSE","archived":false},
                              {"id":11,"ledgerId":1,"name":"월급","kind":"INCOME","archived":false},
                              {"id":12,"ledgerId":1,"name":"옛날","kind":"EXPENSE","archived":true}],
                "paymentMethods":[{"id":5,"name":"신한 딥드림","kind":"CREDIT_CARD","isCard":true,"archived":false,
                                   "benefits":[{"id":7,"name":"커피 10%","kind":"DISCOUNT","stackable":false}]}],
                "members":["송화"]}}""",
            ),
            RefData.serializer(),
        )
        assertEquals(1, ref.defaultLedger?.id)
        assertEquals(listOf("외식"), ref.categoriesFor(1, income = false).map { it.name })
        assertEquals(listOf("월급"), ref.categoriesFor(1, income = true).map { it.name })
        assertTrue(ref.paymentMethod(5)!!.isCreditCard)
        assertEquals("옛날", ref.category(12)?.name) // 보관한 항목도 이름은 보인다
    }

    @Test
    fun parsesLedgerDashboardWithProjectedHistory() {
        val d = BookApi.interpret(
            ok(
                """{"data":{
                  "monthlySummary":{"month":"2026-11","ledgerId":null,"averageMonthsUsed":6,"spending":120000,"plannedSpending":30000,
                    "income":0,"plannedIncome":0,"transferIn":0,"plannedTransferIn":0,"transferOut":0,"plannedTransferOut":0,
                    "averageSpending":98765.4321,"budgetTotal":null,"balance":null,"projectedBalance":null,
                    "categories":[{"categoryId":null,"ledgerId":null,"name":"미분류","kind":"EXPENSE","confirmed":1000,"planned":0,"count":1,"average":0.5,"budget":null}],
                    "daily":[{"day":1,"date":"2026-11-01","spending":1000,"cumulative":1000,"projectedCumulative":1000,"averageCumulative":1234.5}],
                    "history":[{"month":"2026-11",
                      "categorySpending":[{"categoryId":10,"spending":120000}],
                      "plannedCategorySpending":[{"categoryId":10,"spending":35000},{"categoryId":10,"spending":-10000},{"categoryId":null,"spending":5000}]}]},
                  "planned":{"totalCount":0,"items":[]}}}""",
            ),
            LedgerDashboard.serializer(),
        )
        assertEquals(98765.4321, d.monthlySummary.averageSpending, 1e-9)
        assertNull(d.monthlySummary.balance)
        assertEquals(1234.5, d.monthlySummary.daily[0].averageCumulative, 1e-9)
        assertEquals(mapOf(10 to 145000L, null to 5000L), d.monthlySummary.history.single().projectedByCategory)
    }

    @Test
    fun parsesCardDashboard() {
        val d = BookApi.interpret(
            ok(
                """{"data":{
                  "cardsMonthly":[{"paymentMethodId":5,"spending":0,"plannedSpending":0,"performance":0,"projectedPerformance":0,
                    "performanceSteps":[],"target":null,"remainingToTarget":null,"currentLimit":null,"limitUsed":0,
                    "discountTotal":0,"pointTotal":0,"mileageTotal":0,"achievedTier":null,"nextTier":null,"remainingToNextTier":null}],
                  "availableFunds":{"today":"2026-11-21","accountsTotal":0,"balanceDate":null,"cardDue":0,"cardDuePlanned":0,
                    "unreflectedOutflow":0,"plannedOutflow":0,"plannedInflow":0,"available":0,"availableAfterPlanned":0,
                    "cards":[{"paymentMethodId":5,"counted":true,"nextPayment":null}]}}}""",
            ),
            CardDashboard.serializer(),
        )
        assertFalse(d.cardsMonthly[0].worthShowing)
        assertNull(d.availableFunds!!.cards.single().nextPayment)
    }

    @Test
    fun graphQlErrorsBecomeMessages() {
        // 서버 user_error 형태
        val e = expectError(BookException.Kind.SERVER) {
            BookApi.interpret(
                ok("""{"data":null,"errors":[{"message":"내용을 입력하세요","path":["createTransaction"],"extensions":{"code":"BAD_USER_INPUT"}}]}"""),
                RefData.serializer(),
            )
        }
        assertEquals("내용을 입력하세요", e.message)
        assertFalse(e.needsToken)
    }

    @Test
    fun oldServerTokenRejectionIsRecognized() {
        // 토큰 권한을 합치기 전 서버의 FullAccess 가드 403 (예전 자동 입력 전용 토큰)
        val e = expectError(BookException.Kind.TOKEN_NOT_ALLOWED) {
            BookApi.interpret(
                CashbookApi.classify(403, """{"ok":false,"error":"자동 입력 전용 토큰은 /api/ingest 에만 쓸 수 있습니다"}"""),
                RefData.serializer(),
            )
        }
        assertFalse(e.needsToken)
        val unauthorized = expectError(BookException.Kind.AUTHENTICATION) {
            BookApi.interpret(CashbookApi.classify(401, "{}"), RefData.serializer())
        }
        assertTrue(unauthorized.needsToken)
        expectError(BookException.Kind.NETWORK) { BookApi.interpret(Outcome.Retry("연결 실패"), RefData.serializer()) }
        expectError(BookException.Kind.SERVER) { BookApi.interpret(ok("""{"data":{"ledgers":"x"}}"""), RefData.serializer()) }
    }

    @Test
    fun recentFilterAndPlannedRange() {
        val all = RecentFilter().toJson()
        assertEquals(listOf(JsonPrimitive("CONFIRMED")), all["statuses"]!!.jsonArray.toList())
        assertNull(all["source"])
        assertNull(all["uncategorized"])
        assertEquals(JsonPrimitive("API"), RecentFilter(autoOnly = true).toJson()["source"])
        val both = RecentFilter(autoOnly = true, uncategorizedOnly = true).toJson()
        assertEquals(JsonPrimitive("API"), both["source"])
        assertEquals(JsonPrimitive(true), both["uncategorized"])
        val (from, to) = BookApi.plannedRange(LocalDate.of(2026, 11, 21))
        assertEquals(LocalDate.of(2026, 8, 21), from)
        assertEquals(LocalDate.of(2026, 11, 28), to)
    }

    @Test
    fun recentFilterMatchesLikeServer() {
        val tx = Tx(id = 1, ledgerId = 1, date = "2026-11-21", amount = 5_000, description = "편의점", source = "API")
        val uncategorized = RecentFilter(uncategorizedOnly = true)
        assertTrue(uncategorized.matches(tx))
        // 항목을 정하면 '미분류만'에서 빠진다
        assertFalse(uncategorized.matches(tx.copy(categoryId = 10)))
        // 서버 uncategorized는 장부 이체를 빼고, 최근 내역은 확정만
        assertFalse(uncategorized.matches(tx.copy(transferLedgerId = 2)))
        assertFalse(RecentFilter().matches(tx.copy(status = "PLANNED")))
        assertTrue(RecentFilter(autoOnly = true).matches(tx.copy(categoryId = 10)))
        assertFalse(RecentFilter(autoOnly = true, uncategorizedOnly = true).matches(tx.copy(source = "MANUAL")))
    }
}
