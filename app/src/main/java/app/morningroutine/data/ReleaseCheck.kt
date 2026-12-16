package app.morningroutine.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** A tagged release on GitHub with its signed APK. */
data class ReleaseInfo(
    val tag: String,
    val versionName: String,
    val versionCode: Long,
    val apkUrl: String,
    val apkSize: Long,
    /** Lower-case hex SHA-256 of the APK, when GitHub reports one. */
    val sha256: String?,
    val notes: String,
)

/**
 * Reads GitHub's "latest release" answer. Only proper version releases count: a tag like
 * `v1.2.0`, not a draft or prerelease (the rolling `latest` build from main is a prerelease).
 * The APK's name ends in its version code (`MorningRoutine-1.2.0-57.apk`), which is what decides
 * whether it is newer, since Android only installs a higher version code over the old app.
 */
object ReleaseCheck {
    private val TAG = Regex("""^v(\d+\.\d+\.\d+)$""")
    private val APK = Regex("""^MorningRoutine-(?:.+-)?(\d+)\.apk$""")
    private val SHA = Regex("""^sha256:([0-9a-f]{64})$""")

    fun parseLatest(json: String): ReleaseInfo? {
        val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        fun JsonObject.str(k: String) = runCatching { this[k]?.jsonPrimitive?.content }.getOrNull()
        fun JsonObject.bool(k: String) = runCatching { this[k]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true

        if (root.bool("draft") || root.bool("prerelease")) return null
        val tag = root.str("tag_name") ?: return null
        val version = TAG.matchEntire(tag)?.groupValues?.get(1) ?: return null
        val assets = root["assets"] as? JsonArray ?: return null
        for (a in assets) {
            val o = a as? JsonObject ?: continue
            val name = o.str("name") ?: continue
            val code = APK.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull() ?: continue
            val url = o.str("browser_download_url") ?: continue
            if (!url.startsWith("https://github.com/")) continue
            return ReleaseInfo(
                tag = tag,
                versionName = version,
                versionCode = code,
                apkUrl = url,
                apkSize = runCatching { o["size"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: -1,
                sha256 = o.str("digest")?.lowercase()?.let { SHA.matchEntire(it)?.groupValues?.get(1) },
                notes = root.str("body").orEmpty(),
            )
        }
        return null
    }

    fun isNewer(release: ReleaseInfo, installedVersionCode: Long) = release.versionCode > installedVersionCode
}
