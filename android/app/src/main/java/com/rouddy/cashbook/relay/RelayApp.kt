package com.rouddy.cashbook.relay

import android.app.Application
import android.content.Context
import com.rouddy.cashbook.relay.book.BookRepository
import com.rouddy.cashbook.relay.data.Store
import com.rouddy.cashbook.relay.data.UiPrefs
import com.rouddy.cashbook.relay.ingest.Notifications
import com.rouddy.cashbook.relay.ingest.RuleLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** 앱 전체에서 하나만 쓰는 객체 */
object Graph {
    lateinit var store: Store
        private set

    /** 가계부 GraphQL (대시보드·수동 입력·최근 내역) */
    lateinit var book: BookRepository
        private set

    lateinit var prefs: UiPrefs
        private set

    lateinit var ruleLibrary: RuleLibrary
        private set

    /** 수신기·알림 서비스에서 화면과 관계없이 처리할 때 쓰는 범위 */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun init(context: Context) {
        if (!::store.isInitialized) {
            store = Store(context.applicationContext)
            book = BookRepository(store)
            prefs = UiPrefs(context.applicationContext)
            ruleLibrary = RuleLibrary(context.applicationContext, store)
        }
    }
}

class RelayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        Notifications.createChannels(this)
        smsCapture?.start(this)
        Graph.scope.launch { Graph.ruleLibrary.scheduleSync() }
    }
}
