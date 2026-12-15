package io.github.reosam.rex.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.reosam.rex.db.RexDatabase
import java.util.Properties

/** Opens (and creates on first use) the database at [path], or an in-memory one when [path] is null. */
fun jvmDatabase(path: String?): RexDatabase {
    val url = if (path == null) JdbcSqliteDriver.IN_MEMORY else "jdbc:sqlite:$path"
    val driver = JdbcSqliteDriver(url, Properties(), RexDatabase.Schema)
    return RexDatabase(driver)
}
