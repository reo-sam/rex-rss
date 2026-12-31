package io.github.reosam.rex.ui

import android.graphics.ImageDecoder
import androidx.compose.ui.graphics.asImageBitmap
import java.nio.ByteBuffer

/** Decoded by Android, .ico files too, or drawn by AndroidSVG. */
internal actual fun decodeIcon(bytes: ByteArray, svg: Boolean): DecodedIcon {
    if (svg) return renderSvg(bytes.decodeToString(), ICON_PX).let { DecodedIcon(it.asImageBitmap(), it.width, it.height) }
    var width = 0
    var height = 0
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        width = info.size.width
        height = info.size.height
        val long = maxOf(width, height)
        require(long <= MAX_ICON_SIDE) { "too large for an icon" }
        // Its dots are read, to tell whether it shows on the theme
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        if (long > ICON_PX) decoder.setTargetSize((width * ICON_PX / long).coerceAtLeast(1), (height * ICON_PX / long).coerceAtLeast(1))
    }
    return DecodedIcon(bitmap.asImageBitmap(), width, height)
}
