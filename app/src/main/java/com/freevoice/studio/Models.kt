package com.freevoice.studio

import android.content.Context
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Downloads voice packs once; after that everything works offline. */
class Models(private val context: Context) {
    val root: File = File(context.filesDir, "models").apply { mkdirs() }

    fun dir(pack: Pack) = File(root, pack.dirName)
    fun isInstalled(pack: Pack) = File(dir(pack), pack.checkFile).let { it.exists() && it.length() > 0 }
    fun isInstalled(packId: String) = isInstalled(Catalog.pack(packId))

    fun delete(pack: Pack) {
        dir(pack).deleteRecursively()
    }

    /** onProgress(0..100, message). Runs on a background thread. */
    fun install(pack: Pack, onProgress: (Int, String) -> Unit) {
        val tmpDir = File(context.cacheDir, "dl").apply { mkdirs() }
        if (pack.isArchive) {
            val archive = File(tmpDir, "${pack.id}.tar.bz2")
            download(pack.urls[0], archive) { p -> onProgress((p * 0.8).toInt(), "Downloading ${pack.title}… $p%") }
            onProgress(80, "Unpacking (this can take a minute)…")
            extractTarBz2(archive, root)
            archive.delete()
        } else {
            val out = dir(pack).apply { mkdirs() }
            pack.urls.forEachIndexed { i, url ->
                val name = url.substringAfterLast('/')
                val part = 100 / pack.urls.size
                download(url, File(out, name)) { p ->
                    onProgress(i * part + p * part / 100, "Downloading ${pack.title} ($name)… $p%")
                }
            }
        }
        if (!isInstalled(pack)) throw IllegalStateException("Pack files missing after download")
        onProgress(100, "${pack.title} installed")
    }

    private fun download(url: String, dest: File, onPercent: (Int) -> Unit) {
        val part = File(dest.path + ".part")
        var conn = URL(url).openConnection() as HttpURLConnection
        var redirects = 0
        while (conn.responseCode in 300..399 && redirects < 8) {   // follow cross-host redirects (GitHub, HF CDN)
            val next = URL(conn.url, conn.getHeaderField("Location"))
            conn.disconnect()
            conn = next.openConnection() as HttpURLConnection
            redirects++
        }
        if (conn.responseCode != 200) throw IllegalStateException("Download failed: HTTP ${conn.responseCode}")
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            FileOutputStream(part).use { output ->
                val buf = ByteArray(1 shl 16)
                var done = 0L
                var last = -1
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    done += n
                    if (total > 0) {
                        val p = (done * 100 / total).toInt()
                        if (p != last) { last = p; onPercent(p) }
                    }
                }
            }
        }
        conn.disconnect()
        dest.delete()
        if (!part.renameTo(dest)) throw IllegalStateException("Could not save $dest")
    }

    private fun extractTarBz2(archive: File, into: File) {
        val base = into.canonicalPath + File.separator
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(archive.inputStream(), 1 shl 16))).use { tar ->
            while (true) {
                val e = tar.nextEntry ?: break
                val f = File(into, e.name)
                if (!f.canonicalPath.startsWith(base)) continue   // ignore unsafe paths
                if (e.isDirectory) { f.mkdirs(); continue }
                if (e.isSymbolicLink) continue
                f.parentFile?.mkdirs()
                FileOutputStream(f).use { tar.copyTo(it, 1 shl 16) }
            }
        }
    }
}
