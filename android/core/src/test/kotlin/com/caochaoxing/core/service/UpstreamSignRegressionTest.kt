// SPDX-License-Identifier: AGPL-3.0-only
// Copyright (c) 2026 Pybsama.

package com.caochaoxing.core.service

import com.caochaoxing.core.crypto.ChaoxingCaptchaSolver
import com.caochaoxing.core.crypto.ChaoxingCrypto
import com.caochaoxing.core.crypto.PixelImage
import com.caochaoxing.core.model.ChaoxingAccountSession
import com.caochaoxing.core.model.ChaoxingCourse
import com.caochaoxing.core.model.ChaoxingStoredCookie
import com.caochaoxing.core.network.ChaoxingHttpClient
import com.caochaoxing.core.signer.ChaoxingSignExecutor
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class UpstreamSignRegressionTest {
    private fun testSession(phone: String = "13800138000"): ChaoxingAccountSession =
        ChaoxingAccountSession(
            phoneNumber = phone,
            encryptedPassword = ChaoxingCrypto.encryptLoginField("demoPass123"),
            name = "Demo Student",
            uid = 1000001,
            puid = 1000001,
            configuredFid = 100,
            deviceCode = "device-seed-001",
            cookies = listOf(
                ChaoxingStoredCookie(name = "UID", value = "1000001", domain = ".chaoxing.com"),
                ChaoxingStoredCookie(name = "_d", value = "seed", domain = ".chaoxing.com"),
            ),
        )

    private fun loginDispatcher(
        onLogin: (() -> Unit)? = null,
        handler: (RecordedRequest) -> MockResponse,
    ): Dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val path = request.path.orEmpty()
            if (path.startsWith("/fanyalogin")) {
                onLogin?.invoke()
                return MockResponse()
                    .setResponseCode(200)
                    .addHeader("Set-Cookie", "UID=1000001; Path=/")
                    .addHeader("Set-Cookie", "_d=refreshed; Path=/")
                    .setBody("""{"status":true}""")
            }
            if (path.startsWith("/apis/login/userLogin4Uname.do")) {
                return MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"result":1,"msg":{"uid":1000001,"puid":1000001,"name":"Demo Student","fid":100,"schoolname":"Demo Uni"}}""")
            }
            return handler(request)
        }
    }

    @Test
    fun uncoveredServicesAutoReloginAndCachedCourseIdSkipsCourseListFetch() = runTest {
        val loginCalls = AtomicInteger(0)
        val courseListCalls = AtomicInteger(0)
        val actCalls = AtomicInteger(0)
        val cloudCalls = AtomicInteger(0)
        val faceProfileCalls = AtomicInteger(0)
        val faceCheckCalls = AtomicInteger(0)
        val signCodeCalls = AtomicInteger(0)

        val server = MockWebServer()
        server.dispatcher = loginDispatcher(onLogin = { loginCalls.incrementAndGet() }) { req ->
            val path = req.path.orEmpty()
            when {
                path.startsWith("/v2/apis/active/student/activelist") -> {
                    if (actCalls.incrementAndGet() == 1) MockResponse().setResponseCode(401)
                    else MockResponse().setResponseCode(200).setBody("""{"data":{"activeList":[]}}""")
                }
                path.startsWith("/api/token/uservalid") -> {
                    if (cloudCalls.incrementAndGet() == 1) MockResponse().setResponseCode(401)
                    else MockResponse().setResponseCode(200).setBody("""{"_token":"tok-refreshed"}""")
                }
                path.startsWith("/v2/apis/sign/collectionfilephotoEnc") -> {
                    if (faceProfileCalls.incrementAndGet() == 1) MockResponse().setResponseCode(401)
                    else MockResponse().setResponseCode(200).setBody("""{"data":{"oldObjectId":"face-obj-123"}}""")
                }
                path.startsWith("/pptSign/check-face-result") -> {
                    if (faceCheckCalls.incrementAndGet() == 1) MockResponse().setResponseCode(401)
                    else MockResponse().setResponseCode(200).setBody("""{"status":true,"msg":"ok","enc":"face-enc-xyz"}""")
                }
                path.startsWith("/widget/sign/pcStuSignController/checkSignCode") -> {
                    if (signCodeCalls.incrementAndGet() == 1) MockResponse().setResponseCode(401)
                    else MockResponse().setResponseCode(200).setBody("""{"result":1,"msg":"ok"}""")
                }
                path.startsWith("/v2/apis/active/getPPTActiveInfo") -> {
                    MockResponse().setResponseCode(200).setBody(
                        """{"data":{"name":"QR Sign","otherId":2,"courseId":0,"classId":222,"ifrefreshewm":1}}""",
                    )
                }
                path.startsWith("/mycourse/backclazzdata") -> {
                    courseListCalls.incrementAndGet()
                    MockResponse().setResponseCode(200).setBody("""{"channelList":[]}""")
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val endpoints = ChaoxingEndpoints.forTesting(server.url("/").toString())
            val client = ChaoxingHttpClient.createForLoopbackTesting(testSession())
            val course = ChaoxingCourse("Math", "Prof", 111L, 222, "")

            assertTrue(ChaoxingActivityService.fetchCourseActivities(endpoints, client, course).isEmpty())
            assertEquals("tok-refreshed", ChaoxingCloudDriveService.getCloudToken(endpoints, client))
            assertEquals("face-obj-123", ChaoxingFaceService.fetchUserProfileFaceObjectId(endpoints, client))
            assertEquals(
                "face-enc-xyz",
                ChaoxingFaceService.checkFaceResultAndGetEnc(endpoints, client, objectId = "face-obj-123", activeId = 9001L),
            )
            assertTrue(ChaoxingSignExecutor.checkSignCode(endpoints, client, 9001L, "1234"))
            assertEquals(5, loginCalls.get(), "Each 401 should recover via auto-reLogin")

            val detail = ChaoxingActivityService.fetchSignDetail(
                endpoints = endpoints,
                client = client,
                activeId = 9001L,
                fallbackClassId = 222,
                fallbackCourseId = 0L,
                cachedCourseIdByClassId = mapOf(222 to 999888L),
            )
            assertEquals(999888L, detail.signOutInfo.courseId)
            assertEquals(0, courseListCalls.get(), "cachedCourseIdByClassId must avoid /mycourse/backclazzdata round-trip")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun concurrentSiblingRequestsSurviveReloginWithoutSessionExpiredError() = runTest {
        val loginCalls = AtomicInteger(0)
        val firstBatchGate = CountDownLatch(2)
        val courseCalls = AtomicInteger(0)

        val server = MockWebServer()
        server.dispatcher = loginDispatcher(onLogin = { loginCalls.incrementAndGet() }) { req ->
            val path = req.path.orEmpty()
            if (path.startsWith("/mycourse/backclazzdata")) {
                val n = courseCalls.incrementAndGet()
                if (n <= 2) {
                    firstBatchGate.countDown()
                    firstBatchGate.await(2, TimeUnit.SECONDS)
                    if (n == 1) {
                        MockResponse().setResponseCode(401)
                    } else {
                        Thread.sleep(60)
                        MockResponse().setResponseCode(200).setBody("""{"channelList":[]}""")
                    }
                } else {
                    MockResponse().setResponseCode(200).setBody("""{"channelList":[]}""")
                }
            } else {
                MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val endpoints = ChaoxingEndpoints.forTesting(server.url("/").toString())
            val client = ChaoxingHttpClient.createForLoopbackTesting(testSession())
            val results = coroutineScope {
                listOf(
                    async { ChaoxingCourseService.fetchCourses(endpoints, client) },
                    async { ChaoxingCourseService.fetchCourses(endpoints, client) },
                ).awaitAll()
            }
            assertEquals(2, results.size)
            assertEquals(1, loginCalls.get(), "Coalesced reLogin should run exactly once")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun captchaSolverHandlesTightlyCroppedBorderAndRunsFast() {
        val bgW = 320
        val bgH = 160
        val cutW = 60
        val cutH = 60
        val targetX = 187
        val targetY = 48

        val rng = Random(42)
        val bg = IntArray(bgW * bgH) { i ->
            val x = i % bgW
            val y = i / bgW
            val v = (60 + ((x * 7 + y * 11) % 30) + rng.nextInt(-5, 6)).coerceIn(0, 255)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }

        val cut = IntArray(cutW * cutH)
        for (dy in 0 until cutH) {
            for (dx in 0 until cutW) {
                val inCorner = (dx < 8 && dy < 8) || (dx >= cutW - 8 && dy >= cutH - 8)
                if (!inCorner) {
                    cut[dy * cutW + dx] = 0xFFFFFFFF.toInt()
                    bg[(targetY + dy) * bgW + (targetX + dx)] = 0xFFF0F0F0.toInt()
                }
            }
        }

        val shadeImg = PixelImage(bgW, bgH, bg)
        val cutImg = PixelImage(cutW, cutH, cut)
        repeat(2) { ChaoxingCaptchaSolver.estimateXPosition(shadeImg, cutImg) }

        val t0 = System.nanoTime()
        val solved = ChaoxingCaptchaSolver.estimateXPosition(shadeImg, cutImg)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0

        assertNotNull(solved)
        assertTrue(solved!! in (targetX - 2)..(targetX + 2), "Expected $targetX±2, got $solved")
        assertTrue(elapsedMs < 100.0, "Branch-and-bound solver took ${elapsedMs}ms (expected <100ms)")
    }

}
