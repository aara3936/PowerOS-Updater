package com.example

import com.example.core.engine.OtaEngine
import com.example.core.model.ReleaseChannel
import com.example.core.model.UpdateRelease
import com.example.core.security.NativeSecurityBridge
import com.example.updater.UpdateChecker
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EndToEndOtaPipelineTest {

    private lateinit var server: LocalHttpServer
    private lateinit var baseUrl: String
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    @Volatile
    private var manifestJson: String = ""
    @Volatile
    private var failRawEndpoint: Boolean = false
    private lateinit var zipBytes: ByteArray
    private lateinit var zipSha256: String

    @Before
    fun setUp() {
        zipBytes = createRealZipBytes("system/build.prop", "ro.poweros.version=4.6.0\nro.poweros.code=460\n")
        zipSha256 = sha256Hex(zipBytes)
        failRawEndpoint = false

        manifestJson = """
            {
              "releases": [
                {
                  "channel": "stable",
                  "version": "4.4.0",
                  "versionCode": 440,
                  "releaseDate": "2026-09-21",
                  "size": "28 MB",
                  "downloadUrl": "https://github.com/aara3936/PowerOS-Updater/releases/download/v4.4.0/PowerOS_v4.4.0.zip",
                  "sha256": "4b5d84c6c9a3bfd3f66904c102a99d08e1ec26a8d6e32d66023cf878bb28a011",
                  "changelog": "Power OS 4.4.0 Stable"
                },
                {
                  "channel": "beta",
                  "version": "4.5.0-BETA",
                  "versionCode": 450,
                  "releaseDate": "2026-09-29",
                  "size": "29 MB",
                  "downloadUrl": "https://github.com/aara3936/PowerOS-Updater/releases/download/v4.5.0-BETA/PowerOS_v4.5.0-BETA.zip",
                  "sha256": "a69f78326a1112b4e2f893f41ff72d0012bc0b9856f74a0c8411d3311f92e859",
                  "changelog": "Power OS 4.5.0-BETA"
                }
              ],
              "announcement": {
                "title": "Power OS Fleet Update",
                "date": "2026-09-29",
                "message": "Initial announcement"
              }
            }
        """.trimIndent()

        server = LocalHttpServer { req ->
            val path = req.path.substringBefore("?")
            when (path) {
                "/raw/updater.json" -> {
                    if (failRawEndpoint) {
                        HttpResp(503, "Service Unavailable".toByteArray())
                    } else {
                        HttpResp(200, manifestJson.toByteArray(Charsets.UTF_8), mapOf("Content-Type" to "application/json"))
                    }
                }
                "/api/contents/updater.json" -> {
                    val envelope = JsonObject().apply {
                        addProperty("sha", "sha-live-1234")
                        addProperty("content", manifestJson.encodeUtf8().base64())
                    }
                    HttpResp(200, gson.toJson(envelope).toByteArray(Charsets.UTF_8), mapOf("Content-Type" to "application/json"))
                }
                "/releases/download/v4.6.0/PowerOS_v4.6.0.zip" -> {
                    HttpResp(200, zipBytes, mapOf("Content-Type" to "application/zip"))
                }
                else -> HttpResp(404, "Not Found".toByteArray())
            }
        }
        baseUrl = "http://127.0.0.1:${server.port}"
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun testUserAndAdminTargetSameRepository() {
        assertEquals("aara3936/PowerOS-Updater", OtaEngine.DEFAULT_REPO_FULL)
        assertEquals("aara3936/PowerOS-Updater", UpdateChecker.DEFAULT_REPO)
        assertTrue(OtaEngine.DEFAULT_GITHUB_RAW_URL.contains("aara3936/PowerOS-Updater"))
        assertTrue(UpdateChecker.UPDATER_JSON_URL.contains("aara3936/PowerOS-Updater"))
    }

    @Test
    fun testPublishThenUserChecksAndDownloadsExampleUpdate() = runTest {
        val checker = UpdateChecker()

        val before = checker.checkForUpdates(
            channel = "stable",
            currentVersionCode = 440,
            url = "$baseUrl/raw/updater.json",
            apiUrl = "$baseUrl/api/contents/updater.json"
        )
        assertFalse("Before publish, user at 440 should be up to date", before.isAvailable)
        assertEquals(2, before.allReleases.size)

        val assetUrl = "$baseUrl/releases/download/v4.6.0/PowerOS_v4.6.0.zip"
        manifestJson = """
            {
              "releases": [
                {
                  "channel": "stable",
                  "version": "4.4.0",
                  "versionCode": 440,
                  "releaseDate": "2026-09-21",
                  "size": "28 MB",
                  "downloadUrl": "https://github.com/aara3936/PowerOS-Updater/releases/download/v4.4.0/PowerOS_v4.4.0.zip",
                  "sha256": "4b5d84c6c9a3bfd3f66904c102a99d08e1ec26a8d6e32d66023cf878bb28a011",
                  "changelog": "Base stable"
                },
                {
                  "channel": "beta",
                  "version": "4.5.0-BETA",
                  "versionCode": 450,
                  "releaseDate": "2026-09-29",
                  "size": "29 MB",
                  "downloadUrl": "https://github.com/aara3936/PowerOS-Updater/releases/download/v4.5.0-BETA/PowerOS_v4.5.0-BETA.zip",
                  "sha256": "a69f78326a1112b4e2f893f41ff72d0012bc0b9856f74a0c8411d3311f92e859",
                  "changelog": "Base beta"
                },
                {
                  "channel": "stable",
                  "version": "4.6.0",
                  "versionCode": 460,
                  "releaseDate": "2026-12-26",
                  "size": "${zipBytes.size} B",
                  "downloadUrl": "$assetUrl",
                  "sha256": "$zipSha256",
                  "changelog": "Automated example update 4.6.0"
                },
                {
                  "channel": "beta",
                  "version": "4.7.0-BETA",
                  "versionCode": 470,
                  "releaseDate": "2026-12-26",
                  "size": "31 MB",
                  "downloadUrl": "$assetUrl",
                  "sha256": "$zipSha256",
                  "changelog": "Automated beta 4.7.0"
                },
                {
                  "channel": "stable",
                  "version": "4.8.0-FROZEN",
                  "versionCode": 480,
                  "releaseDate": "2026-12-26",
                  "size": "32 MB",
                  "downloadUrl": "$assetUrl",
                  "sha256": "$zipSha256",
                  "changelog": "Should NOT be visible because freeze=true",
                  "freeze": true
                }
              ],
              "announcement": {
                "title": "Example Release Live",
                "date": "2026-12-26",
                "message": "Power OS 4.6.0 is now ready to download!"
              }
            }
        """.trimIndent()

        // User at code 210 sees 4.6.0 (NOT frozen 4.8.0!)
        val afterStable = checker.checkForUpdates(
            channel = "stable",
            currentVersionCode = 210,
            url = "$baseUrl/raw/updater.json",
            apiUrl = "$baseUrl/api/contents/updater.json"
        )
        assertNull(afterStable.errorMessage)
        assertTrue("Newly released 4.6.0 must be available!", afterStable.isAvailable)
        assertEquals("4.6.0", afterStable.latestRelease?.version)
        assertEquals(460, afterStable.latestRelease?.versionCode)
        assertEquals(2, afterStable.availableReleases.size)
        assertEquals(listOf(460, 440), afterStable.availableReleases.map { it.versionCode })
        assertEquals("Example Release Live", afterStable.announcement?.title)

        // OtaEngine.parseReleaseJson also understands canonical releases[] array
        val engineStable = OtaEngine.parseReleaseJson(manifestJson, ReleaseChannel.STABLE)
        assertEquals("4.6.0", engineStable?.version)
        assertEquals(460, engineStable?.versionCode)
        val engineBeta = OtaEngine.parseReleaseJson(manifestJson, ReleaseChannel.BETA)
        assertEquals("4.7.0-BETA", engineBeta?.version)
        assertEquals(470, engineBeta?.versionCode)

        // Simulate Raw CDN failure (503) -> automatic GitHub API fallback succeeds!
        failRawEndpoint = true
        val viaApiFallback = checker.checkForUpdates(
            channel = "stable",
            currentVersionCode = 440,
            url = "$baseUrl/raw/updater.json",
            apiUrl = "$baseUrl/api/contents/updater.json"
        )
        assertTrue("GitHub API fallback must find 4.6.0!", viaApiFallback.isAvailable)
        assertEquals("GitHub API", viaApiFallback.fetchSource)
        assertEquals(460, viaApiFallback.latestRelease?.versionCode)

        // Actually DOWNLOAD the released ZIP over HTTP and verify header + SHA-256
        val targetFile = File.createTempFile("poweros_e2e_460", ".zip")
        try {
            targetFile.delete()
            val releaseToDownload = UpdateRelease(
                version = "4.6.0",
                versionCode = 460,
                releaseDate = "2026-12-26",
                size = "${zipBytes.size} B",
                zipUrl = assetUrl,
                changelog = "Automated example update 4.6.0",
                channel = "stable",
                sha256 = zipSha256
            )
            val dlResult = OtaEngine.downloadReleaseToFile(releaseToDownload, targetFile)
            assertTrue("Expected DownloadResult.Success, got $dlResult", dlResult is OtaEngine.DownloadResult.Success)
            val ok = dlResult as OtaEngine.DownloadResult.Success
            assertEquals(zipSha256, ok.computedSha256)
            assertTrue(ok.file.exists() && ok.file.length() == zipBytes.size.toLong())
            assertTrue(NativeSecurityBridge.verifyPayloadHeader(ok.file))
            assertTrue(NativeSecurityBridge.verifyIntegrity(ok.file.absolutePath, zipSha256))

            val badFile = File.createTempFile("poweros_e2e_bad", ".zip")
            badFile.delete()
            val badResult = OtaEngine.downloadReleaseToFile(
                releaseToDownload.copy(sha256 = "0000000000000000000000000000000000000000000000000000000000000000"),
                badFile
            )
            assertTrue(badResult is OtaEngine.DownloadResult.Error)
            assertFalse("Corrupted download must be deleted", badFile.exists())
        } finally {
            targetFile.delete()
        }
    }

    private fun createRealZipBytes(entryName: String, content: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry(entryName))
            zos.write(content.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    private data class HttpReq(val method: String, val path: String)
    private data class HttpResp(val code: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap())

    private class LocalHttpServer(private val handler: (HttpReq) -> HttpResp) : AutoCloseable {
        private val running = AtomicBoolean(true)
        private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        val port: Int = serverSocket.localPort

        init {
            pool.execute {
                while (running.get()) {
                    try {
                        val socket = serverSocket.accept()
                        pool.execute { handle(socket) }
                    } catch (_: Exception) {
                        if (!running.get()) break
                    }
                }
            }
        }

        private fun handle(socket: Socket) {
            socket.use { s ->
                val input = BufferedInputStream(s.getInputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                }
                val resp = handler(HttpReq(parts[0], parts[1]))
                val out = s.getOutputStream()
                val sb = StringBuilder()
                sb.append("HTTP/1.1 ${resp.code} ${if (resp.code == 200) "OK" else "ERR"}\r\n")
                sb.append("Connection: close\r\n")
                sb.append("Content-Length: ${resp.body.size}\r\n")
                resp.headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
                sb.append("\r\n")
                out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
                out.write(resp.body)
                out.flush()
            }
        }

        private fun readLine(input: BufferedInputStream): String? {
            val baos = ByteArrayOutputStream()
            var prev = -1
            while (true) {
                val c = input.read()
                if (c == -1) return if (baos.size() == 0) null else baos.toString("ISO-8859-1")
                if (c == '\n'.code) {
                    val bytes = baos.toByteArray()
                    val end = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, end, Charsets.ISO_8859_1)
                }
                baos.write(c)
                prev = c
            }
        }

        override fun close() {
            running.set(false)
            try { serverSocket.close() } catch (_: Exception) {}
            pool.shutdownNow()
        }
    }
}
