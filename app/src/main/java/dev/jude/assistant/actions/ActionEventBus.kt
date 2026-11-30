package dev.jude.assistant.actions

import java.util.concurrent.CopyOnWriteArrayList

/** Producer side of the action bus: everything a caller needs to publish an executed action. */
fun interface ActionEventSink {
    fun emit(event: ActionEvent)
}

/**
 * Fan-out registry for [ActionEvent]s. Android-free apart from the event type it carries, so the
 * delivery contract is pinned on the JVM by ActionEventBusTest instead of on a device.
 *
 * Contract:
 * - Delivery is synchronous on the calling thread, in registration order. [ActionEvents] calls it
 *   from the main looper, so listeners always run on the main thread in emission order; a producer
 *   on any other thread only posts.
 * - Delivery iterates a snapshot taken when the event arrives. A listener removed while that event
 *   is being delivered still receives it and nothing later; a listener added mid-delivery starts
 *   with the next event. Neither cancels or shortens the event in flight.
 * - A listener that throws is reported to [onError] and the remaining listeners still run.
 * - Membership is by listener instance: adding the same instance twice is one registration, so an
 *   add/remove pair in a lifecycle cannot drift or leak.
 */
class ActionEventBus(private val onError: (Throwable) -> Unit = {}) {

    private val listeners = CopyOnWriteArrayList<(ActionEvent) -> Unit>()

    /** Registered listener count. Zero after the owning screen removed what it added. */
    val size: Int get() = listeners.size

    fun add(listener: (ActionEvent) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun remove(listener: (ActionEvent) -> Unit) {
        listeners.remove(listener)
    }

    /**
     * Calls every listener registered when this dispatch started. The snapshot is explicit so the
     * contract does not rest on how a particular collection's iterator behaves.
     */
    fun dispatch(event: ActionEvent) {
        for (listener in listeners.toTypedArray()) {
            try {
                listener(event)
            } catch (
                // A listener is third-party code: anything it throws is reported, never rethrown.
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                onError(e)
            }
        }
    }
}
