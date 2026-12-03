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
import com.datastax.oss.driver.api.core.cql.AsyncResultSet
import com.datastax.oss.driver.api.core.cql.BoundStatement
import io.mockk.mockk
import org.apache.cassandra.easystress.collector.Collector
import org.apache.cassandra.easystress.commands.Run
import org.apache.cassandra.easystress.generators.Registry
import org.apache.cassandra.easystress.workloads.IStressRunner
import org.apache.cassandra.easystress.workloads.Operation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class OutcomeLatencyTest {
    @ParameterizedTest
    @CsvSource(
        "mutation,false,mutations",
        "select,false,selects",
        "deletion,false,deletions",
        "ddl,false,mutations",
        "select,true,populateMutations",
    )
    fun `callback records exactly one aggregate and one matching outcome sample`(
        kind: String,
        populate: Boolean,
        name: String,
    ) {
        val registry = MetricRegistry()
        val metrics = Metrics(registry, emptyList(), 0)
        try {
            val op =
                when (kind) {
                    "select" -> Operation.SelectStatement(mockk<BoundStatement>())
                    "deletion" -> Operation.Deletion(mockk<BoundStatement>())
                    "ddl" -> Operation.DDL("CREATE TABLE test (key int PRIMARY KEY)")
                    else -> Operation.Mutation(mockk<BoundStatement>())
                }
            var collectedNanos = 0L
            val collector =
                object : Collector {
                    override fun collect(
                        ctx: StressContext,
                        op: Operation,
                        result: Either<AsyncResultSet, Throwable>,
                        startNanos: Long,
                        endNanos: Long,
                    ) {
                        collectedNanos = endNanos - op.createdAtNanos
                    }
                }
            val context = StressContext(mockk(), mockk<Run>(), 0, metrics, Registry(), null, collector)
            val runner = mockk<IStressRunner>(relaxed = true)
            // Include genuine time spent queued, before the callback's start timestamp.
            Thread.sleep(20)
            OperationCallback(context, runner, op, System.nanoTime(), populate)
                .accept(null, RuntimeException("timeout"))
            assertThat(registry.timers[name]!!.count).isEqualTo(1)
            assertThat(registry.timers["$name.errors"]!!.count).isEqualTo(1)
            assertThat(registry.timers["$name.errors"]!!.snapshot.max).isEqualTo(collectedNanos)
            assertThat(collectedNanos).isGreaterThanOrEqualTo(20_000_000)
            assertThat(registry.timers["$name.success"]!!.count).isZero()
            assertThat(metrics.errors.count).isEqualTo(1)

            OperationCallback(context, runner, op, System.nanoTime(), populate)
                .accept(mockk<AsyncResultSet>(relaxed = true), null)
            assertThat(registry.timers[name]!!.count).isEqualTo(2)
            assertThat(registry.timers["$name.success"]!!.count).isEqualTo(1)
            assertThat(registry.timers["$name.success"]!!.snapshot.max).isEqualTo(collectedNanos)
            assertThat(registry.timers["$name.errors"]!!.count).isEqualTo(1)
            assertThat(metrics.errors.count).isEqualTo(1)
        } finally {
            metrics.shutdown()
        }
    }

    @org.junit.jupiter.api.Test
    fun `queue rejection records one failed sample including time since creation`() {
        val registry = MetricRegistry()
        val metrics = Metrics(registry, emptyList(), 0)
        val context = StressContext(mockk(), mockk<Run>(), 0, metrics, Registry(), null, mockk(relaxed = true))
        try {
            val op = Operation.SelectStatement(mockk<BoundStatement>())
            RequestQueue.recordRejection(context, op, false, op.createdAtNanos + 7_000_000)
            assertThat(metrics.errors.count).isEqualTo(1)
            assertThat(metrics.selects.count).isEqualTo(1)
            assertThat(registry.timers["selects.errors"]!!.snapshot.max).isEqualTo(7_000_000)
            assertThat(registry.timers["selects.success"]!!.count).isZero()
        } finally {
            metrics.shutdown()
        }
    }
}
