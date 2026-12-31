package app.fogwalk.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class UpdateFileProvider : FileProvider()

object ForkUpdater {
    private const val MIME = "application/vnd.android.package-archive"

    private fun connect(filename: String): HttpURLConnection =
        (URL(UpdateCatalog.BASE + filename).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("Accept-Encoding", "identity")
        }

    suspend fun check(): UpdateOffer = withContext(Dispatchers.IO) {
        val c = connect("updates.json")
        try {
            if (c.responseCode != 200) throw IOException("Catalog HTTP ${c.responseCode}")
            val buf = ByteArray(4096)
            val out = java.io.ByteArrayOutputStream()
            c.inputStream.use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    require(out.size() + n <= UpdateCatalog.MAX_CATALOG)
                    out.write(buf, 0, n)
                }
            }
            UpdateCatalog.parse(out.toString(Charsets.UTF_8.name()))
        } finally { c.disconnect() }
    }

    suspend fun download(context: Context, offer: UpdateOffer, progress: suspend (Long, Long) -> Unit): File =
        withContext(Dispatchers.IO) {
            require(context.packageName == "app.fogwalk.walkmode")
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, offer.filename)
            // A unique temporary file never becomes installable before integrity checks pass.
            val temp = File.createTempFile("download-", ".apk", dir)
            try {
                val hash = MessageDigest.getInstance("SHA-256")
                var total = 0L
                progress(0, offer.size)
                temp.outputStream().buffered().use { out ->
                    for (part in offer.parts) {
                        currentCoroutineContext().ensureActive()
                        val c = connect(part.filename)
                        try {
                            if (c.responseCode != 200) throw IOException("APK HTTP ${c.responseCode}")
                            val advertised = c.contentLengthLong
                            if (advertised >= 0 && advertised != part.size) throw IOException("Part length")
                            var partBytes = 0L
                            val buf = ByteArray(64 * 1024)
                            c.inputStream.use { input ->
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    partBytes += n; total += n
                                    if (partBytes > part.size || total > offer.size) throw IOException("Oversize APK")
                                    hash.update(buf, 0, n); out.write(buf, 0, n)
                                    progress(total, offer.size)
                                }
                            }
                            if (partBytes != part.size) throw IOException("Truncated APK")
                        } finally { c.disconnect() }
                    }
                }
                if (total != offer.size || hash.digest().toHex() != offer.sha256) throw IOException("APK checksum")
                verifyPackage(context, temp, offer)
                if (target.exists() && !target.delete()) throw IOException("Cannot replace cached APK")
                if (!temp.renameTo(target)) throw IOException("Cannot finalize APK")
                target
            } finally { temp.delete() }
        }

    @Suppress("DEPRECATION")
    private fun flags(): Int = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun code(info: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun signers(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        return signatures?.map { MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHex() }?.toSet().orEmpty()
    }

    @Suppress("DEPRECATION")
    internal fun verifyPackage(context: Context, file: File, offer: UpdateOffer) {
        val pm = context.packageManager
        val old = pm.getPackageInfo(context.packageName, flags())
        val next = pm.getPackageArchiveInfo(file.absolutePath, flags()) ?: throw IOException("Not a valid APK")
        val expected = signers(old)
        if (next.packageName != old.packageName || next.packageName != "app.fogwalk.walkmode" ||
            code(next) != offer.code.toLong() || next.versionName != offer.name || code(next) <= code(old) ||
            expected.isEmpty() || expected != signers(next)) throw IOException("Wrong package, version or signer")
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || context.packageManager.canRequestPackageInstalls()

    fun permissionIntent(context: Context) = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}"))

    suspend fun installer(context: Context, file: File, offer: UpdateOffer): Intent =
        withContext(Dispatchers.IO) {
            require(canInstall(context))
            // Recheck immediately before offering the APK to Android, not merely on download.
            val hash = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    hash.update(buf, 0, n)
                }
            }
            if (file.length() != offer.size || hash.digest().toHex() != offer.sha256) throw IOException("Cached APK checksum")
            verifyPackage(context, file, offer)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it.toInt() and 255) }
}
