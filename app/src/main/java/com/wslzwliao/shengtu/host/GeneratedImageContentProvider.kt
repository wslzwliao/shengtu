package com.wslzwliao.shengtu.host

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Read-only, grantable URI access to generated image files owned by shengtu.
 * Files live under cacheDir/generated-images and are never exposed as file:// paths.
 */
class GeneratedImageContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Generated images are read-only")
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != "images") {
            throw FileNotFoundException("Invalid generated image URI")
        }
        val name = segments[1]
        if (!name.matches(Regex("[A-Za-z0-9._-]{1,180}"))) {
            throw FileNotFoundException("Invalid generated image name")
        }
        val root = File(requireNotNull(context).cacheDir, DIRECTORY).canonicalFile
        val file = File(root, name).canonicalFile
        if (file.parentFile != root || !file.isFile) {
            throw FileNotFoundException("Generated image not found")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String {
        val extension = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase()
        return when (extension) {
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "png" -> "image/png"
            "gif" -> "image/gif"
            else -> "image/*"
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        private const val DIRECTORY = "generated-images"

        fun directory(context: Context): File =
            File(context.cacheDir, DIRECTORY).apply { mkdirs() }

        fun uriFor(context: Context, file: File): Uri {
            val root = directory(context).canonicalFile
            val target = file.canonicalFile
            require(target.parentFile == root && target.isFile) {
                "Generated image must be an existing file inside ${root.path}"
            }
            return Uri.Builder()
                .scheme("content")
                .authority("${context.packageName}.generatedImages")
                .appendPath("images")
                .appendPath(target.name)
                .build()
        }
    }
}
