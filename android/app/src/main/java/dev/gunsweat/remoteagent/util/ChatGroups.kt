package dev.gunsweat.remoteagent.util

import dev.gunsweat.remoteagent.data.SessionInfo
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Sorts the chats into the sections of the list. */
object ChatGroups {
    const val ASKING = "Needs you"
    const val WORKING = "Working"

    data class Group(val title: String, val chats: List<SessionInfo>)

    fun build(
        chats: List<SessionInfo>,
        asking: Set<String>,
        working: Set<String>,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): List<Group> = chats
        .sortedByDescending { it.time.updated }
        .groupBy {
            val day = Instant.ofEpochMilli(it.time.updated).atZone(zone).toLocalDate()
            when {
                it.id in asking -> 0
                it.id in working -> 1
                !day.isBefore(today) -> 2
                day == today.minusDays(1) -> 3
                day.isAfter(today.minusDays(7)) -> 4
                else -> 5
            }
        }
        .toSortedMap()
        .map { (index, group) -> Group(listOf(ASKING, WORKING, "Today", "Yesterday", "This week", "Older")[index], group) }
}
