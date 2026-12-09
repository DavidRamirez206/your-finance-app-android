package com.yourfinanceapp.app.core.db

import androidx.sqlite.db.SimpleSQLiteQuery
import com.yourfinanceapp.rules.text.Search

/**
 * BR-XCT-012 in the device database: the fragments of [Search.fragments] become `like '%fragment%'` over
 * the `*_key` columns, a fragment matching when any of the fields matches, and the fragments joined with
 * `and`. The keys and the fragments are both in the [com.yourfinanceapp.rules.text.TextKey] form.
 */
object SearchSql {
    /** One field: a boolean SQL expression with a single `?` for the pattern, for example `c.nameKey like ? escape '\'`. */
    fun like(column: String): String = "$column like ? escape '\\'"

    /** The condition and its arguments; `1` when the query has no fragments. */
    fun where(query: String, fields: List<String>): Pair<String, List<Any>> {
        val fragments = Search.fragments(query)
        if (fragments.isEmpty()) return "1" to emptyList()
        val condition = fragments.joinToString(" and ") { fields.joinToString(" or ", "(", ")") }
        val args = fragments.flatMap { fragment -> List(fields.size) { pattern(fragment) } }
        return condition to args
    }

    /** Builds `select … where <search> [and <extra>] order by …`. */
    fun query(select: String, query: String, fields: List<String>, extra: String? = null, extraArgs: List<Any> = emptyList(), orderBy: String? = null): SimpleSQLiteQuery {
        val (condition, args) = where(query, fields)
        val sql = buildString {
            append(select).append(" where ").append(condition)
            if (extra != null) append(" and (").append(extra).append(")")
            if (orderBy != null) append(" order by ").append(orderBy)
        }
        return SimpleSQLiteQuery(sql, (args + extraArgs).toTypedArray())
    }

    private fun pattern(fragment: String): String =
        "%" + fragment.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
}
