package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import kotlin.concurrent.AtomicInt

private val opened = AtomicInt(0)

/** Each call its own in-memory database, by a name no other test uses. */
actual fun testDatabase(): RexDatabase = iosMemoryDatabase("rex-test-${opened.incrementAndGet()}")
