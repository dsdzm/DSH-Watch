package com.dshwatch.domain.agent.cloud

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudPlanTest {
    private val initial = CloudRunRecord(42, status = "queued")

    @Test fun `stopping a stalled download closes the request without waiting for read timeout`() = kotlinx.coroutines.runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val api = GitHubApi(server.url("/").toString().trimEnd('/')) { null }
            val dest = java.io.File.createTempFile("cloud-test", ".zip")
            try {
                val download = async(kotlinx.coroutines.Dispatchers.IO) { api.downloadArtifact("o/r", 9, dest) }
                assertThat(server.takeRequest(5, java.util.concurrent.TimeUnit.SECONDS)).isNotNull()
                download.cancel()
                kotlinx.coroutines.withTimeout(3000) { download.join() }
                assertThat(download.isCancelled).isTrue()
            } finally {
                dest.delete()
            }
        }
    }

    @Test fun `poll reports network retry and terminal status before returning`() = runTest {
        val events = mutableListOf<String>()
        var attempts = 0
        val result = awaitCloudRun(initial, 90, { run, errors -> events.add("${run.status}/$errors") }) {
            when (++attempts) {
                1 -> throw java.io.IOException("offline")
                2 -> initial.copy(status = "in_progress")
                else -> initial.copy(status = "completed", conclusion = "success")
            }
        }
        assertThat(events).containsExactly("queued/1", "in_progress/0", "completed/0").inOrder()
        assertThat(result.settled).isTrue()
    }

    @Test fun `presets pin template and retain custom builds`() {
        for ((id, plan) in CloudPlan.presets) {
            val selected = CloudPlan.select(id, null, "custom.yml", emptyMap())
            assertThat(selected).isEqualTo(plan)
            if (id.startsWith("android_")) {
                assertThat(plan.inputs).doesNotContainKey("command")
                assertThat(plan.workflow).isEqualTo("dsh-build.yml")
            } else assertThat(plan.inputs["command"]).isNotEmpty()
        }
        assertThat(CloudPlan.select(null, null, "custom.yml", mapOf("flag" to "1")).workflow).isEqualTo("custom.yml")
        assertThat(runCatching { CloudPlan.select("node_test", null, "", mapOf("command" to "other")) }.isFailure).isTrue()
        assertThat(CloudPlan.select("node_test", null, "", mapOf("node_version" to "22")).inputs["node_version"]).isEqualTo("22")
    }

    @Test fun `fast completion returns after ten seconds and stops polling`() = runTest {
        val record = awaitCloudRun(initial, 900) { initial.copy(status = "completed", conclusion = "success") }
        assertThat(record.settled).isTrue()
        assertThat(testScheduler.currentTime).isEqualTo(10000L)
    }

    @Test fun `slow runs keep polling every ten seconds until deadline`() = runTest {
        val times = mutableListOf<Long>()
        val record = awaitCloudRun(initial, 180) {
            times += testScheduler.currentTime
            if (times.size < 3) initial else initial.copy(status = "in_progress")
        }
        assertThat(times).containsExactlyElementsIn((1..17).map { it * 10000L }).inOrder()
        assertThat(record.status).isEqualTo("in_progress")
        assertThat(testScheduler.currentTime).isEqualTo(180000L)
    }

    @Test fun `timeout covers slow requests and rate limits stop immediately`() = runTest {
        assertThat(awaitCloudRun(initial, 30) { delay(100000); initial }).isEqualTo(initial)
        assertThat(testScheduler.currentTime).isEqualTo(30000L)
        assertThat(awaitCloudRun(initial, 900) { throw GitHubException(429, "limit") }).isEqualTo(initial)
        assertThat(testScheduler.currentTime).isEqualTo(40000L)
    }
}
