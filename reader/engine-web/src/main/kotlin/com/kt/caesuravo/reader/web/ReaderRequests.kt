package com.kt.caesuravo.reader.web

import kotlinx.coroutines.CompletableDeferred

/** Owned by the WebView thread. Renderer loss is terminal even before the view is disposed. */
internal class ReaderRequests<T : Any> {
    private val pending = mutableMapOf<Long, CompletableDeferred<T?>>()
    private var sequence = 0L
    var connected = true
        private set

    fun begin(): Pair<Long, CompletableDeferred<T?>>? {
        if (!connected) return null
        val id = ++sequence
        val result = CompletableDeferred<T?>()
        pending[id] = result
        return id to result
    }

    fun remove(id: Long) {
        pending.remove(id)
    }

    fun reply(id: Long, value: T) {
        pending.remove(id)?.complete(value)
    }

    fun disconnect() {
        connected = false
        // Awaiters on Main.immediate can resume inline and run their finally blocks here.
        val waiting = pending.values.toList()
        pending.clear()
        waiting.forEach { it.complete(null) }
    }
}
