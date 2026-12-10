package com.ispmanager.app.ui

import com.ispmanager.app.data.DishWatch
import com.ispmanager.app.data.PayInfo
import com.ispmanager.app.data.Sector
import com.ispmanager.app.data.Subscriber
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class OwnerFollowUpTest {
    private val today = LocalDate.of(2026, 12, 8)

    private fun sector(n: Int, status: String, max: Int = 0) =
        Sector("S$n", "10.0.0.$n", n, "Tower $n", "", "", "", null, max, "", status, "", "")

    private fun subscriber(user: String, n: Int) =
        Subscriber(user, user, "", false, "", PayInfo(name = user, sector = n, day = 20), false, "", "")

    @Test fun sectorOutageGroupsLinkedDishesAndPrioritizesAffectedSubscriptions() {
        val subscribers = listOf(subscriber("one", 1), subscriber("two", 2), subscriber("three", 2), subscriber("four", 3))
        val dishes = subscribers.map { DishWatch(it.id, "", it.username, "down", "") }
        val tasks = ownerFollowUps(listOf(sector(1, "down"), sector(2, "down"), sector(3, "up", 1)), dishes, subscribers, today)
        assertEquals(listOf("S2", "S1", "four", "S3"), tasks.map { it.id })
        assertEquals(listOf(2, 1, 0, 1), tasks.map { it.count })
        assertEquals(OwnerTaskKind.DISH_DOWN, tasks[2].kind)
        assertEquals(OwnerTaskKind.CAPACITY, tasks.last().kind)
    }

    @Test fun collectionQueueUsesBillingStateAndIgnoresDisabledSubscribers() {
        val due = subscriber("due", 1).let { it.copy(info = it.info.copy(day = 1)) }
        val paid = due.copy(id = "paid", info = due.info.withMonth(2026, 12, true))
        val grace = due.copy(id = "extended", info = due.info.copy(until = today))
        val disabled = due.copy(id = "disabled", disabled = true)
        val tasks = ownerFollowUps(emptyList(), emptyList(), listOf(paid, disabled, due, grace), today)
        assertEquals(listOf("due"), tasks.map { it.id })
        assertEquals(OwnerTaskKind.UNPAID, tasks.single().kind)
    }
}
