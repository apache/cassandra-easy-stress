/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.apache.cassandra.easystress

import com.codahale.metrics.MetricRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class OutcomeLatencyReporterTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `CSV includes independent success and error p99 and preserves aggregate count`() {
        val registry = MetricRegistry()
        val metrics = Metrics(registry, emptyList(), 0)
        val reporter = FileReporter(registry, directory.resolve("report.csv").toString(), "test")
        try {
            metrics.recordLatency(metrics.mutations, true, TimeUnit.MILLISECONDS.toNanos(3))
            metrics.recordLatency(metrics.mutations, false, TimeUnit.MILLISECONDS.toNanos(80))
            reporter.report()
        } finally {
            reporter.stop()
            metrics.shutdown()
        }
        val lines = directory.resolve("report.csv").toFile().readLines()
        val headers = lines.first { it.startsWith("Timestamp,") }.split(",")
        val row = lines.last().split(",")
        assertThat(row).hasSameSizeAs(headers)
        assertThat(row[2]).isEqualTo("2")
        assertThat(row[3].toDouble()).isEqualTo(80.0)
        assertThat(headers[13]).isEqualTo("Writes success p99 (ms)")
        assertThat(row[13].toDouble()).isEqualTo(3.0)
        assertThat(headers[14]).isEqualTo("Writes error p99 (ms)")
        assertThat(row[14].toDouble()).isEqualTo(80.0)
        assertThat(row[15]).isEqualTo("-") // no successful reads
        assertThat(row[16]).isEqualTo("-") // no failed reads
    }

    @Test
    fun `console labels outcome percentiles and shows no samples as unavailable`() {
        val registry = MetricRegistry()
        val metrics = Metrics(registry, emptyList(), 0)
        val reporter = SingleLineConsoleReporter(registry)
        val previous = System.out
        val captured = ByteArrayOutputStream()
        try {
            metrics.recordLatency(metrics.mutations, true, TimeUnit.MILLISECONDS.toNanos(3))
            metrics.recordLatency(metrics.mutations, false, TimeUnit.MILLISECONDS.toNanos(80))
            PrintStream(captured).use {
                System.setOut(it)
                reporter.report()
            }
        } finally {
            System.setOut(previous)
            reporter.stop()
            metrics.shutdown()
        }
        val output = captured.toString()
        assertThat(output).contains("Success p99", "Error p99")
        assertThat(output.lines().last { it.isNotBlank() }).contains("-", "80")
    }

    @Test
    fun `an expired outcome window is unavailable even with a nonzero lifetime count`() {
        val registry = MetricRegistry()
        val metrics = Metrics(registry, emptyList(), 0)
        val emptyWindow =
            com.codahale.metrics.Timer(
                object : com.codahale.metrics.Reservoir {
                    override fun size() = 0

                    override fun update(value: Long) = Unit

                    override fun getSnapshot() = com.codahale.metrics.UniformSnapshot(longArrayOf())
                },
            )
        emptyWindow.update(3, TimeUnit.MILLISECONDS)
        assertThat(emptyWindow.count).isEqualTo(1)
        registry.remove("mutations.success")
        registry.register("mutations.success", emptyWindow)
        val file = directory.resolve("expired.csv")
        val reporter = FileReporter(registry, file.toString(), "test")
        try {
            reporter.report()
        } finally {
            reporter.stop()
            metrics.shutdown()
        }
        assertThat(
            file
                .toFile()
                .readLines()
                .last()
                .split(",")[13],
        ).isEqualTo("-")
    }

    @Test
    fun `Prometheus exposes separate outcome counts and latency distributions`() {
        val registry = MetricRegistry()
        val metrics = Metrics(registry, emptyList(), 0)
        try {
            metrics.recordLatency(metrics.selects, true, TimeUnit.MILLISECONDS.toNanos(3))
            metrics.recordLatency(metrics.selects, false, TimeUnit.MILLISECONDS.toNanos(80))
            val exported = io.prometheus.client.CollectorRegistry()
            exported.register(
                io.prometheus.client.dropwizard
                    .DropwizardExports(registry),
            )
            assertThat(exported.getSampleValue("selects_count")).isEqualTo(2.0)
            assertThat(exported.getSampleValue("selects_success_count")).isEqualTo(1.0)
            assertThat(exported.getSampleValue("selects_errors_count")).isEqualTo(1.0)
            val labels = arrayOf("quantile")
            val quantile = arrayOf("0.99")
            assertThat(exported.getSampleValue("selects_success", labels, quantile)).isEqualTo(0.003)
            assertThat(exported.getSampleValue("selects_errors", labels, quantile)).isEqualTo(0.08)
        } finally {
            metrics.shutdown()
        }
    }
}
