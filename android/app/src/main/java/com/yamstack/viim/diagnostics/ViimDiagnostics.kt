package com.yamstack.viim.diagnostics

import android.util.Log
import java.io.File
import java.time.Instant
import java.util.concurrent.Executors

/**
 * Portage de `ViimDiagnostics.swift` : journal local borné à 256 Ko, réduit de moitié
 * quand il déborde. Les messages ne contiennent jamais de coordonnées GPS.
 * Sans `install`, le journal reste en mémoire de logcat uniquement (tests JVM).
 */
object ViimDiagnostics {
    private const val TAG = "Viim"
    const val maxLogBytes = 256_000
    private val io = Executors.newSingleThreadExecutor { Thread(it, "viim-diagnostics").apply { isDaemon = true } }
    @Volatile private var logFile: File? = null
    @Volatile var clock: () -> Instant = Instant::now

    fun install(filesDir: File) { logFile = File(filesDir, "ViimDiagnostics.log") }

    fun logBuildIdentity(versionName: String, versionCode: Long, gitSha: String) =
        log("app.launch version=$versionName build=$versionCode sha=$gitSha")

    fun log(message: String) {
        runCatching { Log.i(TAG, message) }
        val file = logFile ?: return
        val line = "${clock()} $message\n"
        io.execute { append(file, line) }
    }

    /** Écriture synchrone, exposée pour les tests. */
    fun append(file: File, line: String) {
        try {
            file.parentFile?.mkdirs()
            file.appendText(line)
            trimIfNeeded(file)
        } catch (_: Exception) {
            runCatching { Log.e(TAG, "diagnostics.disk.write.failed") }
        }
    }

    fun trimIfNeeded(file: File) {
        if (file.length() <= maxLogBytes) return
        val bytes = file.readBytes()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(bytes.copyOfRange(bytes.size - maxLogBytes / 2, bytes.size))
        if (!tmp.renameTo(file)) { file.writeBytes(tmp.readBytes()); tmp.delete() }
    }

    fun read(): String = logFile?.takeIf { it.exists() }?.readText().orEmpty()
}
