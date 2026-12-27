package com.horadoremedio.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import com.horadoremedio.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@Serializable
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String = "",
    val notes: String = ""
)

sealed class UpdateUiState {
    data object Idle : UpdateUiState()
    data object Checking : UpdateUiState()
    data class UpToDate(val currentVersionName: String) : UpdateUiState()
    data class Available(val manifest: UpdateManifest) : UpdateUiState()
    data class Downloading(val manifest: UpdateManifest, val progressPercent: Int) : UpdateUiState()
    data class ReadyToInstall(val manifest: UpdateManifest, val apkFile: File) : UpdateUiState()
    data class NeedsInstallPermission(val manifest: UpdateManifest, val apkFile: File) : UpdateUiState()
    data class Error(val message: String) : UpdateUiState()
}

class AppUpdateManager(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
    private val manifestUrlProvider: () -> String = { defaultManifestUrl() },
    private val currentVersionCodeProvider: () -> Int = { BuildConfig.VERSION_CODE },
    private val allowedDownloadHosts: Set<String> = DEFAULT_ALLOWED_HOSTS,
    private val requireHttps: Boolean = true
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { if (!exists()) mkdirs() }

    suspend fun checkForUpdate(): Result<UpdateManifest?> = withContext(Dispatchers.IO) {
        runCatching {
            val manifestUrl = manifestUrlProvider().trim()
            if (manifestUrl.isBlank()) throw IOException("Endereço de atualização não configurado.")
            val request = Request.Builder()
                .url(manifestUrl)
                .header("Accept", "application/json")
                .header("Cache-Control", "no-cache")
                .get()
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (resp.code == 404) return@use null
                if (!resp.isSuccessful) {
                    throw IOException("Não foi possível verificar atualizações (HTTP ${resp.code}).")
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) throw IOException("Resposta vazia do servidor de atualizações.")
                val manifest = json.decodeFromString(UpdateManifest.serializer(), body)
                validateApkUrl(manifest.apkUrl)
                if (manifest.versionCode > currentVersionCodeProvider()) manifest else null
            }
        }
    }

    suspend fun downloadApk(
        manifest: UpdateManifest,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            validateApkUrl(manifest.apkUrl)
            updatesDir.listFiles()?.forEach { old -> runCatching { old.delete() } }

            val partFile = File(updatesDir, "update_${manifest.versionCode}.apk.part")
            val destFile = File(updatesDir, "update_${manifest.versionCode}.apk")
            val request = Request.Builder().url(manifest.apkUrl).get().build()

            try {
                val computedSha256 = httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("Erro ao baixar atualização (HTTP ${resp.code}).")
                    }
                    val body = resp.body ?: throw IOException("Arquivo de atualização vazio.")
                    val totalBytes = body.contentLength()
                    val digest = MessageDigest.getInstance("SHA-256")
                    var downloaded = 0L
                    var lastPercent = -1

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                digest.update(buffer, 0, read)
                                downloaded += read
                                if (totalBytes > 0L) {
                                    val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    if (pct != lastPercent) {
                                        lastPercent = pct
                                        onProgress(pct)
                                    }
                                }
                            }
                            output.flush()
                        }
                    }
                    digest.digest().joinToString("") { "%02x".format(it) }
                }

                val expectedSha = manifest.sha256.trim().lowercase()
                if (expectedSha.isNotBlank() && computedSha256 != expectedSha) {
                    partFile.delete()
                    throw SecurityException("Verificação de integridade (SHA-256) falhou. Download descartado.")
                }

                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                onProgress(100)
                destFile
            } catch (e: Exception) {
                runCatching { partFile.delete() }
                runCatching { destFile.delete() }
                throw e
            }
        }
    }

    fun canInstallPackages(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun buildInstallPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildInstallApkIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun launchInstaller(apkFile: File): Boolean {
        if (!canInstallPackages()) return false
        context.startActivity(buildInstallApkIntent(apkFile))
        return true
    }

    private fun validateApkUrl(rawUrl: String) {
        val parsed = rawUrl.toHttpUrlOrNull()
            ?: throw SecurityException("URL de atualização inválida.")
        if (requireHttps && !parsed.isHttps) {
            throw SecurityException("URL de atualização deve usar HTTPS.")
        }
        val host = parsed.host.lowercase()
        val allowed = allowedDownloadHosts.any { candidate ->
            val c = candidate.lowercase()
            host == c || host.endsWith(".$c")
        }
        if (!allowed) {
            throw SecurityException("Host de atualização não confiável: $host")
        }
    }

    companion object {
        val DEFAULT_ALLOWED_HOSTS: Set<String> = setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com"
        )

        fun defaultManifestUrl(): String =
            "https://github.com/${BuildConfig.GITHUB_UPDATE_REPO}/releases/latest/download/latest.json"
    }
}
