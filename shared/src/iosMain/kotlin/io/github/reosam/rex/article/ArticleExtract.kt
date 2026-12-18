package io.github.reosam.rex.article

/**
 * iPhone has no Readability (Readability4J is a Java library). With Miniflux the server fetches full
 * articles; on its own Rex treats every page as one with no article in it, and the reader offers the site.
 */
actual fun extractArticle(html: String, pageUrl: String): PageArticle? = null
