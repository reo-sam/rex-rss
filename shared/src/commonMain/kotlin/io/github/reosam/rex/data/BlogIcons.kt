package io.github.reosam.rex.data

import io.github.reosam.rex.local.WebAddress
import kotlin.io.encoding.Base64

/** A larger icon isn't taken: most are under 20 KB, and an .ico holding several sizes can reach a few hundred. */
const val MAX_ICON_BYTES = 512 * 1024

/** The picture in "image/png;base64,iVBOR…", with or without "data:" before it; null when it can't be read. */
internal fun base64Picture(data: String): ByteArray? {
    val at = data.indexOf(BASE64_MARK)
    if (at < 0) return null
    return try {
        Base64.Mime.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(data, at + BASE64_MARK.length).takeIf { it.isNotEmpty() }
    } catch (e: IllegalArgumentException) {
        null
    }
}

private const val BASE64_MARK = ";base64,"

/** A blog, by its site's [address], and the picture it has for an icon. */
internal class IconUse(val feedId: Long, val iconId: Long, val address: String)

/**
 * The icons that tell a blog apart, by blog. A picture that blogs of different sites have, as every Substack
 * without one of its own has Substack's, says nothing about any of them, so none of them gets it.
 */
internal fun ownIcons(uses: List<IconUse>): Map<Long, Long> =
    uses.groupBy { it.iconId }.values.filter { blogs -> areOneSite(blogs.map { it.address }) }
        .flatten().associate { it.feedId to it.iconId }

/**
 * Whether these are all addresses of one site: the same host, and one of them at or above all the others.
 * example.com and example.com/podcast are; a.substack.com and b.substack.com aren't, and neither are
 * medium.com/@a and medium.com/@b, or two channels on YouTube, which share a host and nothing else.
 */
internal fun areOneSite(addresses: List<String>): Boolean {
    val places = addresses.map { sitePlace(it) }.distinct()
    if (places.size < 2) return true
    val top = places.minBy { it.folders.size }
    return places.all { it.host.isNotEmpty() && it.host == top.host && it.folders.take(top.folders.size) == top.folders }
}

private data class SitePlace(val host: String, val folders: List<String>)

private fun sitePlace(address: String): SitePlace {
    val a = WebAddress.parse(address)
    return SitePlace(siteHost(address), a.rawPath.split('/').filter { it.isNotEmpty() })
}

/** The host as one site's addresses share it: small letters, no "www.", and its port only when it isn't the usual one. */
internal fun siteHost(address: String): String =
    WebAddress.parse(address).authority.orEmpty().substringAfterLast('@').lowercase()
        .removeSuffix(":443").removeSuffix(":80").removePrefix("www.")
