package io.github.reosam.rex.data

import android.content.Context
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.github.reosam.rex.db.RexDatabase

fun androidDatabase(context: Context): RexDatabase =
    RexDatabase(AndroidSqliteDriver(RexDatabase.Schema, context, "rex.db"))
