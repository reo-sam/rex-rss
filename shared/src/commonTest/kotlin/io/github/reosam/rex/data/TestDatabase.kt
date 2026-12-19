package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase

/** A new, empty database in memory: SQLite over JDBC on the JVM, the system's SQLite on iPhone. */
expect fun testDatabase(): RexDatabase
