package com.ncell.mod.ui.screens

import android.net.Uri
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

/** Installed only when the user opens the hosted portal. No request URLs are logged. */
internal object PortalPolicy : ServiceWorkerClient() {
    private val blocked = Regex(
        """(?:^|[/_.-])(?:adserver|adservice|ads|adverts?|advertising|adsbygoogle|analytics|beacon|collect|doubleclick|gtag|gtm|hotjar|log[-_]?event|page[-_]?view|pixel|sentry|telemetry|track(?:er|ing|event|routeview)?)(?:[/_.-]|$)""",
        RegexOption.IGNORE_CASE
    )

    private val trackingQuery = Regex(
        """(?:^|&)(?:(?:utm_[a-z_]+|gclid|fbclid|msclkid)=|(?:action|event|method)=(?:track(?:[-_]?(?:event|routeview))?|analytics|telemetry|page[-_]?view|beacon|log[-_]?event)(?:&|$))""",
        RegexOption.IGNORE_CASE
    )

    fun install() {
        ServiceWorkerController.getInstance().apply {
            serviceWorkerWebSettings.allowFileAccess = false
            serviceWorkerWebSettings.allowContentAccess = false
            setServiceWorkerClient(this@PortalPolicy)
        }
    }

    fun allowed(uri: Uri): Boolean {
        if (uri.scheme != "https" || (uri.port != -1 && uri.port != 443) || uri.userInfo != null) return false
        if (uri.host != "sajeeb.com.np") return false
        if (blocked.containsMatchIn(uri.path.orEmpty())) return false
        val query = uri.query ?: return true
        return !trackingQuery.containsMatchIn(query)
    }

    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        if (allowed(request.url)) return null
        // The portal imports these two exports before it renders the first route.
        if (request.url.host == "sajeeb.com.np" && request.url.lastPathSegment == "ads.js") {
            return WebResourceResponse("application/javascript", "UTF-8", ByteArrayInputStream("export function trackRouteView() {} export function mountAdSlot() { return () => {} }".toByteArray()))
        }
        return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    // Limit decoration and expensive background compositing. Gameplay canvases stay intact.
    const val LIGHT_PAGE = """
    (() => {
        if (!document.head || document.getElementById('ncell-light')) return;
        // Cover browser channels outside shouldInterceptRequest once the page commits.
        const policy = document.createElement('meta');
        policy.httpEquiv = 'Content-Security-Policy';
        policy.content = "connect-src 'self'; frame-src 'self'; object-src 'none'; img-src 'self' data: blob:; media-src 'self' blob: data:";
        document.head.appendChild(policy);
        const style = document.createElement('style');
        style.id = 'ncell-light';
        document.head.appendChild(style);
        const sheet = style.sheet;
        const rules = [
            '#xmas-snow-canvas, .xmas-bulb, .snowflake, .confetti, .ad-banner, .ad-slot, ins.adsbygoogle, [data-ad-slot], [data-ad-client] {display:none!important}',
            '*, *::before, *::after {backdrop-filter:none!important;-webkit-backdrop-filter:none!important;filter:none!important;box-shadow:none!important;text-shadow:none!important;scroll-behavior:auto!important}',
            'body, body * {background-attachment:scroll!important}',
            'button, [role=button] {touch-action:manipulation;transition:transform 90ms ease-out!important}',
            'button::before,button::after,[role=button]::before,[role=button]::after,[class*=shimmer],[class*=shine] {animation:none!important;transition:none!important}',
            'nav, [role=navigation] {transform:translateZ(0)}',
            'button:active {transform:scale(.98)}'
        ];
        if (sheet) for (const rule of rules) sheet.insertRule(rule, sheet.cssRules.length);
        // Leave finite animations and game interactions alone. Stop looping CSS decorations.
        const quiet = a => {
            if (a instanceof CSSAnimation && a.effect && a.effect.getTiming().iterations === Infinity) a.pause();
        };
        if (document.getAnimations) {
            document.getAnimations().forEach(quiet);
            document.addEventListener('animationstart', e => {
                if (e.pseudoElement) document.getAnimations().forEach(quiet);
                else e.target.getAnimations().forEach(quiet);
            }, true);
        }
        const trimSnow = () => {
            const snow = document.getElementById('xmas-snow-canvas');
            if (snow) { snow.width = 0; snow.height = 0; snow.hidden = true; }
        };
        trimSnow();
        addEventListener('load',trimSnow,{once:true});
    })()
    """
}
