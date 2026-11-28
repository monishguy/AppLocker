package com.monish.applocker.core.util

import com.monish.applocker.core.model.AppEntry
import com.monish.applocker.core.model.SortMode
import java.text.Collator
import java.util.Locale

/** 列表排序：默认按中文名称拼音升序，同音按包名兜底保证稳定。 */
object AppSorter {

    private fun collator(): Collator = Collator.getInstance(Locale.CHINA).apply {
        strength = Collator.SECONDARY
        decomposition = Collator.CANONICAL_DECOMPOSITION
    }

    fun sort(entries: List<AppEntry>, mode: SortMode): List<AppEntry> = when (mode) {
        SortMode.NAME_ASC -> entries.sortedWith { a, b -> compareLabel(a.label, b.label) }
        SortMode.NAME_DESC -> entries.sortedWith { a, b -> compareLabel(b.label, a.label) }
        SortMode.LAST_UNLOCKED -> entries.sortedWith(
            compareByDescending<AppEntry> { it.config.lastUnlockAt ?: Long.MIN_VALUE }
                .thenBy { it.label },
        )

        SortMode.ADDED -> entries.sortedWith(
            compareByDescending<AppEntry> { it.config.addedAt }
                .thenBy { it.label },
        )
    }

    fun compareLabel(a: String, b: String): Int {
        val byCollation = collator().compare(a, b)
        return if (byCollation != 0) byCollation else a.compareTo(b)
    }
}
