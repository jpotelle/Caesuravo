package com.kt.caesuravo.feature.opds

import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield

class CatalogRequestTest {
    @Test
    fun lateSearchCannotReopenOldResults() = runBlocking {
        val search = CatalogRequest(this)
        val results = mutableListOf<String>()
        lateinit var old: Continuation<String>
        search.start({ suspendCoroutine<String> { old = it } }) { results += it.getOrThrow() }
        yield()
        search.start({ "new" }) { results += it.getOrThrow() }
        yield()
        old.resume("old")
        yield()
        assertEquals(listOf("new"), results)
    }

    @Test
    fun cancelledPageCannotPublishAnErrorOverANewPage() = runBlocking {
        val pages = CatalogRequest(this)
        val published = mutableListOf<Boolean>()
        lateinit var page: Continuation<Unit>
        pages.start({ suspendCoroutine<Unit> { page = it } }) { published += it.isSuccess }
        yield()
        pages.cancel()
        page.resumeWithException(java.io.IOException())
        yield()
        assertEquals(emptyList(), published)
        pages.start({ throw java.io.IOException() }) { published += it.isSuccess }
        yield()
        assertEquals(listOf(false), published)
    }
}
