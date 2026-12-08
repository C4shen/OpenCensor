package com.opencensor.app.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareDecoderCoordinatorTest {

    @Test
    fun withLock_runsHighPriorityAheadOfQueuedLowPriority() = runBlocking {
        val coordinator = HardwareDecoderCoordinator()
        val releaseFirst = CompletableDeferred<Unit>()
        val order = ArrayList<String>()

        val blocker = async {
            coordinator.withLock(DecoderPriority.LOW) {
                order.add("first")
                releaseFirst.await()
            }
        }
        yield()

        val lowTask = async {
            coordinator.withLock(DecoderPriority.LOW) {
                order.add("low")
            }
        }
        yield()

        val highTask = async {
            coordinator.withLock(DecoderPriority.HIGH) {
                order.add("high")
            }
        }
        yield()

        releaseFirst.complete(Unit)
        blocker.await()
        lowTask.await()
        highTask.await()

        assertEquals(listOf("first", "high", "low"), order)
    }

    @Test
    fun withLock_throwsExplicitlyOnReentrantCall() = runBlocking {
        val coordinator = HardwareDecoderCoordinator()
        val caught = runCatching {
            coordinator.withLock {
                coordinator.withLock { }
            }
        }.exceptionOrNull()

        assertTrue(caught is IllegalStateException)
    }

    @Test
    fun withLock_cancelledWaitersAndConcurrentHandoffsNeverDeadlockOrLeakOwnership() = runBlocking {
        val coordinator = HardwareDecoderCoordinator()
        val releaseFirst = CompletableDeferred<Unit>()
        val holder = launch(Dispatchers.Default) {
            coordinator.withLock {
                releaseFirst.await()
            }
        }
        yield()

        // Launch waiters and cancel half of them while blocked
        val cancelledJobs = (1..8).map {
            launch(Dispatchers.Default) {
                coordinator.withLock { delay(5L) }
            }
        }
        yield()
        cancelledJobs.forEach { it.cancel() }
        releaseFirst.complete(Unit)
        holder.join()
        cancelledJobs.forEach { it.join() }

        // Subsequent parallel contenders must serialize strictly one-at-a-time and complete cleanly
        var inCritical = 0
        var maxObservedConcurrent = 0
        val completedCount = kotlinx.coroutines.sync.Mutex()
        var ran = 0
        coroutineScope {
            (1..20).map { idx ->
                async(Dispatchers.Default) {
                    coordinator.withLock(if (idx % 2 == 0) DecoderPriority.HIGH else DecoderPriority.LOW) {
                        inCritical++
                        if (inCritical > maxObservedConcurrent) {
                            maxObservedConcurrent = inCritical
                        }
                        delay(2L)
                        inCritical--
                    }
                    completedCount.lock()
                    try {
                        ran++
                    } finally {
                        completedCount.unlock()
                    }
                }
            }.awaitAll()
        }

        assertEquals(20, ran)
        assertEquals(1, maxObservedConcurrent)
    }
}
