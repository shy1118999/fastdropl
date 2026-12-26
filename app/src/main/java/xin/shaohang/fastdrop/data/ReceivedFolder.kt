package xin.shaohang.fastdrop.data

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.net.URLEncoder

/**
 * Helpers for the public receive folder `Download/面对面快传`.
 *
 * Opening a directory in a third-party / OEM file manager is best-effort.
 * On Android 11+ (targetSdk 30+), [Intent.resolveActivity] is filtered by package
 * visibility and often returns null even when a handler exists — so we always
 * [Context.startActivity] and catch [ActivityNotFoundException] / security errors.
 */
object ReceivedFolder {
    const val FOLDER_NAME = "面对面快传"
    const val RELATIVE_PATH = "Download/$FOLDER_NAME"

    /** Human-readable path shown in UI and fallbacks. */
    fun displayPath(): String = RELATIVE_PATH

    fun absoluteLegacyDir(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER_NAME)

    data class OpenResult(
        val opened: Boolean,
        val message: String,
    )

    /**
     * Ensure `Download/面对面快传` exists even before any file was received.
     * On Android 10+ this uses MediaStore (scoped storage); on older APIs it mkdirs.
     */
    fun ensureFolderExists(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val dir = absoluteLegacyDir()
            return dir.exists() || dir.mkdirs()
        }
        // Best-effort direct mkdir under public Downloads (works on many OEM builds).
        try {
            val dir = absoluteLegacyDir()
            if (dir.exists() || dir.mkdirs()) return true
        } catch (_: Exception) {
        }
        // Create via MediaStore so the Documents provider sees the relative path.
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, ".fastdrop_folder_keep")
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                try {
                    context.contentResolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
                true
            } else {
                absoluteLegacyDir().exists()
            }
        } catch (_: Exception) {
            absoluteLegacyDir().exists()
        }
    }

    fun openInFileManager(context: Context): OpenResult {
        ensureFolderExists(context)
        val app = context.applicationContext
        val candidates = buildList {
            addAll(documentFolderIntents())
            add(downloadsDocumentIntent())
            add(viewDownloadsIntent())
            add(downloadsMediaStoreIntent())
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                add(legacyFileIntent())
            }
        }
        for (intent in candidates) {
            try {
                // Do NOT use resolveActivity(): with targetSdk 30+ package visibility
                // it often returns null for valid external handlers unless listed in
                // <queries>. Always attempt startActivity and catch failures.
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Log.i(TAG, "try open: action=${intent.action} data=${intent.data} type=${intent.type}")
                app.startActivity(intent)
                Log.i(TAG, "open started: action=${intent.action} data=${intent.data}")
                return OpenResult(
                    opened = true,
                    message = "已尝试打开「$RELATIVE_PATH」。若未看到子文件夹，请在下载目录中进入「$FOLDER_NAME」。",
                )
            } catch (e: ActivityNotFoundException) {
                Log.i(TAG, "no handler: action=${intent.action} data=${intent.data} (${e.message})")
            } catch (e: SecurityException) {
                Log.i(TAG, "security: action=${intent.action} data=${intent.data} (${e.message})")
            } catch (e: Exception) {
                Log.i(TAG, "failed: action=${intent.action} data=${intent.data} (${e.javaClass.simpleName}: ${e.message})")
            }
        }
        Log.w(TAG, "all open candidates failed for $RELATIVE_PATH")
        return OpenResult(
            opened = false,
            message = "无法直接打开文件夹。请用系统「文件」应用进入：$RELATIVE_PATH",
        )
    }

    private const val TAG = "ReceivedFolder"

    private fun documentFolderIntents(): List<Intent> {
        val encoded = URLEncoder.encode(FOLDER_NAME, Charsets.UTF_8.name()).replace("+", "%20")
        val docIds = listOf(
            "primary:Download/$FOLDER_NAME",
            "primary:Download%2F$FOLDER_NAME",
            "primary:Download%2F$encoded",
            "primary:Download/$encoded",
        )
        val uris = linkedSetOf<Uri>()
        for (docId in docIds) {
            uris += DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", docId)
            uris += DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", docId)
        }
        return uris.flatMap { uri ->
            listOf(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
                Intent(Intent.ACTION_VIEW).apply {
                    data = uri
                    addCategory(Intent.CATEGORY_DEFAULT)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
            )
        }
    }

    private fun downloadsDocumentIntent(): Intent {
        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Download",
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            addCategory(Intent.CATEGORY_DEFAULT)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun viewDownloadsIntent(): Intent =
        Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
        }

    private fun downloadsMediaStoreIntent(): Intent {
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        } else {
            Uri.fromFile(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            addCategory(Intent.CATEGORY_DEFAULT)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun legacyFileIntent(): Intent {
        val dir = absoluteLegacyDir()
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.fromFile(dir), "resource/folder")
            addCategory(Intent.CATEGORY_DEFAULT)
        }
    }
}
