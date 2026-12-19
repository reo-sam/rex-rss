package io.github.reosam.rex.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.reosam.rex.db.RexDatabase
import java.util.Properties

/** Android's tests run on the computer, with no Android SQLite: the desktop's driver, as jvmTest has. */
actual fun testDatabase(): RexDatabase =
    RexDatabase(JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), RexDatabase.Schema))
