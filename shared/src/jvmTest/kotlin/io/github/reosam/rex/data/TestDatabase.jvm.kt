package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase

actual fun testDatabase(): RexDatabase = jvmDatabase(null)
