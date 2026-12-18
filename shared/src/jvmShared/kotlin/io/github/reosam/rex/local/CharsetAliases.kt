package io.github.reosam.rex.local

import com.fleeksoft.charset.Charset

// Compiled into both the Android and the desktop app (see shared/build.gradle.kts): Ksoup's character
// sets there are java.nio's, whose aliases are a method.
internal actual fun charsetAliases(charset: Charset): Collection<String> = charset.aliases()
