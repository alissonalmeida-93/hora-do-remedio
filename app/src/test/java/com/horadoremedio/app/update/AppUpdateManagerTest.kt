package com.horadoremedio.app.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class AppUpdateManagerTest {

    private lateinit var server: MockWebServer
    private lateinit var httpClient: OkHttpClient
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.cacheDir, "updates").deleteRecursively()
        server = MockWebServer()
        server.start()
        httpClient = OkHttpClient.Builder()
            .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .addNetworkInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("Connection", "close").build())
            }
            .build()
    }

    @After
    fun tearDown() {
        httpClient.dispatcher.cancelAll()
        httpClient.connectionPool.evictAll()
        httpClient.dispatcher.executorService.shutdownNow()
        runCatching { server.shutdown() }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    @Test
    fun checkForUpdate_returnsManifestWhenRemoteVersionCodeIsNewer() = runTest {
        val apkUrl = server.url("/releases/app-v1.2.0.apk").toString()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"versionCode":3,"versionName":"1.2.0","apkUrl":"$apkUrl","sha256":"abc","notes":"Melhorias"}"""
            )
        )
        val manager = AppUpdateManager(
            context = context,
            httpClient = httpClient,
            manifestUrlProvider = { server.url("/latest.json").toString() },
            currentVersionCodeProvider = { 2 },
            allowedDownloadHosts = setOf(server.hostName),
            requireHttps = false
        )

        val result = manager.checkForUpdate().getOrThrow()
        assertNotNull(result)
        assertEquals(3, result!!.versionCode)
        assertEquals("1.2.0", result.versionName)
        assertEquals("Melhorias", result.notes)
    }

    @Test
    fun checkForUpdate_returnsNullWhenAlreadyUpToDate() = runTest {
        val apkUrl = server.url("/releases/app-v1.1.0.apk").toString()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"versionCode":2,"versionName":"1.1.0","apkUrl":"$apkUrl","sha256":"","notes":""}"""
            )
        )
        val manager = AppUpdateManager(
            context = context,
            httpClient = httpClient,
            manifestUrlProvider = { server.url("/latest.json").toString() },
            currentVersionCodeProvider = { 2 },
            allowedDownloadHosts = setOf(server.hostName),
            requireHttps = false
        )

        val result = manager.checkForUpdate().getOrThrow()
        assertNull(result)
    }

    @Test
    fun checkForUpdate_rejectsUntrustedHostOrHttpUrl() = runTest {
        // 1. Untrusted HTTPS host
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"versionCode":5,"versionName":"2.0.0","apkUrl":"https://evil.example/app.apk","sha256":""}"""
            )
        )
        val prodPolicyManager = AppUpdateManager(
            context = context,
            httpClient = httpClient,
            manifestUrlProvider = { server.url("/latest.json").toString() },
            currentVersionCodeProvider = { 2 },
            allowedDownloadHosts = AppUpdateManager.DEFAULT_ALLOWED_HOSTS,
            requireHttps = true
        )
        val untrustedResult = prodPolicyManager.checkForUpdate()
        assertTrue("Untrusted host must fail", untrustedResult.isFailure)

        // 2. Plain HTTP URL on allowed host when HTTPS required
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"versionCode":5,"versionName":"2.0.0","apkUrl":"http://github.com/owner/repo/releases/download/v2/app.apk","sha256":""}"""
            )
        )
        val httpResult = prodPolicyManager.checkForUpdate()
        assertTrue("Plain HTTP APK URL must fail when requireHttps=true", httpResult.isFailure)
    }

    @Test
    fun downloadApk_verifiesSha256AndFailsOnTamperedBytes() = runTest {
        val validBytes = "fake-apk-payload-bytes-123456".toByteArray()
        val validHash = sha256Hex(validBytes)
        val apkUrl = server.url("/releases/app-v1.2.0.apk").toString()

        val manager = AppUpdateManager(
            context = context,
            httpClient = httpClient,
            manifestUrlProvider = { server.url("/latest.json").toString() },
            currentVersionCodeProvider = { 2 },
            allowedDownloadHosts = setOf(server.hostName),
            requireHttps = false
        )

        // Valid SHA-256 succeeds
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(validBytes)))
        val progressValues = mutableListOf<Int>()
        val okManifest = UpdateManifest(3, "1.2.0", apkUrl, validHash, "")
        val downloaded = manager.downloadApk(okManifest) { progressValues.add(it) }.getOrThrow()
        assertTrue(downloaded.exists())
        assertEquals(validBytes.size.toLong(), downloaded.length())
        assertEquals(File(context.cacheDir, "updates/update_3.apk").absolutePath, downloaded.absolutePath)
        assertTrue("Progress callback should report completion", progressValues.contains(100))

        // Tampered payload fails and deletes .part file
        val tamperedBytes = "tampered-evil-bytes".toByteArray()
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(tamperedBytes)))
        val badManifest = UpdateManifest(4, "1.3.0", apkUrl, validHash, "")
        val failed = manager.downloadApk(badManifest) {}
        assertTrue("Tampered download must fail SHA-256 verification", failed.isFailure)
        assertFalse(File(context.cacheDir, "updates/update_4.apk.part").exists())
        assertFalse(File(context.cacheDir, "updates/update_4.apk").exists())
    }
}
