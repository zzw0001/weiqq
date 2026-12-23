package io.github.imnotify.app.update

import android.os.SystemClock
import io.github.imnotify.app.BuildConfig
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseInfo(
	val tag: String,
	val version: String,
	val name: String,
	val notes: String,
	val htmlUrl: String,
	val apkName: String,
	val apkUrl: String,
	val apkSize: Long,
)

/**
 * Reads the latest published GitHub Release and downloads its APK asset.
 * GitHub is accessed through public China-friendly mirrors first, with the direct origin URL as
 * the last fallback. The repository must be public for unauthenticated release access.
 */
object UpdateChecker {
	private const val API_PATH = "https://api.github.com/repos/zzw0001/weiqq/releases/latest"
	private const val RELEASE_DOWNLOAD_BASE = "https://github.com/zzw0001/weiqq/releases/download"
	private const val MAX_REDIRECTS = 5

	private val API_URLS = listOf(
		"https://gh-proxy.com/$API_PATH",
		API_PATH,
	)

	private val DOWNLOAD_MIRROR_PREFIXES = listOf(
		"https://gh-proxy.com/",
		"https://ghproxy.net/",
		"https://ghproxy.io/",
		"",
	)

	fun normalizeVersion(tag: String): String = tag.trim().trimStart('v', 'V')

	fun compareVersions(latest: String, current: String): Int {
		val left = segments(latest)
		val right = segments(current)
		for (i in 0 until maxOf(left.size, right.size)) {
			val l = left.getOrElse(i) { 0 }
			val r = right.getOrElse(i) { 0 }
			if (l != r) return if (l > r) 1 else -1
		}
		return 0
	}

	fun isNewer(latest: String, current: String): Boolean = compareVersions(latest, current) > 0

	private fun segments(version: String): List<Int> =
		normalizeVersion(version).split(Regex("[^0-9]+"))
			.filter { it.isNotEmpty() }
			.mapNotNull { it.toIntOrNull() }

	fun safeApkName(release: ReleaseInfo): String {
		val raw = release.apkName.ifBlank { "WQ-${release.tag}.apk" }
		var safe = raw.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
		if (safe.isEmpty()) safe = "WQ-${release.version}.apk"
		if (!safe.endsWith(".apk", ignoreCase = true)) safe += ".apk"
		return safe.takeLast(120)
	}

	fun fetchLatest(): ReleaseInfo {
		var lastFailure: Throwable? = null
		for (apiUrl in API_URLS) {
			try {
				return fetchLatestFrom(apiUrl)
			} catch (failure: Throwable) {
				lastFailure = failure
			}
		}
		throw IOException(lastFailure?.message ?: "update check failed", lastFailure)
	}

	private fun fetchLatestFrom(apiUrl: String): ReleaseInfo {
		val connection = openConnection(apiUrl, "application/vnd.github+json")
		try {
			val text = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
			val root = JSONObject(text)
			val tag = root.optString("tag_name").trim()
			if (tag.isEmpty()) throw IOException("missing release tag")
			val version = normalizeVersion(tag)
			val notes = root.optString("body", "")
			val htmlUrl = root.optString("html_url", "")
			var apkName = ""
			var apkUrl = ""
			var apkSize = 0L
			val assets = root.optJSONArray("assets")
			if (assets != null) {
				for (i in 0 until assets.length()) {
					val asset = assets.optJSONObject(i) ?: continue
					val name = asset.optString("name", "")
					if (!name.endsWith(".apk", ignoreCase = true)) continue
					val url = asset.optString("browser_download_url", "")
					if (url.isEmpty()) continue
					val prefer = name.startsWith("WQ-", ignoreCase = true)
					if (apkUrl.isEmpty() || (prefer && !apkName.startsWith("WQ-", ignoreCase = true))) {
						apkName = name
						apkUrl = url
						apkSize = asset.optLong("size", 0L)
					}
				}
			}
			if (apkUrl.isEmpty()) {
				apkName = "WQ-$tag.apk"
				apkUrl = "$RELEASE_DOWNLOAD_BASE/$tag/$apkName"
			}
			return ReleaseInfo(
				tag = tag,
				version = version,
				name = root.optString("name", tag),
				notes = notes,
				htmlUrl = htmlUrl,
				apkName = apkName,
				apkUrl = apkUrl,
				apkSize = apkSize,
			)
		} finally {
			connection.disconnect()
		}
	}

	/** Downloads via mirrors first, validating the ZIP/APK header and expected size. */
	fun downloadApk(urlString: String, destination: File, expectedSize: Long = 0L,
			onProgress: (Int) -> Unit) {
		var lastFailure: Throwable? = null
		for (candidate in downloadCandidates(urlString)) {
			try {
				downloadFrom(candidate, destination, expectedSize, onProgress)
				return
			} catch (failure: Throwable) {
				lastFailure = failure
			}
		}
		throw IOException(lastFailure?.message ?: "update download failed", lastFailure)
	}

	private fun downloadCandidates(urlString: String): List<String> {
		val out = LinkedHashSet<String>()
		for (prefix in DOWNLOAD_MIRROR_PREFIXES) {
			out.add(prefix + urlString)
		}
		return out.toList()
	}

	private fun downloadFrom(urlString: String, destination: File, expectedSize: Long,
			onProgress: (Int) -> Unit) {
		val parent = destination.parentFile
		if (parent != null && !parent.exists() && !parent.mkdirs()) throw IOException("cannot create update directory")
		val part = File(parent, destination.name + ".part")
		if (part.exists()) part.delete()
		var connection: HttpURLConnection? = null
		try {
			connection = openConnection(urlString, "application/octet-stream")
			val total = connection.contentLengthLong.takeIf { it > 0L } ?: expectedSize
			connection.inputStream.use { input ->
				FileOutputStream(part).use { output ->
					val buffer = ByteArray(32 * 1024)
					var downloaded = 0L
					var lastPercent = Int.MIN_VALUE
					var lastReport = 0L
					while (true) {
						val count = input.read(buffer)
						if (count < 0) break
						if (count == 0) continue
						output.write(buffer, 0, count)
						downloaded += count
						val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else -1
						val now = SystemClock.elapsedRealtime()
						if (percent != lastPercent && (percent < 0 || now - lastReport >= 120L)) {
							lastPercent = percent
							lastReport = now
							onProgress(percent)
						}
					}
				}
			}
			if (!part.isFile || part.length() <= 0L) throw IOException("empty update package")
			if (expectedSize > 0L && part.length() != expectedSize) throw IOException("update size mismatch")
			if (!hasZipHeader(part)) throw IOException("invalid update package")
			if (destination.exists()) destination.delete()
			if (!part.renameTo(destination)) {
				part.copyTo(destination, overwrite = true)
				part.delete()
			}
			onProgress(100)
		} catch (failure: Throwable) {
			if (part.exists()) part.delete()
			onProgress(-1)
			throw if (failure is IOException) failure else IOException(failure.message, failure)
		} finally {
			connection?.disconnect()
		}
	}

	private fun hasZipHeader(file: File): Boolean {
		return try {
			val header = ByteArray(4)
			file.inputStream().use { input ->
				if (input.read(header) != 4) return false
			}
			header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
				header[2] == 0x03.toByte() && header[3] == 0x04.toByte()
		} catch (_: Throwable) {
			false
		}
	}

	private fun openConnection(urlString: String, accept: String?): HttpURLConnection {
		var url = URL(urlString)
		var redirects = 0
		while (true) {
			val connection = url.openConnection() as? HttpURLConnection
				?: throw IOException("unsupported update url")
			connection.connectTimeout = 10_000
			connection.readTimeout = 20_000
			connection.instanceFollowRedirects = false
			connection.setRequestProperty("User-Agent", "WQ-Updater/${BuildConfig.VERSION_NAME}")
			if (accept != null) connection.setRequestProperty("Accept", accept)
			val code = connection.responseCode
			if (code in 300..399) {
				val location = connection.getHeaderField("Location")
				connection.disconnect()
				if (location.isNullOrBlank() || ++redirects > MAX_REDIRECTS) throw IOException("http $code")
				url = URL(url, location)
				continue
			}
			if (code != HttpURLConnection.HTTP_OK) {
				connection.disconnect()
				throw IOException("http $code")
			}
			return connection
		}
	}
}
