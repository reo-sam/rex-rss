package io.github.reosam.rex.android.listen

import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** Prints every thread's stack when a test runs longer than [seconds], so a hang in CI shows where it is. */
class StackDumpOnHang(private val seconds: Long = 90) : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            val watchdog = Thread {
                try {
                    Thread.sleep(seconds * 1000)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                System.err.println("${description.methodName} has run for $seconds s; every thread's stack:")
                for ((thread, stack) in Thread.getAllStackTraces()) {
                    System.err.println("\"${thread.name}\" ${thread.state}")
                    stack.forEach { System.err.println("    at $it") }
                }
            }.apply { isDaemon = true; start() }
            try {
                base.evaluate()
            } finally {
                watchdog.interrupt()
            }
        }
    }
}
