package io.github.reosam.rex.local

import com.fleeksoft.charset.Charset

/** Ksoup's own character sets, whose aliases are a property that may be null. */
internal actual fun charsetAliases(charset: Charset): Collection<String> = charset.aliases?.toList().orEmpty()
