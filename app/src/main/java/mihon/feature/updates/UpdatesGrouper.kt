package mihon.feature.updates

import eu.kanade.presentation.updates.UpdatesUiModel
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.datetime.LocalDate

/**
 * Groups same-day updates for the same manga into collapsible group headers when
 * [groupByManga] is enabled and a manga has 2 or more chapters on the same date.
 */
object UpdatesGrouper {

    fun buildUiModels(
        items: List<UpdatesItem>,
        groupByManga: Boolean,
        expandedGroupKeys: Set<String>,
    ): List<UpdatesUiModel> {
        if (items.isEmpty()) return emptyList()

        val result = ArrayList<UpdatesUiModel>(items.size + 8)
        var currentDate: LocalDate? = null

        if (!groupByManga) {
            for (item in items) {
                val date = item.update.dateFetch.toLocalDate()
                if (date != currentDate) {
                    result.add(UpdatesUiModel.Header(date))
                    currentDate = date
                }
                result.add(UpdatesUiModel.Item(item))
            }
            return result
        }

        // Partition by date while preserving descending recency order
        val byDate = LinkedHashMap<LocalDate, MutableList<UpdatesItem>>()
        for (item in items) {
            val date = item.update.dateFetch.toLocalDate()
            byDate.getOrPut(date) { mutableListOf() }.add(item)
        }

        for ((date, dayItems) in byDate) {
            result.add(UpdatesUiModel.Header(date))
            // Group by mangaId within the same day, preserving first-seen order
            val byManga = LinkedHashMap<Long, MutableList<UpdatesItem>>()
            for (item in dayItems) {
                byManga.getOrPut(item.update.mangaId) { mutableListOf() }.add(item)
            }
            for ((mangaId, mangaItems) in byManga) {
                if (mangaItems.size == 1) {
                    result.add(UpdatesUiModel.Item(mangaItems.first()))
                } else {
                    val key = groupKey(date, mangaId)
                    val expanded = key in expandedGroupKeys
                    result.add(
                        UpdatesUiModel.Group(
                            key = key,
                            date = date,
                            items = mangaItems,
                            expanded = expanded,
                        ),
                    )
                    if (expanded) {
                        for (child in mangaItems) {
                            result.add(UpdatesUiModel.Item(child, isChild = true))
                        }
                    }
                }
            }
        }

        return result
    }

    fun groupKey(date: LocalDate, mangaId: Long): String = "$date:$mangaId"

    fun chapterRangeSummary(items: List<UpdatesItem>): String {
        if (items.isEmpty()) return ""
        val first = items.first().update.chapterName.trim()
        val last = items.last().update.chapterName.trim()
        return if (items.size == 1 || first == last) {
            first
        } else {
            "$last – $first"
        }
    }
}
