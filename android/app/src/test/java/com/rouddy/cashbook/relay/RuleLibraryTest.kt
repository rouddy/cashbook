package com.rouddy.cashbook.relay

import com.rouddy.cashbook.relay.data.AppJson
import com.rouddy.cashbook.relay.data.CardMapping
import com.rouddy.cashbook.relay.data.ParseMode
import com.rouddy.cashbook.relay.data.Rule
import com.rouddy.cashbook.relay.data.SourceType
import com.rouddy.cashbook.relay.ingest.LibraryRule
import com.rouddy.cashbook.relay.ingest.RuleDefinition
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleLibraryTest {
    @Test
    fun onlyMatchingAndParsingFieldsAreUploaded() {
        val rule = Rule(
            source = SourceType.NOTIFICATION,
            packageName = "com.example.pay",
            titleContains = "카드",
            keywords = "승인",
            format = "승인 {금액}원",
            sample = "승인 5000원",
            ledger = "내 장부",
            card = "내 카드",
            category = "식비",
            cardMappings = listOf(CardMapping("1234", "내 카드")),
            enabled = false,
        )
        val definition = RuleDefinition.of(rule)
        val payload = AppJson.encodeToJsonElement(RuleDefinition.serializer(), definition).jsonObject
        assertEquals(
            setOf("senders", "titleContains", "keywords", "parseMode", "format", "sendRawIfUnmatched", "cancel"),
            payload.keys,
        )
        assertEquals("카드", definition.titleContains)
        assertEquals("승인 {금액}원", definition.format)
    }

    @Test
    fun importedSmsRuleRetainsItsFormatWithoutOwningTheServerRule() {
        val source = Rule(
            source = SourceType.SMS,
            name = "카드 승인",
            senders = listOf("15881234"),
            parseMode = ParseMode.TEMPLATE,
            format = "승인 {금액}원",
        )
        val library = LibraryRule(source.id, source.name, source.source, RuleDefinition.of(source))
        val draft = Rule(source = SourceType.SMS, ledger = "생활비")
        val copied = library.copyToDevice(draft)

        assertEquals(draft.id, copied.id)
        assertEquals(source.id, copied.importedRuleId)
        assertNull(copied.serverOwnerId)
        assertEquals("생활비", copied.ledger)
        assertEquals(source.name, copied.name)
        assertEquals(RuleDefinition.of(source), RuleDefinition.of(copied))
    }
}
