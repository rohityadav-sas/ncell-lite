package com.ncell.mod.core

import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Standalone JVM check. Compile alongside NepalTime.kt and run NepalTimeChecksKt. */
fun main() {
    val workers = Executors.newFixedThreadPool(4)
    try {
        workers.invokeAll(List(4) {
            Callable {
                repeat(50) {
                    check(NepalTime.formatFriendlyDate("2024-12-31T18:14:59Z") == "31 Dec 2024")
                    check(NepalTime.formatFriendlyDate("2024-12-31T18:15:00.000Z") == "01 Jan 2025")
                    check(NepalTime.formatFriendlyDate("2024-12-31T18:15:00") == "31 Dec 2024")
                    check(NepalTime.formatSlashDate("29/02/2024") == "2024/02/29")
                    check(NepalTime.parseDate("2025-02-29") == null)
                    check(NepalTime.formatFriendlyDate("Dec 8 2026 01:15:00") == "08 Dec 2026")
                    check(NepalTime.formatFriendlyDate("invalid") == "invalid")
                    check(NepalTime.formatRemainingHint(" NULL ").isEmpty())
                    check(NepalTime.formatRechargeDate("20240229231501") == "Feb 29, 2024 | 23:15")
                    check(NepalTime.formatRechargeDate("20230229231501") == "20230229231501")
                }
            }
        }).forEach { it.get() }
    } finally {
        workers.shutdown()
    }
}
