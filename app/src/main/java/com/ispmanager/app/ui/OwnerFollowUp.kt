package com.ispmanager.app.ui

import com.ispmanager.app.data.DishWatch
import com.ispmanager.app.data.PayKind
import com.ispmanager.app.data.Sector
import com.ispmanager.app.data.Subscriber
import com.ispmanager.app.data.payStatus
import java.time.LocalDate

internal enum class OwnerTaskKind { SECTOR_DOWN, DISH_DOWN, CAPACITY, UNPAID }
internal data class OwnerTask(val kind: OwnerTaskKind, val id: String, val label: String, val count: Int = 0)

internal fun ownerFollowUps(sectors: List<Sector>, dishes: List<DishWatch>, subscribers: List<Subscriber>, today: LocalDate): List<OwnerTask> {
    val linked = subscribers.groupingBy { it.info.sector }.eachCount()
    val users = subscribers.associateBy { it.username }
    val down = sectors.filter { it.isDown }.sortedByDescending { linked[it.num] ?: 0 }
    val downNumbers = down.map { it.num }.toSet()
    return buildList {
        for (sector in down) add(OwnerTask(OwnerTaskKind.SECTOR_DOWN, sector.id, sectorTitle(sector.num, sector.name), linked[sector.num] ?: 0))
        for (dish in dishes.filter { it.isDown }) {
            val sub = users[dish.user]
            if (sub?.info?.sector !in downNumbers) add(OwnerTask(OwnerTaskKind.DISH_DOWN, sub?.id.orEmpty(), sub?.label ?: dish.host))
        }
        for (sector in sectors.filter { !it.isDown && it.max > 0 }) {
            val count = linked[sector.num] ?: 0
            if (count.toLong() * 10 >= sector.max.toLong() * 9)
                add(OwnerTask(OwnerTaskKind.CAPACITY, sector.id, sectorTitle(sector.num, sector.name), count))
        }
        for (sub in subscribers) {
            if (!sub.disabled && payStatus(sub.info, today).kind == PayKind.UNPAID)
                add(OwnerTask(OwnerTaskKind.UNPAID, sub.id, sub.label))
        }
    }
}
