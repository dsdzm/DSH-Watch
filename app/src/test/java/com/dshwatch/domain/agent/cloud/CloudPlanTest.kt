package com.dshwatch.domain.agent.cloud

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CloudPlanTest {
    private val initial = CloudRunRecord(42, status = "queued")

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

    @Test fun `slow runs back off reset on transition and respect deadline`() = runTest {
        val times = mutableListOf<Long>()
        val record = awaitCloudRun(initial, 180) {
            times += testScheduler.currentTime
            if (times.size < 3) initial else initial.copy(status = "in_progress")
        }
        assertThat(times).containsExactly(10000L, 30000L, 70000L, 85000L, 115000L, 175000L).inOrder()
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
