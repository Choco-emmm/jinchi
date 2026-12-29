package com.campuseats.campus

import java.math.BigDecimal

internal class DiscoveryTerms(query: String) {
    private val terms = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun matches(fields: List<String>, price: String = "", meals: List<String> = emptyList()): Boolean {
        if (terms.isEmpty()) return true
        val amount = AMOUNT.matchEntire(price.trim())?.groupValues?.get(1)?.toBigDecimal()
        return terms.all { term ->
            val rule = priceRule(term)
            when {
                rule != null -> amount != null && rule(amount)
                else -> fieldMatches(fields, term) || mealMatches(meals, term)
            }
        }
    }

    private fun fieldMatches(fields: List<String>, term: String): Boolean {
        val aliases = SYNONYMS[term] ?: setOf(term)
        return fields.any { field -> aliases.any { field.contains(it, ignoreCase = true) } }
    }

    private fun mealMatches(meals: List<String>, term: String): Boolean {
        val meal = MEALS[term] ?: MEALS.values.firstOrNull { it.equals(term, ignoreCase = true) } ?: return false
        return meals.any { it.equals(meal, ignoreCase = true) }
    }

    private fun priceRule(term: String): ((BigDecimal) -> Boolean)? {
        PRICE_RANGE.matchEntire(term)?.let {
            val (lo, hi) = it.groupValues.drop(1).map { part -> part.toBigDecimal() }
            return { value: BigDecimal -> value >= lo && value <= hi }
        }
        PRICE_CMP.matchEntire(term)?.let {
            val op = it.groupValues[1]
            val n = it.groupValues[2].toBigDecimal()
            return when (op) {
                "<=", "≤" -> { value: BigDecimal -> value <= n }
                "<" -> { value: BigDecimal -> value < n }
                ">=", "≥" -> { value: BigDecimal -> value >= n }
                else -> { value: BigDecimal -> value > n }
            }
        }
        PRICE_WORD.matchEntire(term)?.let {
            val n = it.groupValues[1].toBigDecimal()
            return when (it.groupValues[2].ifEmpty { it.groupValues[3] }) {
                "以内", "以下" -> { value: BigDecimal -> value <= n }
                "以上" -> { value: BigDecimal -> value >= n }
                "" -> { value: BigDecimal -> value.compareTo(n) == 0 }
                else -> null
            }
        }
        return null
    }

    private companion object {
        val AMOUNT = Regex("""^\s*(?:¥|￥|RMB|CNY)?\s*(\d+(?:\.\d+)?)\s*(?:元|块|人民币|RMB|CNY)?\s*$""", RegexOption.IGNORE_CASE)
        val PRICE_RANGE = Regex("""^(\d+(?:\.\d+)?)(?:元)?\s*[-~～至到]\s*(\d+(?:\.\d+)?)元$""")
        val PRICE_CMP = Regex("""^(<=|≤|<|>=|≥|>)\s*(\d+(?:\.\d+)?)(?:元)?$""")
        val PRICE_WORD = Regex("""^(\d+(?:\.\d+)?)(?:元(以内|以下|以上)?|(以内|以下|以上))$""")
        val MEALS = mapOf("早餐" to "BREAKFAST", "午餐" to "LUNCH", "晚餐" to "DINNER")
        val GROUP_WORDS = setOf("团餐", "小饭桌", "拼饭")
        val SYNONYMS = GROUP_WORDS.associateWith { GROUP_WORDS }
    }
}
