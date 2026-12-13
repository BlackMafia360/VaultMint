package com.example.features.autofill

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest
import java.util.Locale

data class InstalledBrowserCertInfo(
    val packageName: String,
    val appLabel: String,
    val certSha256: String,
    val isPinnedInBuild: Boolean,
    val isUserTrusted: Boolean
)

/**
 * Strict allowlist of browser packages whose ViewNode.webDomain may be trusted by Autofill.
 *
 * How to obtain a browser APK's real SHA-256 certificate fingerprint on a PC/terminal:
 * 1. Extract or locate the browser APK, then run:
 *      apksigner verify --print-certs <browser.apk>
 *    (or: adb shell dumpsys package com.android.chrome | grep -A5 "Signing Block" / keytool -printcert)
 * 2. Copy the 64-character SHA-256 hex digest (without colons, lowercase) into PINNED_BROWSER_CERT_SHA256 below.
 *
 * Placeholder strings are intentionally ignored by [isValidSha256Hex] until replaced with real hashes.
 * Users can also inspect and explicitly approve installed browsers inside Settings -> Android Autofill.
 */
object BrowserTrustAllowlist {

    val KNOWN_BROWSER_PACKAGES: Set<String> = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.chrome.canary",
        "com.brave.browser",
        "org.mozilla.firefox",
        "org.mozilla.firefox_beta",
        "com.microsoft.emmx",
        "com.sec.android.app.sbrowser",
        "com.duckduckgo.mobile.android",
        "com.opera.browser",
        "com.vivaldi.browser"
    )

    val PINNED_BROWSER_CERT_SHA256: Map<String, Set<String>> = mapOf(
        // Verified official release signing certificate SHA-256 fingerprints (lowercase hex)
        "com.android.chrome" to setOf("f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"),
        "com.chrome.beta" to setOf("REPLACE_WITH_REAL_CHROME_BETA_SHA256_CERT_HASH"),
        "com.brave.browser" to setOf("9c2db70513515fdbfbbc585b3edf3d7123d4dc67c94ffd306361c1d79bbf18ac"),
        "org.mozilla.firefox" to setOf("a78b62a5165b4494b2fead9e76a280d22d937fee6251aece599446b2ea319b04"),
        "com.microsoft.emmx" to setOf("REPLACE_WITH_REAL_EDGE_SHA256_CERT_HASH"),
        "com.sec.android.app.sbrowser" to setOf("REPLACE_WITH_REAL_SAMSUNG_INTERNET_SHA256_CERT_HASH"),
        "com.duckduckgo.mobile.android" to setOf(
            "054d3e5c2de78464b79bf934416c4230bba3e1651f928d15cd18934074e29b15",
            "bb7bb31c573c46a1da7fc5c528a6acf432108456feec50810c7f33694eb3d2d4"
        ),
        "com.opera.browser" to setOf("REPLACE_WITH_REAL_OPERA_SHA256_CERT_HASH"),
        "com.vivaldi.browser" to setOf("REPLACE_WITH_REAL_VIVALDI_SHA256_CERT_HASH")
    )

    fun normalizeSha256(raw: String): String =
        raw.replace(":", "").trim().lowercase(Locale.US)

    fun isValidSha256Hex(raw: String): Boolean {
        val norm = normalizeSha256(raw)
        return norm.length == 64 && norm.all { it in '0'..'9' || it in 'a'..'f' }
    }

    fun formatBindingKey(packageName: String, certSha256: String): String =
        "${packageName.trim()}|${normalizeSha256(certSha256)}"

    fun formatColonFingerprint(sha256Hex: String): String {
        val norm = normalizeSha256(sha256Hex).uppercase(Locale.US)
        return norm.chunked(2).joinToString(":")
    }

    fun getPackageSigningCertSha256(context: Context, packageName: String?): String? {
        if (packageName.isNullOrBlank()) return null
        return runCatching {
            val pm = context.packageManager
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                val signingInfo = info.signingInfo
                if (signingInfo?.hasMultipleSigners() == true) {
                    signingInfo.apkContentsSigners
                } else {
                    signingInfo?.signingCertificateHistory
                }
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return null
            val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
            digest.joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    fun isPinnedBrowserCertificate(packageName: String?, certSha256: String?): Boolean {
        if (packageName.isNullOrBlank() || certSha256.isNullOrBlank()) return false
        val norm = normalizeSha256(certSha256)
        if (!isValidSha256Hex(norm)) return false
        val pinnedHashes = PINNED_BROWSER_CERT_SHA256[packageName].orEmpty()
        return pinnedHashes.any { isValidSha256Hex(it) && normalizeSha256(it) == norm }
    }

    fun isTrustedBrowser(
        context: Context,
        packageName: String?,
        userTrustedBindings: Set<String> = emptySet()
    ): Boolean {
        if (packageName.isNullOrBlank() || packageName !in KNOWN_BROWSER_PACKAGES) return false
        val certSha256 = getPackageSigningCertSha256(context, packageName) ?: return false
        if (isPinnedBrowserCertificate(packageName, certSha256)) return true
        val bindingKey = formatBindingKey(packageName, certSha256)
        return bindingKey in userTrustedBindings
    }

    fun inspectInstalledKnownBrowsers(
        context: Context,
        userTrustedBindings: Set<String> = emptySet()
    ): List<InstalledBrowserCertInfo> {
        val pm = context.packageManager
        return KNOWN_BROWSER_PACKAGES.sorted().mapNotNull { pkg ->
            val appInfo = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
            val certSha256 = getPackageSigningCertSha256(context, pkg) ?: return@mapNotNull null
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkg)
            val pinned = isPinnedBrowserCertificate(pkg, certSha256)
            val userTrusted = formatBindingKey(pkg, certSha256) in userTrustedBindings
            InstalledBrowserCertInfo(
                packageName = pkg,
                appLabel = label,
                certSha256 = certSha256,
                isPinnedInBuild = pinned,
                isUserTrusted = userTrusted
            )
        }
    }
}
