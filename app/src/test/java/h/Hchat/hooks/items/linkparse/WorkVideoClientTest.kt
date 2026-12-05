package h.Hchat.hooks.items.linkparse

import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WorkVideoClientTest {
    @get:Rule val folder = TemporaryFolder()
    private val id = "7392565659223248165"
    private val detail = """{"status_code":0,"aweme_detail":{"aweme_id":"$id","aweme_type":0,"video":{"duration":600001,"play_addr":{"url_list":["https://v9.douyinvod.com/a.mp4"]}}}}"""

    @Test fun directDouyinLinkUsesOnlyDetailAndPreservesEarlyDuration() {
        val paths = mutableListOf<String>()
        val client = client { request ->
            paths += request.url.host + request.url.encodedPath
            200 to detail
        }
        val resolved = client.resolve(checkNotNull(WorkLinkMatcher.find("https://www.douyin.com/video/$id"))) as WorkResolution.Video
        assertEquals(listOf("api.amemv.com/aweme/v1/aweme/detail/"), paths)
        assertEquals(600001L, resolved.durationMs)
        assertTrue(LinkParseVideoPolicy.exceedsLimit(resolved.durationMs))
    }

    @Test fun shortLinkStopsFollowingAfterValidatedWorkIdWithoutFetchingHtml() {
        val paths = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            paths += request.url.host
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("test")
                .apply {
                    if (request.url.host == "v.douyin.com") {
                        code(302).header("Location", "https://www.iesdouyin.com/share/video/$id/?test=1")
                        body("".toResponseBody())
                    } else { code(200).body(detail.toResponseBody()) }
                }.build()
        }.build()
        val resolved = WorkVideoClient(http).resolve(checkNotNull(WorkLinkMatcher.find("https://v.douyin.com/bg9DH--cvOc/")))
        assertTrue(resolved is WorkResolution.Video)
        assertEquals(listOf("v.douyin.com", "api.amemv.com"), paths)
    }

    @Test fun expiredDownloadBudgetMakesNoRequestAndLeavesNoPartialFile() {
        var requests = 0
        val client = client { requests++; 200 to "" }
        val target = File(folder.root, "video.mp4")
        assertFalse(client.download("https://v9.douyinvod.com/a.mp4", WorkLinkMatcher.Platform.DOUYIN,
            target, deadlineNanos = System.nanoTime() - 1))
        assertEquals(0, requests)
        assertTrue(folder.root.listFiles()!!.isEmpty())
    }

    @Test fun durationMetadataMustBelongToTheRequestedWorkAndBePositive() {
        assertNull(WorkVideoExtractor.douyinDurationMs(detail, "7457473400202726715"))
        assertNull(WorkVideoExtractor.douyinDurationMs(detail.replace("600001", "-1"), id))
        assertNull(WorkVideoExtractor.douyinDurationMs(detail.replace("\"status_code\":0", "\"status_code\":1"), id))
    }

    private fun client(answer: (okhttp3.Request) -> Pair<Int, String>): WorkVideoClient =
        WorkVideoClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (code, body) = answer(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .body(body.toResponseBody()).build()
        }.build())
}
