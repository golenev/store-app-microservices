package org.golenev.db

import org.golenev.config.Environment
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.Transaction
import org.jetbrains.exposed.sql.transactions.transaction

/** Подключает тесты к базе STORE при первом чтении остатка или расхода. */
object DbFactory {
    val store by lazy {
        Database.connect(
            "jdbc:postgresql://localhost:${Environment.DB_PORT}/store_db",
            driver = Environment.DB_DRIVER, user = "store_app", password = "store_local"
        )
    }
}

/** Выполняет блок в отдельной транзакции STORE; исключения передаются после отката. */
fun <T> dbStoreExec(block: Transaction.() -> T): T = transaction(db = DbFactory.store) {
    repetitionAttempts = 1
    block()
}
