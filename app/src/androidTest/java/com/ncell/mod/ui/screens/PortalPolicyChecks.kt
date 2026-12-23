package com.ncell.mod.ui.screens

import android.net.Uri

/** Run in an offline Android test process. No WebView, account or network needed. */
internal fun checkPortalPolicy() {
    val origin = "https://sajeeb.com.np"
    for (route in listOf(
        "/index.php?MSISDN=sample%2Bvalue%2Fmore%3D",
        "/check-in?action=status", "/arcade/downloads.js", "/quests?event=completed",
        "/ranks?page=1", ":443/assets/app.css", "/api?action=claim",
    )) check(PortalPolicy.allowed(Uri.parse(origin + route))) { route }

    for (route in listOf(
        "/ads.js?v=2", "/%61nalytics.php", "/tracker.js", "/pageView", "/api/log_event",
        "/api?action=trackRouteView", "/api?foo=1&event=page_view", "/?action=track_event",
        "/?gclid=test", "/?fbclid=test", "/?utm_source=sample", "/?%61ction=telemetry",
        ":8080/", ".example.org/", "@example.org/",
    )) check(!PortalPolicy.allowed(Uri.parse(origin + route))) { route }

    for (url in listOf("http://sajeeb.com.np/", "https://user@sajeeb.com.np/", "file:///index.html"))
        check(!PortalPolicy.allowed(Uri.parse(url))) { url }
}
