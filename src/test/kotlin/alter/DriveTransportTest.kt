package alter

import alter.sync.*
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.net.URL
import java.net.HttpURLConnection
import java.nio.file.Files

class DriveTransportTest {
    @Test fun paginationVerifiedMediaUploadsAndAccountPauseUseRealHttp() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val requests = mutableListOf<String>(); var updateSeen = false; var fail = false
        server.createContext("/") { exchange -> exchange.use { e ->
            val request = e.requestURI.toString(); synchronized(requests) { requests.add(request) }
            val body = when {
                fail -> "{}"
                e.requestURI.path.endsWith("/files/blob") -> "verified bytes"
                e.requestURI.path.startsWith("/upload/") -> {
                    val bytes = e.requestBody.readAllBytes().toString(Charsets.UTF_8)
                    if (e.requestURI.path.endsWith("/existing")) updateSeen = e.requestHeaders.getFirst("X-HTTP-Method-Override") == "PATCH" && bytes == "snapshot"
                    "{\"id\":\"created\"}"
                }
                e.requestURI.query.orEmpty().contains("pageToken=page2") -> "{\"files\":[{\"id\":\"blob\",\"name\":\"AlterSync-blob-test\"}]}"
                else -> "{\"nextPageToken\":\"page2\",\"files\":[{\"id\":\"device\",\"name\":\"AlterSync-device-phone.json\"}]}"
            }
            val bytes = body.toByteArray()
            e.sendResponseHeaders(if(fail) 401 else 200,bytes.size.toLong()); e.responseBody.write(bytes)
        } }
        server.start(); val dir = Files.createTempDirectory("drive-http").toFile()
        try {
            var allowed = true
            val drive = DriveSyncTransport({ "synthetic-token" }, { check(allowed) }, { address ->
                val uri = URI(address); URL("http://127.0.0.1:${server.address.port}${uri.rawPath}?${uri.rawQuery}").openConnection() as HttpURLConnection
            })
            assertEquals(2,drive.list().size)
            val media = File(dir,"media"); drive.download(DriveSyncTransport.Remote("blob","test"),media,SyncJson.hash("verified bytes".toByteArray()))
            assertEquals("verified bytes",media.readText())
            assertThrows(IllegalArgumentException::class.java) { drive.download(DriveSyncTransport.Remote("blob","test"),File(dir,"bad"),"0".repeat(64)) }
            assertFalse(File(dir,"bad").exists())
            val snapshot = File(dir,"snapshot").apply { writeText("snapshot") }
            drive.upload("AlterSync-device-phone.json",snapshot)
            drive.upload("AlterSync-device-phone.json",snapshot,DriveSyncTransport.Remote("existing","AlterSync-device-phone.json"))
            assertTrue(updateSeen)
            fail = true; assertThrows(IllegalStateException::class.java) { drive.list() }
            val count = requests.size; allowed = false
            assertThrows(IllegalStateException::class.java) { drive.list() }
            assertEquals(count,requests.size)
        } finally { server.stop(0); dir.deleteRecursively() }
    }
}
