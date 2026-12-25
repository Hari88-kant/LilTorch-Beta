package dev.liltorch.mobile.data.docint

import dev.liltorch.mobile.domain.docint.AggregateOp
import dev.liltorch.mobile.domain.docint.AggregateResult
import dev.liltorch.mobile.domain.docint.FilterOp
import dev.liltorch.mobile.domain.docint.GroupedAggregateRow
import dev.liltorch.mobile.domain.docint.SpreadsheetQueryResult
import dev.liltorch.mobile.domain.docint.SpreadsheetRow
import dev.liltorch.mobile.domain.docint.SpreadsheetTable

/**
 * Deterministic spreadsheet calculation engine (SUM, AVG, MIN, MAX, COUNT, filter, groupBy).
 * Always operates on real parsed numeric values and explicitly discloses when cached formula
 * results are used — NEVER claims a formula was recalculated.
 */
object SpreadsheetAnalytics {

    fun columnIndexOf(table: SpreadsheetTable, columnName: String): Int {
        val needle = columnName.trim().lowercase()
        return table.headers.indexOfFirst { it.trim().lowercase() == needle }
            .takeIf { it >= 0 }
            ?: table.headers.indexOfFirst { it.trim().lowercase().contains(needle) }
    }

    fun filterRows(
        table: SpreadsheetTable,
        columnIndex: Int,
        op: FilterOp,
        targetValue: String
    ): List<SpreadsheetRow> {
        if (columnIndex < 0) return emptyList()
        val targetNum = targetValue.replace(",", "").trim().toDoubleOrNull()
        val targetLower = targetValue.trim().lowercase()
        return table.rows.filter { row ->
            val cell = row.cells.firstOrNull { it.columnIndex == columnIndex } ?: return@filter false
            when (op) {
                FilterOp.EQUALS -> cell.rawValue.trim().equals(targetValue.trim(), ignoreCase = true) ||
                    (targetNum != null && cell.numericValue == targetNum)
                FilterOp.CONTAINS -> cell.rawValue.lowercase().contains(targetLower)
                FilterOp.GT -> targetNum != null && (cell.numericValue ?: return@filter false) > targetNum
                FilterOp.GTE -> targetNum != null && (cell.numericValue ?: return@filter false) >= targetNum
                FilterOp.LT -> targetNum != null && (cell.numericValue ?: return@filter false) < targetNum
                FilterOp.LTE -> targetNum != null && (cell.numericValue ?: return@filter false) <= targetNum
            }
        }
    }

    fun aggregate(
        table: SpreadsheetTable,
        columnIndex: Int,
        op: AggregateOp,
        rows: List<SpreadsheetRow> = table.rows
    ): AggregateResult? {
        if (columnIndex < 0) return null
        val colName = table.headers.getOrNull(columnIndex) ?: "Col${columnIndex + 1}"
        val cells = rows.mapNotNull { r -> r.cells.firstOrNull { it.columnIndex == columnIndex } }
        val nonEmpty = cells.filter { it.rawValue.isNotBlank() }
        val nums = nonEmpty.mapNotNull { it.numericValue }
        val usedCached = nonEmpty.any { it.isCachedFormulaResult }

        val computed = when (op) {
            AggregateOp.COUNT -> nonEmpty.size.toDouble()
            AggregateOp.SUM -> nums.sum()
            AggregateOp.AVG -> if (nums.isNotEmpty()) nums.average() else return null
            AggregateOp.MIN -> nums.minOrNull() ?: return null
            AggregateOp.MAX -> nums.maxOrNull() ?: return null
        }

        val disclosure = buildString {
            append("${op.name}($colName) = ${formatNum(computed)} across ${if (op == AggregateOp.COUNT) nonEmpty.size else nums.size} cell(s)")
            if (usedCached) {
                append(" [Note: includes cached formula result(s) from file; formulas were NOT recalculated.]")
            }
            if (table.truncated) {
                append(" [Truncated at ${table.totalRowsScanned} scanned row(s).]")
            }
        }

        return AggregateResult(
            sheetName = table.sheetName,
            columnName = colName,
            operation = op,
            value = computed,
            matchedRowCount = rows.size,
            numericCount = nums.size,
            usedCachedFormulaValues = usedCached,
            disclosure = disclosure
        )
    }

    fun groupBy(
        table: SpreadsheetTable,
        groupColIndex: Int,
        valueColIndex: Int,
        op: AggregateOp
    ): List<GroupedAggregateRow> {
        if (groupColIndex < 0 || valueColIndex < 0) return emptyList()
        return table.rows
            .groupBy { row ->
                row.cells.firstOrNull { it.columnIndex == groupColIndex }?.rawValue?.trim().orEmpty()
                    .ifEmpty { "(blank)" }
            }
            .mapNotNull { (key, groupRows) ->
                val agg = aggregate(table, valueColIndex, op, groupRows) ?: return@mapNotNull null
                GroupedAggregateRow(groupKey = key, count = groupRows.size, value = agg.value)
            }
            .sortedByDescending { it.value }
    }

    /**
     * Generates a compact deterministic numeric summary for LLM grounding & UI table cards.
     */
    fun buildQuickSummary(table: SpreadsheetTable): SpreadsheetQueryResult {
        val summaryParts = mutableListOf<String>()
        table.headers.forEachIndexed { idx, name ->
            val sumAgg = aggregate(table, idx, AggregateOp.SUM)
            if (sumAgg != null && sumAgg.numericCount >= 2) {
                val avg = aggregate(table, idx, AggregateOp.AVG)
                val min = aggregate(table, idx, AggregateOp.MIN)
                val max = aggregate(table, idx, AggregateOp.MAX)
                summaryParts += "$name: SUM=${formatNum(sumAgg.value)}, AVG=${formatNum(avg?.value ?: 0.0)}, MIN=${formatNum(min?.value ?: 0.0)}, MAX=${formatNum(max?.value ?: 0.0)}, N=${sumAgg.numericCount}"
            }
        }
        val sample = table.rows.take(8).map { row ->
            table.headers.indices.map { cIdx ->
                row.cells.firstOrNull { it.columnIndex == cIdx }?.rawValue.orEmpty()
            }
        }
        val note = if (table.hasCachedFormulas) " Cached formula values are shown as stored (not recalculated)." else ""
        val summary = if (summaryParts.isEmpty()) {
            "Sheet '${table.sheetName}': ${table.rows.size} row(s), ${table.headers.size} column(s).$note"
        } else {
            "Sheet '${table.sheetName}' (${table.rows.size} rows): ${summaryParts.take(4).joinToString(" | ")}.$note"
        }
        return SpreadsheetQueryResult(
            sheetName = table.sheetName,
            headers = table.headers,
            sampleRows = sample,
            summary = summary,
            usedCachedFormulaValues = table.hasCachedFormulas
        )
    }

    fun formatNum(value: Double): String {
        return if (value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e12) {
            "%,.0f".format(value)
        } else {
            "%,.2f".format(value)
        }
    }
}
