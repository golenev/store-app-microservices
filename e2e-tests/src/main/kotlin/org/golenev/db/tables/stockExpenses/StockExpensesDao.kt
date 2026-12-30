package org.golenev.db.tables.stockExpenses

import java.util.UUID
import org.golenev.db.dbStoreExec
import org.jetbrains.exposed.sql.selectAll

/** Доступ к строкам StockExpensesTable; подсчёты и проверки выполняет вызывающий тест. */
object StockExpensesDao {
    /** Читает расходы позиции stockItemId без суммирования количества. Чтение выполняется в отдельной транзакции; отсутствие строк возвращает пустой список. */
    fun findByStockItemId(stockItemId: UUID): List<StockExpensesRow> {
        return dbStoreExec {
            StockExpensesTable.selectAll().where { StockExpensesTable.stockItemId eq stockItemId }.map {
                StockExpensesRow(
                    storeId = it[StockExpensesTable.storeId],
                    stockItemId = it[StockExpensesTable.stockItemId],
                    quantity = it[StockExpensesTable.quantity],
                    submissionId = it[StockExpensesTable.submissionId]
                )
            }
        }
    }
}
