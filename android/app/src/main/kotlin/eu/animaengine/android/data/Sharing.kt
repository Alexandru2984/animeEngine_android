package eu.animaengine.android.data

import android.content.ClipData
import android.content.ComponentName
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import eu.animaengine.android.MainActivity
import eu.animaengine.android.engine.EngineDirectories
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Scenes and characters sent to other apps, and files other apps hand in.
 *
 * Sending: the engine writes the file into a folder of the cache that the
 * app's `FileProvider` serves, and only that folder
 * (`res/xml/shared_files.xml`). The share sheet's app gets a grant to read
 * that one file, carried by the intent. A file stays an hour, for an app
 * slow to read it, and goes at a later send.
 */
class Sharing(private val context: Context) {
    private val dir = File(EngineDirectories.of(context).cache, FOLDER)

    /**
     * Have [write] — the engine — write [fileName], then the share sheet's
     * intent for it, titled [title]. Whatever fails, nothing is left behind.
     */
    suspend fun send(fileName: String, title: String, write: suspend (File) -> Unit): Intent {
        val file = withContext(Dispatchers.IO) {
            forgetOld()
            val folder = File(dir, UUID.randomUUID().toString())
            folder.mkdirs()
            File(folder, fileName)
        }
        try {
            write(file)
        } catch (e: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { file.parentFile?.deleteRecursively() }
            throw e
        }
        val uri = FileProvider.getUriForFile(context, authority(context), file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(MIME_TYPE)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(fileName, uri)
        // The app takes scene files in too; it is no place to send its own.
        return Intent.createChooser(send, title)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, MainActivity::class.java)))
    }

    private fun forgetOld() {
        val before = System.currentTimeMillis() - KEEP_MS
        dir.listFiles()?.filter { it.lastModified() < before }?.forEach { it.deleteRecursively() }
    }

    companion object {
        /** The cache's folder for files on their way out; `res/xml/shared_files.xml` names it too. */
        const val FOLDER = "shared"

        /** What a scene or character file is, to the apps it goes to: most take any file so. */
        const val MIME_TYPE = "application/octet-stream"

        const val SCENE_EXTENSION = "animascene"
        const val CHARACTER_EXTENSION = "animachar"

        private const val KEEP_MS = 60 * 60 * 1000L
        private const val MAX_NAME_CHARS = 80
        private const val FORBIDDEN = "/\\:*?\"<>|"

        /** The `FileProvider`'s authority, as the manifest declares it. */
        fun authority(context: Context): String = "${context.packageName}.files"

        /**
         * [name] as the file the other app shows: with the characters file
         * systems refuse taken out, at most 80 of them, and [fallback] if
         * nothing is left.
         */
        fun fileName(name: String, extension: String, fallback: String): String {
            val clean = name.map { if (it in FORBIDDEN || it.isISOControl()) '_' else it }
                .joinToString("")
                .trim()
                .trim('.')
                .take(MAX_NAME_CHARS)
                .trim()
                .ifEmpty { fallback }
            return "$clean.$extension"
        }

        /**
         * The file another app handed in: opened with the app
         * (`ACTION_VIEW`) or sent to it (`ACTION_SEND`). Only a document
         * served by a content provider: a `file:` path could name the app's
         * own private files.
         */
        fun received(intent: Intent?): Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }?.takeIf { it.scheme == ContentResolver.SCHEME_CONTENT }
    }
}
