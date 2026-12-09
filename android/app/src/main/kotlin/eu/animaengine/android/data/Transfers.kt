package eu.animaengine.android.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import eu.animaengine.android.engine.EngineDirectories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Files to and from the Storage Access Framework. The engine reads and
 * writes only its own folders, so an imported document is first copied
 * into the engine's cache — at most [maxBytes] of it, the engine's own
 * limit for that kind of file — and an export is written there by the
 * engine, then copied to the document the user chose. Either way the copy
 * in the cache is deleted after; a failed export takes the document with it.
 */
class Transfers(context: Context) {
    private val resolver: ContentResolver = context.contentResolver
    private val dir = File(EngineDirectories.of(context).cache, "transfer")

    /** What the user picked: its name, for the extension the engine reads, and its local copy. */
    class Incoming(val name: String, val file: File)

    class TooBig(val maxBytes: Long) : IOException("larger than $maxBytes bytes")

    /** Copy the document [uri] into the cache; throws when it cannot be read or is too big. */
    suspend fun receive(uri: Uri, fallbackName: String, maxBytes: Long): Incoming = withContext(Dispatchers.IO) {
        val name = displayName(uri) ?: fallbackName
        dir.mkdirs()
        val file = File(dir, "${UUID.randomUUID()}.${extensionOf(name)}")
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("cannot open the document")
            input.use { source ->
                file.outputStream().use { out ->
                    val buffer = ByteArray(BUFFER_BYTES)
                    var total = 0L
                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > maxBytes) throw TooBig(maxBytes)
                        out.write(buffer, 0, read)
                    }
                }
            }
            Incoming(name, file)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    /**
     * Have [write] — the engine — write an export into the cache, then copy
     * it to the document [uri] the user just created. Whatever fails, nothing
     * is left behind: not the copy in the cache, and not the document, which
     * would otherwise keep the user's chosen name empty or cut short.
     */
    suspend fun <T> deliver(uri: Uri, extension: String, write: suspend (File) -> T): T {
        val file = withContext(Dispatchers.IO) {
            dir.mkdirs()
            File(dir, "${UUID.randomUUID()}.$extension")
        }
        try {
            val result = write(file)
            withContext(Dispatchers.IO) {
                val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("cannot write the document")
                output.use { out -> file.inputStream().use { it.copyTo(out, BUFFER_BYTES) } }
            }
            return result
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { DocumentsContract.deleteDocument(resolver, uri) }
            }
            throw e
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }

    /** Remove what an interrupted transfer left behind. */
    suspend fun clear() = withContext(Dispatchers.IO) { dir.deleteRecursively() }

    private fun displayName(uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }

    companion object {
        private const val BUFFER_BYTES = 64 * 1024

        /** The engine's `MAX_ASSET_FILE_BYTES`: one picture or animation. */
        const val MAX_ASSET_BYTES = 200L * 1024 * 1024

        /** The engine's `scene_file::MAX_FILE_BYTES`: a scene or a backup. */
        const val MAX_SCENE_FILE_BYTES = 512L * 1024 * 1024

        /** The extension of [name], lowercase and tame, or `bin`. */
        fun extensionOf(name: String): String =
            name.substringAfterLast('.', "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
                .take(MAX_EXTENSION_CHARS).ifEmpty { "bin" }

        private const val MAX_EXTENSION_CHARS = 12
    }
}
