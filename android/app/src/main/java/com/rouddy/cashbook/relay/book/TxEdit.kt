package com.rouddy.cashbook.relay.book

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 최근 내역에서 고치는 값 */
data class TxEdit(
    val ledgerId: Int? = null,
    val categoryId: Int? = null,
    val paymentMethodId: Int? = null,
    val benefitIds: List<Int> = emptyList(),
    val memo: String = "",
)

/**
 * 최근 내역의 거래 고치기. 서버 `updateTransaction`(`graphql/transaction.rs`)에 바뀐 필드만 보낸다.
 * - 항목은 선택한 장부에서 고른다. 분할 거래의 장부는 고정이고 결제수단은 묶음 전체가 함께 바뀐다.
 * - 장부 이체는 메모만 고친다 (이체를 푸는 건 웹에서).
 * - 혜택은 지출의 카드 혜택만 (수동 입력과 같음). 수입 항목으로 바꾸면 고른 혜택을 지운다.
 *   분할한 거래면 서버가 원래 거래(부모)의 혜택을 바꾼다 — 목록의 [Tx.benefitIds]도 부모 것이다.
 */
object TxEditRules {
    fun of(tx: Tx): TxEdit = TxEdit(
        ledgerId = tx.ledgerId,
        categoryId = tx.categoryId,
        paymentMethodId = tx.paymentMethodId,
        benefitIds = tx.benefitIds,
        memo = tx.memo.orEmpty(),
    )

    fun canChangeLedger(tx: Tx): Boolean = !tx.isTransfer && !tx.isSplit

    /** 웹의 장부 이동과 같이 이름과 종류가 같은 항목을 찾고, 없으면 미분류로 둔다 */
    fun withLedger(tx: Tx, edit: TxEdit, ledgerId: Int, ref: RefData): TxEdit {
        if (edit.ledgerId == ledgerId) return edit
        val current = ref.category(edit.categoryId)
        val match = current?.let { source ->
            ref.categories.firstOrNull {
                it.ledgerId == ledgerId && !it.archived && it.name == source.name && it.kind == source.kind
            }
        }
        val categoryId = match?.id ?: tx.categoryId.takeIf { ledgerId == tx.ledgerId }
        return edit.copy(ledgerId = ledgerId, categoryId = categoryId)
    }

    /** 선택한 장부의 사용 중인 항목과 이 거래가 이미 쓰고 있는 보관 항목 */
    fun categoryChoices(tx: Tx, edit: TxEdit, ref: RefData): List<Category> {
        if (tx.isTransfer) return emptyList()
        return ref.categories.filter {
            it.ledgerId == (edit.ledgerId ?: tx.ledgerId) && (!it.archived || it.id == tx.categoryId)
        }
    }

    /** 혜택을 고를 카드. 장부 이체·수입 항목·혜택이 없는 결제수단이면 null */
    fun benefitCard(tx: Tx, edit: TxEdit, ref: RefData): PaymentMethod? {
        if (tx.isTransfer || ref.category(edit.categoryId)?.isIncome == true) return null
        return ref.paymentMethod(edit.paymentMethodId)?.takeIf { it.isCard && it.benefits.isNotEmpty() }
    }

    /**
     * 보낼 혜택 목록. 혜택을 고쳤거나, 항목·결제수단 변경으로 혜택을 잃을 때만 보낸다 —
     * 메모만 고칠 때 예전 데이터(수입 거래의 혜택 등)를 건드리지 않게.
     */
    private fun benefitsToSave(tx: Tx, edit: TxEdit, ref: RefData): List<Int>? {
        val card = benefitCard(tx, edit, ref)
        val toggled = edit.benefitIds.toSet() != tx.benefitIds.toSet()
        val valid = card?.let { c -> edit.benefitIds.filter { id -> c.benefits.any { it.id == id } } }.orEmpty()
        val lostOnCategoryChange = card == null && edit.categoryId != tx.categoryId && tx.benefitIds.isNotEmpty()
        val lostOnPaymentChange = edit.paymentMethodId != tx.paymentMethodId && valid != tx.benefitIds
        return valid.takeIf { toggled || lostOnCategoryChange || lostOnPaymentChange }
    }

    private fun normalizedMemo(memo: String?): String? = memo?.trim()?.ifEmpty { null }

    /**
     * `TransactionPatch` (바뀐 필드만, 바뀐 게 없으면 빈 객체). 고칠 것이 있으면 사용자에게 보여 줄 메시지로 실패.
     * 서버가 메모를 trim하고 빈 값은 null로 두므로 같은 기준으로 비교한다.
     */
    fun toPatch(tx: Tx, edit: TxEdit, ref: RefData): Result<JsonObject> {
        val fields = linkedMapOf<String, JsonElement>()
        if (!tx.isTransfer) {
            val ledgerId = edit.ledgerId ?: tx.ledgerId
            val ledgerChanged = ledgerId != tx.ledgerId
            if (ledgerChanged) {
                if (!canChangeLedger(tx)) {
                    return Result.failure(IllegalArgumentException("분할된 거래의 장부를 바꿀 수 없습니다"))
                }
                if (ref.ledger(ledgerId) == null) {
                    return Result.failure(IllegalArgumentException("장부를 다시 고르세요"))
                }
                fields["ledgerId"] = JsonPrimitive(ledgerId)
            }
            if (edit.categoryId != tx.categoryId || ledgerChanged) {
                val category = ref.category(edit.categoryId)
                if (edit.categoryId != null && (category == null || category.archived || category.ledgerId != ledgerId)) {
                    return Result.failure(IllegalArgumentException("항목을 다시 고르세요"))
                }
                if (edit.categoryId != tx.categoryId) {
                    fields["categoryId"] = category?.id?.let(::JsonPrimitive) ?: JsonNull
                }
            }
            if (edit.paymentMethodId != tx.paymentMethodId) {
                val method = ref.paymentMethod(edit.paymentMethodId)
                if (edit.paymentMethodId != null && (method == null || method.archived)) {
                    return Result.failure(IllegalArgumentException("결제수단을 다시 고르세요"))
                }
                fields["paymentMethodId"] = method?.id?.let(::JsonPrimitive) ?: JsonNull
                if (method?.isCreditCard != true && tx.installmentMonths > 1) {
                    fields["installmentMonths"] = JsonPrimitive(1)
                }
                if (method?.isCard != true && tx.excludeFromPerformance) {
                    fields["excludeFromPerformance"] = JsonPrimitive(false)
                }
            }
            benefitsToSave(tx, edit, ref)?.let { ids -> fields["benefitIds"] = JsonArray(ids.map(::JsonPrimitive)) }
        }
        val memo = normalizedMemo(edit.memo)
        if (memo != normalizedMemo(tx.memo)) fields["memo"] = memo?.let(::JsonPrimitive) ?: JsonNull
        return Result.success(JsonObject(fields))
    }

    /** 저장할 것이 있는지 (잘못 고른 값도 저장을 눌러 메시지를 보게 true) */
    fun changed(tx: Tx, edit: TxEdit, ref: RefData): Boolean = toPatch(tx, edit, ref).map { it.isNotEmpty() }.getOrDefault(true)
}
