package com.example.vpn

import java.util.Locale

object WebDomainPolicy {

    /**
     * Domains explicitly blocked even if any parent/sibling domain appears in an allowlist.
     */
    private val EXPLICITLY_BLOCKED_DOMAINS = setOf(
        "google.com",
        "google.com.vn",
        "news.zing.vn",
        "zingnews.vn",
        "znews.vn",
        "mp3.zing.vn",
        "tv.zing.vn",
        "youtube.com",
        "youtu.be",
        "googlevideo.com",
        "youtubei.googleapis.com",
        "ytimg.com",
        "facebook.com",
        "fb.com",
        "fb.watch",
        "instagram.com",
        "threads.net",
        "tiktok.com",
        "tiktokv.com",
        "vnexpress.net",
        "tuoitre.vn",
        "thanhnien.vn",
        "dantri.com.vn",
        "kenh14.vn",
        "24h.com.vn",
        "vietnamnet.vn"
    )

    /**
     * Exact hostnames required for Android push notifications, OS connectivity checks,
     * and non-browsing chat transports. Evaluated before EXPLICITLY_BLOCKED_DOMAINS so
     * mtalk.google.com works while google.com / www.google.com / search.google.com remain blocked.
     */
    private val ESSENTIAL_EXACT_ALLOWED_HOSTS = setOf(
        "mtalk.google.com",
        "alt1-mtalk.google.com",
        "alt2-mtalk.google.com",
        "alt3-mtalk.google.com",
        "alt4-mtalk.google.com",
        "alt5-mtalk.google.com",
        "alt6-mtalk.google.com",
        "alt7-mtalk.google.com",
        "alt8-mtalk.google.com",
        "fcm.googleapis.com",
        "firebaseinstallations.googleapis.com",
        "firebaseremoteconfig.googleapis.com",
        "connectivitycheck.gstatic.com",
        "connectivitycheck.android.com",
        "clients3.google.com",
        "clients4.google.com",
        "android.clients.google.com",
        "time.android.com",
        "time.google.com",
        "mqtt-mini.facebook.com",
        "edge-chat.facebook.com",
        "graph.facebook.com",
        "b-graph.facebook.com",
        "rupload.facebook.com"
    )

    /**
     * Strict essential messaging domains allowed during active Detox so Zalo/chat/calls
     * continue working while arbitrary web links (google.com, news, social, shortlinks)
     * fail to resolve inside in-app WebViews.
     */
    private val ESSENTIAL_ALLOWED_DOMAINS = setOf(
        // Zalo core chat, calls, auth, CDN media
        "zalo.me",
        "zaloapp.com",
        "zadn.vn",
        "zdn.vn",
        "zing.vn",
        "vng.vn",
        "vngcloud.vn",
        "zalo.ai",
        "zalopay.vn",
        // Other common chat transports (without opening web portals)
        "telegram.org",
        "tdesktop.com",
        "telesco.pe",
        "whatsapp.net",
        "whatsapp.com",
        "viber.com",
        "signal.org",
        "whispersystems.org",
        "line.me",
        "line-apps.com",
        "line-scdn.net",
        "fbcdn.net"
    )

    /**
     * Default apps that commonly open web links inside in-app WebViews (Zalo, Messenger, etc.).
     * Only these selected apps (plus installed browsers) are routed through the DNS filter VPN;
     * every other app on the device uses normal network directly so nothing breaks.
     */
    val DEFAULT_WEB_FILTER_PACKAGES = setOf(
        "com.zing.zalo",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.facebook.katana",
        "com.facebook.lite",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.viber.voip",
        "jp.naver.line.android",
        "com.instagram.android",
        "com.instagram.barcelona",
        "com.zhiliaoapp.musically",
        "com.ss.android.ugc.trill"
    )

    /**
     * Packages that must NEVER be routed into the strict DNS filter VPN (banking, e-wallets,
     * ride-hailing, maps, core OS services) even if added accidentally.
     * Note: "com.zing.zalo" is never exempted.
     */
    private val BYPASS_PACKAGE_EXACT = setOf(
        "android",
        "com.android.systemui",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.apps.maps",
        "com.grabtaxi.passenger",
        "vn.be.app",
        "com.vinfast.xanhsm",
        "vn.com.vng.zalopay",
        "com.mservice.momotransfer",
        "com.vnpay.ewallet",
        "com.VCB",
        "vn.com.techcombank.bb.app",
        "com.mbmobile",
        "com.vnpay.bidv",
        "com.vietinbank.ipay",
        "mobile.acb.com.vn",
        "com.tpb.mb.gprsandroid",
        "com.vnpay.vpbankonline",
        "com.sacombank.ewallet",
        "vn.vib.myvib2",
        "com.hdbank.app",
        "vn.com.ocb.awe",
        "vn.com.msb.smartBanking",
        "com.shb.mbanking",
        "com.vnpay.Agribank3g"
    )

    private val BYPASS_KEYWORDS = listOf(
        "vietcombank",
        "techcombank",
        "mbbank",
        "mbmobile",
        "vietinbank",
        "bidv",
        "vpbank",
        "tpbank",
        "sacombank",
        "hdbank",
        "agribank",
        "eximbank",
        "zalopay",
        "momotransfer",
        "vnpay",
        "napas",
        "smartbanking",
        "digibank",
        "ipay",
        "ewallet",
        "grabtaxi"
    )

    fun isDomainAllowed(rawHost: String): Boolean {
        val host = rawHost.trim().trimEnd('.').lowercase(Locale.US)
        if (host.isEmpty()) return false

        // 1. Exact push-notification, connectivity check, and chat transport endpoints
        if (host in ESSENTIAL_EXACT_ALLOWED_HOSTS) {
            return true
        }

        // 2. Explicitly blocked web/search/news/social domains always lose
        if (matchesAnyDomain(host, EXPLICITLY_BLOCKED_DOMAINS)) {
            return false
        }

        // 3. Strict allowlist: only essential messaging domains resolve
        return matchesAnyDomain(host, ESSENTIAL_ALLOWED_DOMAINS)
    }

    fun shouldBypassVpnForPackage(packageName: String): Boolean {
        if (packageName == "com.zing.zalo") return false
        if (packageName in BYPASS_PACKAGE_EXACT) return true
        val lower = packageName.lowercase(Locale.US)
        return BYPASS_KEYWORDS.any { kw -> lower.contains(kw) }
    }

    /**
     * Resolves the exact set of installed packages to pass into VpnService.Builder.addAllowedApplication.
     * Any app outside the returned set completely bypasses the VPN and keeps normal internet.
     */
    fun resolveVpnTargetPackages(
        ownPackage: String,
        configuredWebFilterPackages: Set<String>,
        installedPackages: Set<String>,
        browserPackages: Set<String>
    ): Set<String> {
        val candidates = LinkedHashSet<String>(configuredWebFilterPackages.size + browserPackages.size)
        candidates.addAll(configuredWebFilterPackages)
        candidates.addAll(browserPackages)

        return candidates.filterTo(LinkedHashSet()) { pkg ->
            pkg.isNotBlank() &&
                pkg != ownPackage &&
                pkg in installedPackages &&
                !shouldBypassVpnForPackage(pkg)
        }
    }

    private fun matchesAnyDomain(host: String, domainSet: Set<String>): Boolean {
        if (host in domainSet) return true
        for (domain in domainSet) {
            if (host.endsWith(".$domain")) return true
        }
        return false
    }
}
