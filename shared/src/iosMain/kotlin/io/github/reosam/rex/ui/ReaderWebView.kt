package io.github.reosam.rex.ui

import androidx.compose.ui.graphics.Color
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfFile
import platform.UIKit.UIColor
import platform.UIKit.UIContextMenuConfiguration
import platform.UIKit.UIScreen
import platform.UIKit.UIScrollView
import platform.UIKit.UIScrollViewContentInsetAdjustmentBehavior
import platform.WebKit.WKAudiovisualMediaTypeAll
import platform.WebKit.WKContextMenuElementInfo
import platform.WebKit.WKDataDetectorTypeNone
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationTypeLinkActivated
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject
import platform.posix.memcpy

/*
 * What the reader and the note sheet share on iPhone: a WKWebView set up as Android's WebView is (page
 * scripts off, no link previews, links handed to the app), the bundled fonts, and the scroll view's
 * numbers. The app reads and sets the reading position through the web view's own scroll view; it never
 * runs script in the page.
 */

/** A web view for untrusted post HTML: page scripts off, no data detectors, no link previews. */
@OptIn(ExperimentalForeignApi::class)
internal fun readerWebView(background: Color): WKWebView {
    val config = WKWebViewConfiguration().apply {
        defaultWebpagePreferences.allowsContentJavaScript = false
        preferences.javaScriptCanOpenWindowsAutomatically = false
        allowsInlineMediaPlayback = true
        mediaTypesRequiringUserActionForPlayback = WKAudiovisualMediaTypeAll
        dataDetectorTypes = WKDataDetectorTypeNone
    }
    return WKWebView(frame = CGRectZero.readValue(), configuration = config).apply {
        allowsLinkPreview = false
        allowsBackForwardNavigationGestures = false
        scrollView.contentInsetAdjustmentBehavior = UIScrollViewContentInsetAdjustmentBehavior.UIScrollViewContentInsetAdjustmentNever
        setBackground(background)
    }
}

internal fun WKWebView.setBackground(color: Color) {
    val ui = UIColor.colorWithRed(color.red.toDouble(), color.green.toDouble(), color.blue.toDouble(), color.alpha.toDouble())
    opaque = false
    backgroundColor = ui
    scrollView.backgroundColor = ui
    underPageBackgroundColor = ui
}

/**
 * The page as the web view loads it: the bundled fonts written into it (the web view can't answer the
 * address Android's stylesheet uses for them), and no pinch zoom, as on Android.
 */
internal fun preparedPage(html: String): String =
    withInlineFonts(html, ::bundledFont).replace(VIEWPORT, VIEWPORT_FIXED)

private const val VIEWPORT = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
private const val VIEWPORT_FIXED = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1, maximum-scale=1, user-scalable=no\">"

private val fontCache = mutableMapOf<String, ByteArray?>()

/** A font file from the app bundle's fonts folder, the same files the Android app bundles. */
@OptIn(ExperimentalForeignApi::class)
private fun bundledFont(file: String): ByteArray? = fontCache.getOrPut(file) {
    val dir = NSBundle.mainBundle.resourcePath ?: return@getOrPut null
    val data = NSData.dataWithContentsOfFile("$dir/fonts/$file") ?: return@getOrPut null
    data.toByteArray()
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    if (size == 0) return ByteArray(0)
    return ByteArray(size).apply { usePinned { memcpy(it.addressOf(0), bytes, length) } }
}

/** The address a page was loaded at, written as the web view writes it, without its fragment. */
internal fun pageKey(baseUrl: String): String =
    (NSURL.URLWithString(baseUrl)?.absoluteString ?: baseUrl).substringBefore('#')

/** What the reader does with a navigation the web view asks about. */
internal enum class ReaderNav {
    /** The app's own load of the page. */
    Load,
    /** A tapped link to a place in this page: the web view scrolls there itself. */
    InPage,
    /** A tapped link: the app decides where it goes (note sheet, image viewer, Safari, or nowhere). */
    Route,
    /** Anything else: refused, so the page never navigates by itself. */
    Block,
}

/**
 * Sorts a navigation: [url] is where it goes, [tapped] whether a link was tapped, [mainFrame] whether it
 * loads into the page itself, [page] the [pageKey] of the page shown. Only the app's own loads of the page
 * and tapped links to places in it stay in the web view.
 */
internal fun readerNavigation(url: String, tapped: Boolean, mainFrame: Boolean, page: String): ReaderNav {
    val samePage = url.substringBefore('#') == page
    return when {
        tapped -> if (samePage && '#' in url && mainFrame) ReaderNav.InPage else ReaderNav.Route
        mainFrame && (samePage || url == "about:blank") -> ReaderNav.Load
        else -> ReaderNav.Block
    }
}

/**
 * The web view's navigation and UI delegate: navigations sorted by [readerNavigation], [onRoute] for tapped
 * links, [onInPage] just before an in-page jump, [onLoaded] when a load finishes. Long-press menus on links
 * and images are off, so nothing opens but what [onRoute] opens.
 */
internal class ReaderWebDelegate(
    private val page: () -> String,
    private val onRoute: (String) -> Unit,
    private val onInPage: () -> Unit = {},
    private val onLoaded: () -> Unit = {},
) : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol {
    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val action = decidePolicyForNavigationAction
        val url = action.request.URL?.absoluteString.orEmpty()
        // A link with target="_blank" has no frame; it is a tapped link all the same
        val mainFrame = action.targetFrame?.mainFrame ?: true
        val tapped = action.navigationType == WKNavigationTypeLinkActivated
        when (readerNavigation(url, tapped, mainFrame, page())) {
            ReaderNav.Load -> decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            ReaderNav.InPage -> {
                onInPage()
                decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            }
            ReaderNav.Route -> {
                decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
                onRoute(url)
            }
            ReaderNav.Block -> decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        }
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) = onLoaded()

    @ObjCSignatureOverride
    override fun webView(
        webView: WKWebView,
        contextMenuConfigurationForElement: WKContextMenuElementInfo,
        completionHandler: (UIContextMenuConfiguration?) -> Unit,
    ) = completionHandler(null)
}

/** Called with the reader's web view each time a page finishes loading; only the simulator check sets it. */
internal var readerPageLoaded: ((WKWebView) -> Unit)? = null

/** Pixels per point, to report scrolling in the same units as Android. */
internal val screenScale: Double get() = UIScreen.mainScreen.scale

@OptIn(ExperimentalForeignApi::class)
internal val UIScrollView.offsetY: Double get() = contentOffset.useContents { y }

@OptIn(ExperimentalForeignApi::class)
internal val UIScrollView.contentHeight: Double get() = contentSize.useContents { height }

@OptIn(ExperimentalForeignApi::class)
internal val UIScrollView.viewHeight: Double get() = bounds.useContents { size.height }

@OptIn(ExperimentalForeignApi::class)
internal val UIScrollView.viewWidth: Double get() = bounds.useContents { size.width }

@OptIn(ExperimentalForeignApi::class)
internal fun UIScrollView.scrollToY(y: Double) = setContentOffset(CGPointMake(0.0, y), animated = false)

/** The position as a fraction, from the scroll view's numbers (in points; only their ratio counts). */
internal fun UIScrollView.fraction(): Double =
    ReadingPosition.fraction(offsetY.toInt(), contentHeight.toInt(), viewHeight.toInt())

/** True when the last lines of the post are on screen. */
internal fun UIScrollView.atEnd(): Boolean = offsetY + viewHeight >= contentHeight - 8.0
