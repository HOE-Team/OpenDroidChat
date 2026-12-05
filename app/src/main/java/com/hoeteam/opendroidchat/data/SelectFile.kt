/*
OpenDroidChat Select File Module - SAF (Storage Access Framework)
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.util.UUID

// 支持的文本文件 MIME 类型
private val SUPPORTED_TEXT_MIME_TYPES = arrayOf(
    "text/*",
    "application/json",
    "application/xml",
    "application/javascript",
    "application/x-php",
    "application/x-yaml",
    "application/x-sh",
    "application/x-python-code",
    "application/x-java-archive",
    "application/x-toml",
    "application/x-httpd-php",
    "application/octet-stream" // 对于没有 MIME 的文件，尝试读取
)

private val IMAGE_EXTENSIONS = setOf(
    "png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif"
)

// 代码文件扩展名列表
private val CODE_EXTENSIONS = setOf(
    "kt", "java", "kts", "py", "js", "ts", "tsx", "jsx",
    "c", "cpp", "h", "hpp", "cs", "go", "rs", "rb",
    "php", "swift", "scala", "groovy", "gradle",
    "xml", "json", "yaml", "yml", "toml", "ini", "cfg",
    "sh", "bash", "zsh", "ps1", "bat", "cmd",
    "sql", "r", "m", "mm", "dart", "lua", "pl",
    "html", "htm", "css", "scss", "sass", "less",
    "md", "txt", "properties", "env", "gitignore",
    "dockerfile", "makefile", "cmake"
)

/**
 * 使用 SAF 框架选择文件
 * 返回一个 Intent 以便启动文件选择器
 */
fun createFilePickerIntent(): android.content.Intent {
    val intent = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(android.content.Intent.CATEGORY_OPENABLE)
        type = "*/*"
        // 文件入口只显示文本类型；图片走独立的照片选择器
        putExtra(android.content.Intent.EXTRA_MIME_TYPES, SUPPORTED_TEXT_MIME_TYPES)
    }
    return intent
}

/** 多选文件时使用的 MIME 列表（与单选入口保持一致） */
fun supportedTextMimeTypes(): Array<String> = SUPPORTED_TEXT_MIME_TYPES

/**
 * 判断文件名是否是代码文件
 */
fun isCodeFile(fileName: String): Boolean {
    val extension = fileName.substringAfterLast('.', "").lowercase()
    return extension in CODE_EXTENSIONS
}

/**
 * 判断文件是否是可读的文本文件（基于文件大小限制）
 */
fun isTextFile(context: Context, uri: Uri): Boolean {
    return try {
        val sizeLimit = 10 * 1024 * 1024 // 10MB 限制
        val size = getFileSize(context, uri)
        size <= sizeLimit
    } catch (e: Exception) {
        false
    }
}

private fun getMimeType(context: Context, uri: Uri, fileName: String): String? {
    val resolverType = runCatching { context.contentResolver.getType(uri) }.getOrNull()
    if (!resolverType.isNullOrBlank()) return resolverType

    val extension = fileName.substringAfterLast('.', "").lowercase()
    return when (extension) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "bmp" -> "image/bmp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        else -> null
    }
}

private fun isImageFile(fileName: String, mimeType: String?): Boolean {
    if (mimeType?.startsWith("image/") == true) return true
    val extension = fileName.substringAfterLast('.', "").lowercase()
    return extension in IMAGE_EXTENSIONS
}

/**
 * 把内容 URI 复制到应用私有目录，避免整份附件内容常驻聊天消息/历史 JSON。
 * 返回落盘路径；超过 10MB 或复制失败返回 null。
 */
private fun copyUriToAttachment(context: Context, uri: Uri, fileName: String): String? {
    val directory = File(context.filesDir, "attachments").apply { mkdirs() }
    val extension = fileName.substringAfterLast('.', "")
        .takeIf { it.isNotBlank() }
        ?.let { ".$it" }
        .orEmpty()
    val target = File(directory, UUID.randomUUID().toString() + extension)

    return try {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { stream ->
            target.outputStream().use { output ->
                val buffer = ByteArray(8 * 1024)
                var total = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > 10 * 1024 * 1024L) {
                        target.delete()
                        return null
                    }
                    output.write(buffer, 0, read)
                }
            }
        }
        target.absolutePath
    } catch (_: Exception) {
        target.delete()
        null
    }
}

/** 删除不再需要的附件文件（例如发送前移除附件）。 */
fun deleteAttachment(localPath: String?) {
    if (!localPath.isNullOrBlank()) {
        runCatching { File(localPath).delete() }
    }
}

/**
 * 获取文件名
 */
fun getFileName(context: Context, uri: Uri): String {
    var name = "unknown_file"
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameIndex >= 0 && cursor.moveToFirst()) {
            name = cursor.getString(nameIndex) ?: "unknown_file"
        }
    }
    return name
}

/**
 * 获取文件大小
 */
private fun getFileSize(context: Context, uri: Uri): Long {
    var size = 0L
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
        if (sizeIndex >= 0 && cursor.moveToFirst()) {
            size = cursor.getLong(sizeIndex)
        }
    }
    return size
}

/**
 * 根据 Uri 选择并保存附件，返回 SelectedFile 元数据 + 本地路径
 */
fun selectFileFromUri(
    context: Context,
    uri: Uri,
    allowImages: Boolean = false
): SelectedFile? {
    return try {
        val fileName = getFileName(context, uri)
        val mimeType = getMimeType(context, uri, fileName)
        val image = isImageFile(fileName, mimeType)

        if (!isTextFile(context, uri)) return null
        if (image && !allowImages) return null

        val localPath = copyUriToAttachment(context, uri, fileName) ?: return null
        SelectedFile(
            uri = uri.toString(),
            fileName = fileName,
            isCodeFile = if (image) false else isCodeFile(fileName),
            content = "",
            isImage = image,
            mimeType = mimeType ?: if (image) "image/jpeg" else null,
            localPath = localPath
        )
    } catch (e: Exception) {
        null
    }
}