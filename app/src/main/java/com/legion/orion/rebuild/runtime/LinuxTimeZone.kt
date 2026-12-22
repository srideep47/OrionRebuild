package com.legion.orion.rebuild.runtime

import java.util.TimeZone
import kotlin.math.abs

/** Android keeps some old city names that Ubuntu moved out of its standard time zone package. */
private val renamedZones = mapOf(
    "Asia/Calcutta" to "Asia/Kolkata", "Asia/Katmandu" to "Asia/Kathmandu", "Asia/Rangoon" to "Asia/Yangon",
    "Asia/Saigon" to "Asia/Ho_Chi_Minh", "Europe/Kiev" to "Europe/Kyiv", "Atlantic/Faeroe" to "Atlantic/Faroe",
    "America/Buenos_Aires" to "America/Argentina/Buenos_Aires", "America/Godthab" to "America/Nuuk",
    "Pacific/Ponape" to "Pacific/Pohnpei", "Pacific/Truk" to "Pacific/Chuuk", "Africa/Asmera" to "Africa/Asmara",
)

/** The phone's time zone as Linux programs understand it. A zone Ubuntu does not know becomes its current offset. */
internal fun linuxTimeZone(zone: TimeZone, now: Long = System.currentTimeMillis(), known: (String) -> Boolean): String {
    listOfNotNull(zone.id, renamedZones[zone.id]).firstOrNull(known)?.let { return it }
    val minutes = zone.getOffset(now) / 60_000
    val clock = "%02d:%02d".format(java.util.Locale.ROOT, abs(minutes) / 60, abs(minutes) % 60)
    val east = minutes >= 0
    // POSIX counts west as positive, the reverse of the name people read.
    return "<${if (east) "+" else "-"}${clock.replace(":", "")}>${if (east) "-" else ""}$clock"
}
