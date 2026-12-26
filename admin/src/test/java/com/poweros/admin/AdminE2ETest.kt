package com.poweros.admin

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AdminE2ETest {

    private lateinit var server: LocalHttpServer
    private lateinit var baseUrl: String
    private val gson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

    @Volatile
    private var storedManifestJson: String = ""
    @Volatile
    private var storedSha: String = "sha-initial-001"
    private lateinit var sampleZipBytes: ByteArray
    private lateinit var sampleZipSha256: String

    @Before
    fun setUp() {
        sampleZipBytes = createRealZipBytes("META-INF/poweros.txt", "Power OS 4.6.0 test OTA payload")
        sampleZipSha256 = sha256Hex(sampleZipBytes)

        storedManifestJson = """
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
                  "changelog": "Stable base release"
                },
                {
                  "channel": "beta",
                  "version": "4.5.0-BETA",
                  "versionCode": 450,
                  "releaseDate": "2026-09-29",
                  "size": "29 MB",
                  "downloadUrl": "https://github.com/aara3936/PowerOS-Updater/releases/download/v4.5.0-BETA/PowerOS_v4.5.0-BETA.zip",
                  "sha256": "a69f78326a1112b4e2f893f41ff72d0012bc0b9856f74a0c8411d3311f92e859",
                  "changelog": "Beta base release"
                }
              ],
              "announcement": {
                "title": "Power OS Fleet Update",
                "date": "2026-09-29",
                "message": "Initial fleet announcement"
              }
            }
        """.trimIndent()

        server = LocalHttpServer { req ->
            val path = req.path.substringBefore("?")
            when {
                path == "/repos/aara3936/PowerOS-Updater" -> HttpResp(
                    200,
                    """{"full_name":"aara3936/PowerOS-Updater","private":false,"default_branch":"main","permissions":{"push":true}}""".toByteArray(),
                    mapOf("Content-Type" to "application/json", "X-RateLimit-Remaining" to "4999", "X-RateLimit-Limit" to "5000")
                )
                path == "/repos/aara3936/PowerOS-Updater/contents/updater.json" && req.method == "GET" -> {
                    val envelope = JsonObject().apply {
                        addProperty("sha", storedSha)
                        addProperty("content", storedManifestJson.encodeUtf8().base64())
                    }
                    HttpResp(200, gson.toJson(envelope).toByteArray(), mapOf("Content-Type" to "application/json"))
                }
                path == "/repos/aara3936/PowerOS-Updater/contents/updater.json" && req.method == "PUT" -> {
                    if (req.headers["authorization"].isNullOrBlank()) {
                        HttpResp(401, """{"message":"Unauthorized"}""".toByteArray())
                    } else {
                        val payload = gson.fromJson(req.body, JsonObject::class.java)
                        storedManifestJson = payload.get("content").asString.decodeBase64()!!.utf8()
                        storedSha = "sha-commit-${System.currentTimeMillis()}"
                        HttpResp(200, """{"commit":{"sha":"commit-abc1234567"}}""".toByteArray(), mapOf("Content-Type" to "application/json"))
                    }
                }
                path == "/aara3936/PowerOS-Updater/main/updater.json" -> {
                    HttpResp(200, storedManifestJson.toByteArray(), mapOf("Content-Type" to "application/json"))
                }
                path == "/assets/PowerOS_v4.6.0.zip" -> {
                    if (req.method == "HEAD") {
                        HttpResp(200, ByteArray(0), mapOf("Content-Type" to "application/zip", "Content-Length" to sampleZipBytes.size.toString()), headOnly = true)
                    } else {
                        HttpResp(200, sampleZipBytes, mapOf("Content-Type" to "application/zip"))
                    }
                }
                else -> HttpResp(404, """{"message":"Not Found"}""".toByteArray())
            }
        }
        baseUrl = "http://127.0.0.1:${server.port}"
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun testAdminFullLifecycle_publish_validate_freeze_announce_rollback() = runTest {
        val publisher = ReleasePublisher(apiBaseUrl = baseUrl, rawBaseUrl = baseUrl)

        val health = publisher.testRepoConnection(token = "github_pat_test123")
        assertTrue("Expected health success, got $health", health is ApiOpResult.Success)
        val healthData = (health as ApiOpResult.Success).data
        assertTrue(healthData.canPush)
        assertEquals(4999, healthData.rateLimitRemaining)

        val asset = publisher.checkAssetUrl("$baseUrl/assets/PowerOS_v4.6.0.zip")
        assertTrue("Expected asset reachable: $asset", asset.isReachable)
        assertEquals(200, asset.httpCode)
        assertEquals(sampleZipBytes.size.toLong(), asset.contentLengthBytes)

        val pubResult = publisher.publishRelease(
            version = "4.6.0",
            versionCode = 460,
            channel = "stable",
            changelog = "Automated E2E test release 4.6.0",
            downloadUrl = "$baseUrl/assets/PowerOS_v4.6.0.zip",
            sha256 = sampleZipSha256,
            token = "github_pat_test123",
            size = ReleasePublisher.formatBytes(sampleZipBytes.size.toLong()),
            allowCustomDownloadUrl = true
        )
        assertTrue("Expected Success, got $pubResult", pubResult is PublishResult.Success)
        val success = pubResult as PublishResult.Success
        assertEquals("commit-abc1234567", success.commitSha)
        assertFalse("Manifest must not contain escaped slashes", storedManifestJson.contains("\\/"))

        val issues = publisher.validateManifestJson(storedManifestJson)
        val errors = issues.filter { it.severity == "ERROR" }
        assertTrue("Expected zero ERROR schema issues, got $errors", errors.isEmpty())
        assertTrue(
            "Expected only loopback https warning, got $issues",
            issues.all { it.severity == "WARN" && it.message.contains("https://") }
        )

        val dupResult = publisher.publishRelease(
            version = "4.6.0",
            versionCode = 460,
            channel = "stable",
            changelog = "Duplicate code should fail",
            downloadUrl = "https://github.com/aara3936/PowerOS-Updater/releases/download/v4.6.0/a.zip",
            sha256 = "",
            token = "github_pat_test123"
        )
        assertTrue(dupResult is PublishResult.Error)

        val badSha = publisher.publishRelease(
            version = "4.7.0",
            versionCode = 470,
            channel = "stable",
            changelog = "Bad hash",
            downloadUrl = "https://github.com/aara3936/PowerOS-Updater/releases/download/v4.7.0/a.zip",
            sha256 = "not-a-valid-sha",
            token = "github_pat_test123"
        )
        assertTrue(badSha is PublishResult.Error)

        val freezeRes = publisher.updateExistingRelease(
            targetChannel = "stable",
            targetVersionCode = 460,
            updatedRelease = success.release.copy(freeze = true),
            token = "github_pat_test123"
        )
        assertTrue(freezeRes is ApiOpResult.Success)
        assertTrue((freezeRes as ApiOpResult.Success).data.releases.first { it.versionCode == 460 }.freeze)

        val annRes = publisher.publishAnnouncement(
            Announcement("E2E Alert", "2026-12-26", "Automated test broadcast"),
            token = "github_pat_test123"
        )
        assertTrue(annRes is ApiOpResult.Success)
        assertEquals(3, (annRes as ApiOpResult.Success).data.releases.size)
        assertEquals("E2E Alert", annRes.data.announcement?.title)

        val delRes = publisher.deleteRelease("stable", 460, token = "github_pat_test123")
        assertTrue(delRes is ApiOpResult.Success)
        assertEquals(2, (delRes as ApiOpResult.Success).data.releases.size)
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

    private data class HttpReq(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    private data class HttpResp(val code: Int, val body: ByteArray, val headers: Map<String, String> = emptyMap(), val headOnly: Boolean = false)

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
                val method = parts[0]
                val path = parts[1]
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }
                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                val bodyBytes = ByteArray(contentLength)
                var readTotal = 0
                while (readTotal < contentLength) {
                    val n = input.read(bodyBytes, readTotal, contentLength - readTotal)
                    if (n <= 0) break
                    readTotal += n
                }
                val resp = handler(HttpReq(method, path, headers, String(bodyBytes, 0, readTotal, Charsets.UTF_8)))
                val out = s.getOutputStream()
                val sb = StringBuilder()
                sb.append("HTTP/1.1 ${resp.code} ${if (resp.code == 200) "OK" else "ERR"}\r\n")
                sb.append("Connection: close\r\n")
                if (!resp.headers.containsKey("Content-Length")) {
                    sb.append("Content-Length: ${resp.body.size}\r\n")
                }
                resp.headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
                sb.append("\r\n")
                out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
                if (!resp.headOnly && resp.body.isNotEmpty()) out.write(resp.body)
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
