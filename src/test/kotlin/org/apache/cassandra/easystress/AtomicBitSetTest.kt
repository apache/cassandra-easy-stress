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

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AtomicBitSetTest {
    @Test
    fun `tracks set bits across word boundaries`() {
        val bits = AtomicBitSet(130)

        assertThat(bits.set(0)).isTrue()
        assertThat(bits.set(63)).isTrue()
        assertThat(bits.set(64)).isTrue()
        assertThat(bits.set(129)).isTrue()

        assertThat(bits.get(0)).isTrue()
        assertThat(bits.get(63)).isTrue()
        assertThat(bits.get(64)).isTrue()
        assertThat(bits.get(129)).isTrue()
        assertThat(bits.get(1)).isFalse()
        assertThat(bits.get(65)).isFalse()
        assertThat(bits.get(128)).isFalse()
        assertThat(bits.cardinality()).isEqualTo(4)
    }

    @Test
    fun `set is idempotent and only counts first set`() {
        val bits = AtomicBitSet(10)

        assertThat(bits.set(5)).isTrue()
        assertThat(bits.set(5)).isFalse()
        assertThat(bits.cardinality()).isEqualTo(1)
    }

    @Test
    fun `reports out of range indices as not set`() {
        val bits = AtomicBitSet(10)

        assertThat(bits.get(-1)).isFalse()
        assertThat(bits.get(10)).isFalse()
        assertThat(bits.get(Int.MAX_VALUE)).isFalse()
    }

    @Test
    fun `handles concurrent overlapping sets`() {
        val size = 10_000
        val threadCount = 8
        val bits = AtomicBitSet(size)
        val pool = Executors.newFixedThreadPool(threadCount)
        val start = CountDownLatch(1)
        val newlySet = AtomicInteger(0)

        try {
            // Every thread sets every index, so each bit is contended by all threads.
            val futures =
                (0 until threadCount).map {
                    pool.submit {
                        start.await()
                        for (i in 0 until size) {
                            if (bits.set(i)) newlySet.incrementAndGet()
                        }
                    }
                }
            start.countDown()
            futures.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertThat(newlySet.get()).isEqualTo(size)
        assertThat(bits.cardinality()).isEqualTo(size)
        assertThat((0 until size).all { bits.get(it) }).isTrue()
    }
}
