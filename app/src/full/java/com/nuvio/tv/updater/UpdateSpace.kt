package com.nuvio.tv.updater

import android.os.StatFs
import java.io.File
import java.io.IOException

/**
 * Free space an update needs before it is downloaded and installed.
 *
 * The splits are packaged with legacy packaging, so the native libraries ship compressed and are
 * unpacked into the app's storage at install time, and the install session stages its own copy of the
 * file first. On the shipped splits that is about three times the download: the 1.2.0 armeabi-v7a APK
 * went from 55 MB to 93 MB (197 MB installed) and the universal one to 250 MB (756 MB installed),
 * which is where a box with a full data partition started failing with the installer's generic
 * "App not installed". Asking first turns that into a message the user can act on, and keeps a
 * downloaded file from filling the volume it would never install from.
 */
internal object UpdateSpace {

    /** Download, the copy the install session stages and the installed copy. */
    private const val INSTALL_FACTOR = 3L

    private const val BYTES_PER_MEGABYTE = 1_000_000L

    fun requiredToDownload(downloadBytes: Long): Long = downloadBytes

    fun requiredToInstall(apkBytes: Long): Long = apkBytes * INSTALL_FACTOR

    fun hasRoom(freeBytes: Long, requiredBytes: Long): Boolean = freeBytes >= requiredBytes

    /** Rounded up, in the decimal megabytes the release page and the device's storage screen show. */
    fun megabytes(bytes: Long): Long =
        if (bytes <= 0L) 0L else (bytes + BYTES_PER_MEGABYTE - 1) / BYTES_PER_MEGABYTE

    /**
     * Free space on the volume that holds [directory]. An unreadable volume reports unlimited room
     * instead of blocking an update on a measurement that could not be taken.
     */
    fun availableBytes(directory: File): Long =
        runCatching { StatFs(directory.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
}

/**
 * The volume has less room than the update needs. The numbers travel with the failure so the UI can
 * name them instead of showing the installer's generic message.
 */
internal class NotEnoughSpaceException(
    val requiredBytes: Long,
    val availableBytes: Long,
    message: String
) : IOException(message)
