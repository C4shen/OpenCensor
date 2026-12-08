package com.opencensor.app.core

import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Provides coroutine dispatchers cleanly for dependency injection and deterministic testing.
 */
interface DispatcherProvider {
    val main: CoroutineDispatcher
    val default: CoroutineDispatcher
    val io: CoroutineDispatcher
}

object DefaultDispatcherProvider : DispatcherProvider {
    override val main: CoroutineDispatcher get() = Dispatchers.Main
    override val default: CoroutineDispatcher get() = Dispatchers.Default
    override val io: CoroutineDispatcher get() = Dispatchers.IO
}

/**
 * Priority lane for [HardwareDecoderCoordinator.withLock] so interactive playback stepping,
 * analysis, region tracking, and export jump ahead of background scrub-thumbnail batches.
 */
enum class DecoderPriority {
    HIGH,
    LOW
}

/**
 * Process-wide 2-tier priority coordinator serializing concurrent hardware MediaCodec + EGL
 * pipelines with fast reentrancy detection so nested locks fail explicitly instead of deadlocking.
 */
class HardwareDecoderCoordinator {
    private class CoordinatorOwnerElement(val ownerId: Int) : CoroutineContext.Element {
        override val key: CoroutineContext.Key<CoordinatorOwnerElement> get() = OwnerKey
        companion object OwnerKey : CoroutineContext.Key<CoordinatorOwnerElement>
    }

    private class WaiterSlot {
        val signal = CompletableDeferred<Unit>()
        @Volatile
        var grantedId: Int = 0
    }

    private val queueLock = Any()
    private val nextOwnerId = AtomicInteger(1)
    @Volatile
    private var activeOwnerId: Int = 0
    private val highWaiters = ArrayDeque<WaiterSlot>()
    private val lowWaiters = ArrayDeque<WaiterSlot>()

    suspend fun <T> withLock(
        priority: DecoderPriority = DecoderPriority.HIGH,
        block: suspend () -> T
    ): T {
        val currentOwner = kotlin.coroutines.coroutineContext[CoordinatorOwnerElement]?.ownerId ?: 0
        if (currentOwner != 0 && currentOwner == activeOwnerId) {
            error("Reentrant HardwareDecoderCoordinator.withLock call detected on owner=$currentOwner")
        }

        var immediateOwnerId = 0
        var mySlot: WaiterSlot? = null
        synchronized(queueLock) {
            if (activeOwnerId == 0 && highWaiters.isEmpty() && lowWaiters.isEmpty()) {
                immediateOwnerId = nextOwnerId.getAndIncrement()
                activeOwnerId = immediateOwnerId
            } else {
                val slot = WaiterSlot()
                mySlot = slot
                if (priority == DecoderPriority.HIGH) {
                    highWaiters.addLast(slot)
                } else {
                    lowWaiters.addLast(slot)
                }
            }
        }

        val myOwnerId = if (immediateOwnerId != 0) {
            immediateOwnerId
        } else {
            val slot = mySlot!!
            try {
                slot.signal.await()
            } catch (t: Throwable) {
                synchronized(queueLock) {
                    if (!slot.signal.isCompleted) {
                        slot.signal.cancel()
                        highWaiters.remove(slot)
                        lowWaiters.remove(slot)
                    } else if (slot.grantedId != 0 && activeOwnerId == slot.grantedId) {
                        // Lock was handed off right as cancellation raced; pass ownership to next waiter
                        handoffOrReleaseLocked()
                    }
                }
                throw t
            }
            slot.grantedId
        }

        return try {
            withContext(CoordinatorOwnerElement(myOwnerId)) {
                block()
            }
        } finally {
            synchronized(queueLock) {
                if (activeOwnerId == myOwnerId) {
                    handoffOrReleaseLocked()
                }
            }
        }
    }

    private fun handoffOrReleaseLocked() {
        while (true) {
            val next = if (highWaiters.isNotEmpty()) {
                highWaiters.removeFirst()
            } else if (lowWaiters.isNotEmpty()) {
                lowWaiters.removeFirst()
            } else {
                null
            }
            if (next == null) {
                activeOwnerId = 0
                return
            }
            val nextId = nextOwnerId.getAndIncrement()
            activeOwnerId = nextId
            next.grantedId = nextId
            if (next.signal.complete(Unit)) {
                return
            }
        }
    }
}

/**
 * Like [runCatching], but always rethrows [CancellationException] so structured coroutine
 * cancellation is never accidentally swallowed.
 */
inline fun <T> cancellableRunCatching(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (c: CancellationException) {
    throw c
} catch (e: Exception) {
    Result.failure(e)
}
