package com.rouddy.cashbook.relay.ingest

import com.rouddy.cashbook.relay.data.AppJson
import com.rouddy.cashbook.relay.data.CASHBOOK_SERVER_URL
import com.rouddy.cashbook.relay.data.ServerOptions
import com.rouddy.cashbook.relay.data.UploadResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import javax.net.ssl.SSLException

/**
 * 가계부 서버 API. 자동 입력(`POST /api/ingest`)과 GraphQL(`POST /api/graphql`) — 같은 API 토큰을 쓴다.
 * README의 "자동 입력 API" 참고.
 */
class CashbookApi(private val token: String) {
    sealed interface Outcome {
        data class Ok(val body: JsonObject) : Outcome

        /** 토큰·내용 오류 또는 서버가 요청을 거부함 */
        data class Rejected(val status: Int, val message: String) : Outcome

        /** 네트워크·서버 오류. 잠시 뒤 다시 시도 */
        data class Retry(val message: String) : Outcome
    }

    suspend fun ingest(payload: String): Outcome = request("POST", "/api/ingest", payload)

    /** GraphQL 요청. 응답 해석은 [com.rouddy.cashbook.relay.book.BookApi] */
    suspend fun graphql(query: String, variables: JsonObject = JsonObject(emptyMap())): Outcome =
        request("POST", "/api/graphql", buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString())

    /** 규칙에서 고를 장부·카테고리·결제수단. 실패하면 보여 줄 메시지 */
    suspend fun options(): Result<ServerOptions> = when (val out = request("GET", "/api/ingest/options", null)) {
        is Outcome.Ok -> parseOptions(out.body)?.let { Result.success(it.copy(serverUrl = CASHBOOK_SERVER_URL, fetchedAt = System.currentTimeMillis())) }
            ?: Result.failure(IOException("목록 응답을 해석하지 못했습니다"))
        is Outcome.Rejected -> Result.failure(
            IOException(if (out.status == 404) "서버가 목록 API를 지원하지 않습니다. 가계부 서버를 업데이트하세요" else out.message),
        )
        is Outcome.Retry -> Result.failure(IOException(out.message))
    }

    private suspend fun request(method: String, path: String, body: String?): Outcome {
        if (token.isBlank()) return Outcome.Rejected(401, "설정 → API 토큰에서 가계부 API 토큰을 저장하세요")
        return withContext(Dispatchers.IO) {
            try {
                val conn = URI.create(CASHBOOK_SERVER_URL + path).toURL().openConnection() as HttpURLConnection
                try {
                    conn.requestMethod = method
                    conn.connectTimeout = 15_000
                    conn.readTimeout = 30_000
                    conn.instanceFollowRedirects = false
                    conn.setRequestProperty("Accept", "application/json")
                    conn.setRequestProperty("Authorization", "Bearer ${token.trim()}")
                    if (body != null) {
                        conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        conn.outputStream.use { it.write(body.encodeToByteArray()) }
                    }
                    val code = conn.responseCode
                    val text = (if (code < 400) conn.inputStream else conn.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
                    classify(code, text)
                } finally {
                    conn.disconnect()
                }
            } catch (e: SSLException) {
                Outcome.Rejected(0, "HTTPS 연결 오류: ${e.message}")
            } catch (e: IOException) {
                Outcome.Retry("연결 실패: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    companion object {
        internal fun classify(code: Int, text: String): Outcome {
            val json = runCatching { AppJson.parseToJsonElement(text).jsonObject }.getOrNull()
            val serverError = json?.get("error")?.str()
            return when {
                code in 200..299 && json != null -> Outcome.Ok(json)
                code in 200..299 -> Outcome.Rejected(code, "가계부 서버 응답을 해석하지 못했습니다")
                code in 300..399 -> Outcome.Rejected(code, "가계부 서버가 리디렉션으로 응답했습니다 ($code)")
                code == 401 -> Outcome.Rejected(code, "API 토큰이 올바르지 않습니다 (401)")
                code == 403 -> Outcome.Rejected(code, serverError ?: "접근이 거부되었습니다 (403)")
                code == 404 -> Outcome.Rejected(code, "가계부 API를 찾지 못했습니다 (404)")
                code == 408 || code == 429 || code >= 500 -> Outcome.Retry(serverError ?: "서버 오류 ($code)")
                else -> Outcome.Rejected(code, serverError ?: "요청이 거부되었습니다 ($code)")
            }
        }

        internal fun parseOptions(body: JsonObject): ServerOptions? =
            runCatching { AppJson.decodeFromJsonElement(ServerOptions.serializer(), body) }.getOrNull()

        /** 자동 입력 응답 → (중복 여부, 보여 줄 값) */
        internal fun parseResult(body: JsonObject): Pair<Boolean, UploadResult> {
            val tx = body["transaction"] as? JsonObject
            val duplicate = (body["duplicate"] as? JsonPrimitive)?.booleanOrNull == true
            return duplicate to UploadResult(
                transactionId = (tx?.get("id") as? JsonPrimitive)?.longOrNull,
                amount = (tx?.get("amount") as? JsonPrimitive)?.longOrNull,
                description = tx?.get("description")?.str(),
                date = tx?.get("date")?.str(),
                category = tx?.get("category")?.str(),
                paymentMethod = tx?.get("paymentMethod")?.str(),
                ledger = tx?.get("ledger")?.str(),
                matchedPlanned = (body["matchedPlanned"] as? JsonPrimitive)?.booleanOrNull == true,
                warnings = runCatching { body["warnings"]?.jsonArray?.mapNotNull { it.str() } }.getOrNull().orEmpty(),
            )
        }

        private fun kotlinx.serialization.json.JsonElement.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    }
}
