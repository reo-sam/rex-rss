package io.github.reosam.rex.data

import app.cash.sqldelight.driver.native.NativeSqliteDriver
import io.github.reosam.rex.db.RexDatabase

/**
 * Opens (and creates on first use, or brings up to date) the database [name] in the app's own folder,
 * on the system's SQLite, which has FTS4 and the unicode61 tokenizer that search needs.
 */
fun iosDatabase(name: String = "rex.db"): RexDatabase =
    RexDatabase(NativeSqliteDriver(RexDatabase.Schema, name))

/** A database that lives only as long as it's open, for tests. Each [name] is its own database. */
fun iosMemoryDatabase(name: String = "rex-memory"): RexDatabase =
    RexDatabase(
        NativeSqliteDriver(
            RexDatabase.Schema, name,
            onConfiguration = { it.copy(inMemory = true) },
        )
    )

