package dev.nullsect0r.logbook.core.update

/**
 * Release helpers for the GitHub self-updater. The MileageTracker repo also publishes the web
 * app's Docker releases (v*.*.*), so the phone only looks at tags starting with `android-v`.
 */
object AppUpdate {
    const val TAG_PREFIX = "android-v"

    fun isAndroidTag(tag: String) = tag.startsWith(TAG_PREFIX)

    /** android-vX.Y.Z → X·10000 + Y·100 + Z; null for anything else (pre-release suffixes too). */
    fun versionCode(tag: String): Int? {
        if (!isAndroidTag(tag.trim())) return null
        val m = Regex("""^(\d+)\.(\d+)\.(\d+)$""").find(tag.trim().removePrefix(TAG_PREFIX)) ?: return null
        val (a, b, c) = m.destructured
        return a.toInt() * 10000 + b.toInt() * 100 + c.toInt()
    }

    fun version(tag: String) = tag.removePrefix(TAG_PREFIX)

    /** Local builds (versionCode 1) never offer updates. */
    fun isNewer(tag: String, installed: Int): Boolean {
        if (installed <= 1) return false
        return (versionCode(tag) ?: return false) > installed
    }

    data class Candidate(val tag: String, val draft: Boolean, val prerelease: Boolean)

    /** The newest stable Android release from a /releases listing, or null. */
    fun pickRelease(releases: List<Candidate>): Candidate? = releases
        .filter { !it.draft && !it.prerelease && versionCode(it.tag) != null }
        .maxByOrNull { versionCode(it.tag)!! }

    fun pickApk(tag: String, names: List<String>): String? {
        val v = version(tag)
        return names.firstOrNull { it == "Logbook-$v.apk" }
    }

    /** The hash for [file] in a SHA256SUMS text (`<hex>  <name>` per line). */
    fun sha256For(sums: String, file: String): String? = sums.lineSequence()
        .map { it.trim().split(Regex("""\s+\*?"""), limit = 2) }
        .firstOrNull { it.size == 2 && it[1].trim() == file }?.get(0)?.lowercase()
}
