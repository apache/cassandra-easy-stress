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

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

class AtomicBitSet(
    val size: Int,
) {
    private val words = AtomicLongArray((size + 63) ushr 6)
    private val count = AtomicInteger(0)

    /** Sets the bit at [index]. Returns true if this call changed it from unset to set. */
    fun set(index: Int): Boolean {
        val word = index ushr 6
        val mask = 1L shl (index and 63)
        // Avoid a contended write once the bit is already set (e.g. after inserts wrap around).
        if ((words.get(word) and mask) != 0L) return false
        val previous = words.getAndAccumulate(word, mask) { current, bit -> current or bit }
        if ((previous and mask) != 0L) return false
        count.incrementAndGet()
        return true
    }

    /** Returns whether [index] is set. Out-of-range indices are reported as not set. */
    fun get(index: Int): Boolean {
        if (index < 0 || index >= size) return false
        return (words.get(index ushr 6) and (1L shl (index and 63))) != 0L
    }

    /** Number of bits currently set. May briefly lag a concurrent [set]. */
    fun cardinality(): Int = count.get()
}
