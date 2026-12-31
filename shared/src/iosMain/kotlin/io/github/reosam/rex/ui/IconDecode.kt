package io.github.reosam.rex.ui

internal actual fun decodeIcon(bytes: ByteArray, svg: Boolean): DecodedIcon = decodeIconWithSkia(bytes, svg, ::renderSvg)
