package io.github.reosam.rex.data

import io.github.reosam.rex.db.RexDatabase
import java.io.File

/**
 * In a file of its own, as on the desktop. In memory, the driver has one connection and one transaction for
 * every thread: a change made while another thread reads in a transaction, as Home does, can end without the
 * open screens hearing of it.
 */
actual fun testDatabase(): RexDatabase {
    val file = File.createTempFile("rex-test", ".db").apply { delete() }
    file.deleteOnExit()
    return jvmDatabase(file.path)
}
