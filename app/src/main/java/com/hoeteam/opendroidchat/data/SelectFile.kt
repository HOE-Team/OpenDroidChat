/*
OpenDroidChat Select File Module - SAF (Storage Access Framework)
Copyright (C) 2025-2026 HOE Team. All rights reserved.
The source code is open-sourced under the MIT License.
*/
package com.hoeteam.opendroidchat.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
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

/** 默认的单文件上限：10MB。危险区域里可以关掉这个限制。 */
const val DEFAULT_MAX_UPLOAD_BYTES: Long = 10L * 1024 * 1024

/**
 * 判断文件是否可读（基于文件大小上限）。
 *
 * [maxBytes] 由调用方决定：默认 10MB，开启「不限制文件上传大小」后传 [Long.MAX_VALUE]。
 */
fun isTextFile(
    context: Context,
    uri: Uri,
    maxBytes: Long = DEFAULT_MAX_UPLOAD_BYTES
): Boolean {
    return try {
        val size = getFileSize(context, uri)
        size <= maxBytes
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
private fun copyUriToAttachment(
    context: Context,
    uri: Uri,
    fileName: String,
    maxBytes: Long = DEFAULT_MAX_UPLOAD_BYTES
): String? {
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
                    if (total > maxBytes) {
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

/**
 * 相机拍摄的目标文件。
 *
 * 和相册选图一样落在 filesDir/attachments 下：拍照只是"输入端"的差别，
 * 后续的预览、发送、清理完全共用同一套附件逻辑。
 */
fun createCameraTarget(context: Context): File {
    val directory = File(context.filesDir, "attachments").apply { mkdirs() }
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    return File(directory, "IMG_$stamp.jpg")
}

/** 附件图片统一压到这个长边以内：视觉模型按分辨率计费，原图越大会越贵 */
const val MAX_ATTACHMENT_IMAGE_SIDE: Int = 1568

/**
 * 把图片转正并把长边限制在 [maxSide] 以内。
 *
 * 相机的原始 JPEG 通常只用 EXIF 标记方向，像素并没有旋转：
 * 不处理的话预览会歪、发给模型的数据也可能被理解成横躺的图。
 * 相册里的照片同样是原图直出（可能有 4000–8000px），
 * 降采样一次能省掉大量视觉 token，也避免 base64 把请求撑爆。
 *
 * 需要重编码时统一输出 JPEG：原文件不是 .jpg 的话会落一个新文件并删掉旧的，
 * 返回的 File 一定和字节内容一致（调用方据此修正 mimeType）。
 */
fun normalizeImageFile(file: File, maxSide: Int = MAX_ATTACHMENT_IMAGE_SIDE): File {
    if (!file.exists() || file.length() == 0L) return file

    val orientation = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return file

    var sampleSize = 1
    while (bounds.outWidth / sampleSize > maxSide || bounds.outHeight / sampleSize > maxSide) {
        sampleSize *= 2
    }

    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    val bitmap = runCatching { BitmapFactory.decodeFile(file.absolutePath, options) }
        .getOrNull() ?: return file

    val matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                postRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                postRotate(270f)
                postScale(-1f, 1f)
            }
        }
    }

    // 既不需要转正、也不需要降采样时，保持原文件不动，省掉一次 JPEG 重压缩
    if (matrix.isIdentity && sampleSize == 1) {
        bitmap.recycle()
        return file
    }

    val upright = runCatching {
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }.getOrDefault(bitmap)

    val isJpeg = file.extension.equals("jpg", ignoreCase = true) ||
        file.extension.equals("jpeg", ignoreCase = true)
    val target = if (isJpeg) {
        file
    } else {
        File(file.parentFile, file.nameWithoutExtension + ".jpg")
    }

    return runCatching {
        FileOutputStream(target).use { out ->
            upright.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        if (target != file) file.delete()
        target
    }.getOrDefault(file).also {
        if (upright !== bitmap) upright.recycle()
        bitmap.recycle()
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
    allowImages: Boolean = false,
    maxBytes: Long = DEFAULT_MAX_UPLOAD_BYTES
): SelectedFile? {
    return try {
        val fileName = getFileName(context, uri)
        val mimeType = getMimeType(context, uri, fileName)
        val image = isImageFile(fileName, mimeType)

        if (!isTextFile(context, uri, maxBytes)) return null
        if (image && !allowImages) return null

        var localPath = copyUriToAttachment(context, uri, fileName, maxBytes) ?: return null
        if (image) {
            // 相册选图默认是原图，这里统一压到 [MAX_ATTACHMENT_IMAGE_SIDE]，省视觉 token
            localPath = normalizeImageFile(File(localPath)).absolutePath
        }
        val storedIsJpeg = localPath.endsWith(".jpg", ignoreCase = true)

        SelectedFile(
            uri = uri.toString(),
            fileName = fileName,
            isCodeFile = if (image) false else isCodeFile(fileName),
            content = "",
            isImage = image,
            // 重编码过的图片字节已是 JPEG，mimeType 必须跟着改，否则 data URL 与内容对不上
            mimeType = if (image && storedIsJpeg) "image/jpeg" else mimeType,
            localPath = localPath
        )
    } catch (e: Exception) {
        null
    }
}