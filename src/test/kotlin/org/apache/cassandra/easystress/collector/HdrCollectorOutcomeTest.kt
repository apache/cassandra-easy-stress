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
package org.apache.cassandra.easystress.collector

import com.datastax.oss.driver.api.core.cql.AsyncResultSet
import com.datastax.oss.driver.api.core.cql.BoundStatement
import io.mockk.mockk
import org.apache.cassandra.easystress.Either
import org.apache.cassandra.easystress.workloads.Operation
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class HdrCollectorOutcomeTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `failed samples have separate queue inclusive distributions and files`() {
        val collector = HdrCollector(directory.resolve("latency").toString())
        val operations =
            listOf(
                Operation.Mutation(mockk<BoundStatement>()),
                Operation.SelectStatement(mockk<BoundStatement>()),
                Operation.Deletion(mockk<BoundStatement>()),
            )
        for (op in operations) {
            collector.collect(
                mockk(),
                op,
                Either.Left(mockk<AsyncResultSet>()),
                op.createdAtNanos + 5_000_000,
                op.createdAtNanos + 19_000_000,
            )
            collector.collect(
                mockk(),
                op,
                Either.Right(RuntimeException("timeout")),
                op.createdAtNanos + 5_000_000,
                op.createdAtNanos + 37_000_000,
            )
        }
        for (histogram in listOf(collector.mutationHistogram, collector.selectHistogram, collector.deleteHistogram)) {
            assertThat(histogram.totalCount).isEqualTo(1)
            assertThat(histogram.maxValue).isBetween(19_000_000L, 19_200_000L)
        }
        collector.close(mockk())
        for (kind in listOf("mutations", "reads", "deletes")) {
            val success = directory.resolve("latency-$kind.txt").toFile()
            val errors = directory.resolve("latency-$kind-errors.txt").toFile()
            assertThat(success).exists()
            assertThat(errors).exists()
            for (file in listOf(success, errors)) {
                assertThat(file.readText()).containsPattern("Total count\\s*=\\s*1")
            }
            assertThat(errors.readText()).contains("37.")
        }
    }

    @Test
    fun `DDL failures are mutation errors and empty error files remain identifiable`() {
        val collector = HdrCollector(directory.resolve("ddl").toString())
        val op = Operation.DDL("CREATE TABLE test (key int PRIMARY KEY)")
        collector.collect(
            mockk(),
            op,
            Either.Right(RuntimeException("refused")),
            op.createdAtNanos,
            op.createdAtNanos + 1_000_000,
        )
        collector.close(mockk())
        assertThat(collector.mutationHistogram.totalCount).isZero()
        val mutationErrors = directory.resolve("ddl-mutations-errors.txt").toFile().readText()
        val readErrors = directory.resolve("ddl-reads-errors.txt").toFile().readText()
        assertThat(mutationErrors).containsPattern("Total count\\s*=\\s*1")
        assertThat(readErrors).containsPattern("Total count\\s*=\\s*0")
    }
}
