package com.example.robloxlsp.backend

import android.content.Context
import android.system.Os
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

object SysrootExtractor {
    suspend fun ensureExtracted(
        context: Context,
        assetName: String = "glibc-aarch64-sysroot.tar.gz"
    ): File = withContext(Dispatchers.IO) {
        val targetRoot = File(context.filesDir, "sysroot_extracted")
        val marker = File(targetRoot, ".extracted_ok")
        if (marker.exists()) {
            return@withContext targetRoot
        }

        targetRoot.mkdirs()
        context.assets.open(assetName).use { raw ->
            GZIPInputStream(BufferedInputStream(raw)).use { gz ->
                extractTarStream(gz, targetRoot)
            }
        }
        marker.writeText("ok")
        targetRoot
    }

    private fun extractTarStream(input: InputStream, destRoot: File) {
        val header = ByteArray(512)
        val canonicalRoot = destRoot.canonicalPath

        while (true) {
            if (!readFully(input, header, 512)) break
            if (header.all { it == 0.toByte() }) break

            val rawName = parseTarString(header, 0, 100)
            val rawPrefix = parseTarString(header, 345, 155)
            val entryName = if (rawPrefix.isNotEmpty()) "$rawPrefix/$rawName" else rawName
            val typeFlag = header[156].toInt().toChar()
            val linkName = parseTarString(header, 157, 100)
            val size = parseOctal(header, 124, 12)

            val cleanName = entryName.removePrefix("./").removePrefix("/")
            if (cleanName.isNotEmpty()) {
                val outFile = File(destRoot, cleanName)
                if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                    throw SecurityException("Blocked path traversal in tar entry: $entryName")
                }

                when (typeFlag) {
                    '5' -> outFile.mkdirs()
                    '0', '\u0000' -> {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out ->
                            copyBytes(input, out, size)
                        }
                        if (cleanName.endsWith(".so") || cleanName.contains(".so.") || cleanName.contains("ld-linux")) {
                            outFile.setReadable(true, false)
                            outFile.setExecutable(true, false)
                        }
                        skipPadding(input, size)
                        continue
                    }
                    '2' -> {
                        outFile.parentFile?.mkdirs()
                        if (outFile.exists()) outFile.delete()
                        runCatching { Os.symlink(linkName, outFile.absolutePath) }
                    }
                }
            }

            if (size > 0) {
                skipBytes(input, size)
                skipPadding(input, size)
            }
        }
    }

    private fun skipPadding(input: InputStream, size: Long) {
        val rem = (512 - (size % 512)) % 512
        if (rem > 0) skipBytes(input, rem)
    }

    private fun skipBytes(input: InputStream, count: Long) {
        var left = count
        val buf = ByteArray(8192)
        while (left > 0) {
            val toRead = minOf(left, buf.size.toLong()).toInt()
            val n = input.read(buf, 0, toRead)
            if (n == -1) break
            left -= n
        }
    }

    private fun copyBytes(input: InputStream, out: FileOutputStream, size: Long) {
        var left = size
        val buf = ByteArray(8192)
        while (left > 0) {
            val toRead = minOf(left, buf.size.toLong()).toInt()
            val n = input.read(buf, 0, toRead)
            if (n == -1) break
            out.write(buf, 0, n)
            left -= n
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray, len: Int): Boolean {
        var total = 0
        while (total < len) {
            val n = input.read(buf, total, len - total)
            if (n == -1) return total > 0
            total += n
        }
        return true
    }

    private fun parseTarString(buf: ByteArray, offset: Int, length: Int): String {
        var end = offset + length
        for (i in offset until offset + length) {
            if (buf[i] == 0.toByte()) {
                end = i
                break
            }
        }
        return String(buf, offset, end - offset, StandardCharsets.UTF_8).trim()
    }

    private fun parseOctal(buf: ByteArray, offset: Int, length: Int): Long {
        var value = 0L
        for (i in offset until offset + length) {
            val b = buf[i].toInt()
            if (b == 0 || b == ' '.code) continue
            if (b in '0'.code..'7'.code) {
                value = (value shl 3) + (b - '0'.code)
            }
        }
        return value
    }
}
