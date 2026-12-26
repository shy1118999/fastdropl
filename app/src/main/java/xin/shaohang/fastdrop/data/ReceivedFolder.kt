package xin.shaohang.fastdrop.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import java.io.File
import java.net.URLEncoder

/**
 * Helpers for the public receive folder `Download/面对面快传`.
 *
 * Opening a directory in a third-party / OEM file manager is best-effort:
 * many accept the Storage Access Framework tree/document URI for primary
 * external storage; some only open Downloads. Callers must show [OpenResult.message]
 * when the folder cannot be opened directly.
 */
object ReceivedFolder {
    const val FOLDER_NAME = "面对面快传"
    const val RELATIVE_PATH = "Download/$FOLDER_NAME"

    /** Human-readable path shown in UI and fallbacks. */
    fun displayPath(): String = RELATIVE_PATH

    fun absoluteLegacyDir(): File =
        File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER_NAME)

    /**
     * Ensure the folder exists when we still have a direct filesystem path
     * (Android 9 and below). On Android 10+ MediaStore creates it on first save.
     */
    fun ensureLegacyDirExists(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true
        val dir = absoluteLegacyDir()
        return dir.exists() || dir.mkdirs()
    }

    data class OpenResult(
        val opened: Boolean,
        val message: String,
    )

    fun openInFileManager(context: Context): OpenResult {
        ensureLegacyDirExists()
        val app = context.applicationContext
        val candidates = buildList {
            addAll(documentFolderIntents())
            add(downloadsFallbackIntent())
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                add(legacyFileIntent())
            }
        }
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (intent.resolveActivity(app.packageManager) == null) continue
                app.startActivity(intent)
                return OpenResult(
                    opened = true,
                    message = "已尝试打开「$RELATIVE_PATH」。若未看到子文件夹，请在下载目录中进入「$FOLDER_NAME」。",
                )
            } catch (_: ActivityNotFoundException) {
                // try next
            } catch (_: SecurityException) {
                // try next
            } catch (_: Exception) {
                // try next
            }
        }
        return OpenResult(
            opened = false,
            message = "无法直接打开文件夹。请用系统「文件」应用进入：$RELATIVE_PATH",
        )
    }

    private fun documentFolderIntents(): List<Intent> {
        val encoded = URLEncoder.encode(FOLDER_NAME, Charsets.UTF_8.name()).replace("+", "%20")
        val docIds = listOf(
            "primary:Download/$FOLDER_NAME",
            "primary:Download%2F$encoded",
            "primary:Download/$encoded",
        )
        val uris = docIds.flatMap { docId ->
            listOf(
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", docId),
                DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", docId),
            )
        }.distinct()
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

    private fun downloadsFallbackIntent(): Intent {
        // Open the top-level Downloads collection; user can tap into 面对面快传.
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
        } else {
            Uri.fromFile(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS))
        }
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "vnd.android.document/directory")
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
