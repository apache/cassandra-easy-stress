package org.apache.cassandra.easystress.collector

import com.datastax.oss.driver.api.core.cql.AsyncResultSet
import org.HdrHistogram.SynchronizedHistogram
import org.apache.cassandra.easystress.Context
import org.apache.cassandra.easystress.Either
import org.apache.cassandra.easystress.StressContext
import org.apache.cassandra.easystress.workloads.Operation
import java.io.File
import java.io.PrintStream

/**
 * Stores queue-inclusive latencies separately by operation and outcome.
 * Existing filenames remain success-only; failures use an additional `-errors` suffix.
 */
class HdrCollector(
    val hdrHistogramPrefix: String,
) : Collector {
    // Using a synchronized histogram for now, we may need to change this later if it's a perf bottleneck
    val mutationHistogram = SynchronizedHistogram(2)
    val selectHistogram = SynchronizedHistogram(2)
    val deleteHistogram = SynchronizedHistogram(2)
    val mutationErrorHistogram = SynchronizedHistogram(2)
    val selectErrorHistogram = SynchronizedHistogram(2)
    val deleteErrorHistogram = SynchronizedHistogram(2)

    override fun collect(
        ctx: StressContext,
        op: Operation,
        result: Either<AsyncResultSet, Throwable>,
        startNanos: Long,
        endNanos: Long,
    ) {
        val failed = result is Either.Right
        val histogram =
            when (op) {
                is Operation.Mutation, is Operation.DDL -> {
                    if (failed) mutationErrorHistogram else mutationHistogram
                }
                is Operation.Deletion -> {
                    if (failed) deleteErrorHistogram else deleteHistogram
                }
                is Operation.SelectStatement -> {
                    if (failed) selectErrorHistogram else selectHistogram
                }
                else -> {
                    return
                }
            }
        histogram.recordValue(endNanos - op.createdAtNanos)
    }

    override fun close(ctx: Context) {
        // Empty error files remain explicit, rather than suggesting missing collection.
        val pairs =
            listOf(
                Pair(mutationHistogram, "mutations"),
                Pair(selectHistogram, "reads"),
                Pair(deleteHistogram, "deletes"),
                Pair(mutationErrorHistogram, "mutations-errors"),
                Pair(selectErrorHistogram, "reads-errors"),
                Pair(deleteErrorHistogram, "deletes-errors"),
            )
        for (entry in pairs) {
            val fp = File(hdrHistogramPrefix + "-" + entry.second + ".txt")
            PrintStream(fp).use { stream -> entry.first.outputPercentileDistribution(stream, 1_000_000.0) }
        }
    }
}
