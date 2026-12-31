package io.github.reosam.rex

import io.github.reosam.rex.data.SettingsFileException
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import io.github.reosam.rex.data.ReaderOrigin
import androidx.compose.material3.MaterialTheme
import io.github.reosam.rex.ui.BarIcon
import io.github.reosam.rex.ui.AddBlogScreen
import io.github.reosam.rex.ui.BlogScreen
import io.github.reosam.rex.ui.BlogsSection
import io.github.reosam.rex.ui.FileKind
import io.github.reosam.rex.ui.PhoneStart
import io.github.reosam.rex.ui.WelcomeScreen
import io.github.reosam.rex.ui.importMessage
import io.github.reosam.rex.ui.AboutScreen
import io.github.reosam.rex.ui.HelpScreen
import io.github.reosam.rex.ui.RexWordmark
import io.github.reosam.rex.ui.crownColor
import io.github.reosam.rex.ui.SettingsTransferSection
import io.github.reosam.rex.ui.ListeningSection
import io.github.reosam.rex.ui.NowPlayingBar
import io.github.reosam.rex.ui.ListenQueueSheet
import io.github.reosam.rex.ui.LocalListenNext
import androidx.compose.runtime.CompositionLocalProvider
import io.github.reosam.rex.ui.CrashReportsScreen
import io.github.reosam.rex.ui.DigestScreen
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import io.github.reosam.rex.ui.RexIcons
import io.github.reosam.rex.ui.HomeScreen
import io.github.reosam.rex.ui.FiltersScreen
import io.github.reosam.rex.ui.SearchScreen
import io.github.reosam.rex.ui.BlogIcons
import io.github.reosam.rex.ui.EverythingScreen
import io.github.reosam.rex.ui.LocalBlogIcons
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import io.github.reosam.rex.ui.HidePostsLikeThis
import io.github.reosam.rex.ui.LevelsScreen
import io.github.reosam.rex.ui.PlatformBackHandler
import io.github.reosam.rex.ui.ReaderScreen
import io.github.reosam.rex.ui.RexPlatform
import io.github.reosam.rex.ui.RexTheme
import io.github.reosam.rex.ui.SettingsScreen
import io.github.reosam.rex.ui.SignInScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The app's name, shown as the title of Home and of the desktop window. */
const val APP_NAME = "Rex"

sealed interface Screen {
    data object Home : Screen
    data object Digest : Screen
    data object Settings : Screen
    data object Levels : Screen
    data object CrashReports : Screen
    data object About : Screen
    data object Help : Screen
    data object ChangeServer : Screen
    /** Add a blog; with the [address] of a page shared with Rex, looked up at once ([share] tells shares apart). */
    data class AddBlog(val address: String = "", val share: Int = 0) : Screen
    data class Blog(val feedId: Long) : Screen
    /** Every rule ([feedId] null), or one blog's own. */
    data class Filters(val feedId: Long?) : Screen
    data class Reader(val entryId: Long, val origin: ReaderOrigin) : Screen
    /** Search; [query] lives here so it is still there on coming back from a post. */
    data class Search(val query: String = "") : Screen
    data object Everything : Screen
}

/** The whole app: sign-in until a server is set, then Home and the screens it opens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(rex: RexApp, platform: RexPlatform) {
    val theme by rex.theme.collectAsState()
    RexTheme(theme) {
        val signedIn by rex.signedIn.collectAsState()
        val status by rex.syncStatus.collectAsState()
        val scope = rememberCoroutineScope()
        val screens = rememberOpenScreens()
        // Read again when another device's choices arrive
        val taken by rex.settingsTaken.collectAsState()
        var postsPerBlog by remember(taken) { mutableStateOf(rex.repo.postsPerBlog) }
        var newBlogLevel by remember(taken) { mutableStateOf(rex.repo.newBlogLevel) }
        var digestPeriod by remember(taken) { mutableStateOf(rex.repo.digestPeriod) }
        var fetchOnMobileData by remember { mutableStateOf(rex.repo.fetchOnMobileData) }
        var textOptionsOpen by remember { mutableStateOf(false) }
        // The post "Hide posts like this…" was chosen from, while its sheet is open
        var hideFrom by remember { mutableStateOf<Long?>(null) }
        var homeMenuOpen by remember { mutableStateOf(false) }
        // Read once: what is drawn and the place it is drawn at belong together
        val top = screens.top
        val screen = top.screen

        fun go(s: Screen) = screens.go(s)
        fun back() {
            screens.back()
            textOptionsOpen = false
        }
        fun replaceTop(s: Screen) = screens.replaceTop(s)
        fun syncNow() = scope.launch { runCatching { rex.sync() } }
        val snackbar = remember { SnackbarHostState() }
        // Listening (M7 Part 3): the Listen next queue's sheet, and Listen next in the post menus when the switch is on
        var queueOpen by remember { mutableStateOf(false) }
        val listenButton by rex.listenButton.collectAsState()
        val listenNext: ((Long) -> Unit)? = platform.listen?.takeIf { listenButton }?.let { listen ->
            { id ->
                // Nothing playing: the post starts now; otherwise it plays after the one playing and those queued
                if (rex.listening.now.value == null) listen.listen(id)
                else {
                    rex.listenNext(id)
                    scope.launch { snackbar.showSnackbar("Added to Listen next") }
                }
            }
        }

        // A page shared with Rex opens Add a blog over whatever is showing, once Rex is set up
        val sharedPage by rex.sharedPage.collectAsState()
        LaunchedEffect(sharedPage, signedIn) {
            val shared = sharedPage ?: return@LaunchedEffect
            val address = shared.address
            if (address != null && !signedIn) return@LaunchedEffect // kept until then
            rex.sharedPageOpened()
            queueOpen = false; hideFrom = null; homeMenuOpen = false; textOptionsOpen = false
            if (address == null) {
                if (signedIn) screens.backToHome()
                // Long: Rex has only just come to the front
                scope.launch { snackbar.showSnackbar("What you shared has no web address in it.", duration = SnackbarDuration.Long) }
            } else {
                val add = Screen.AddBlog(address, shared.nth)
                if (screens.top.screen is Screen.AddBlog) replaceTop(add) else go(add)
            }
        }

        // Unsubscribing with Miniflux: Undo is offered for one blog after another, and only when it has run out is
        // the server told. Kept in the database, so it starts over when Rex was closed, or the phone turned, before that
        LaunchedEffect(Unit) {
            while (true) {
                val blog = rex.unsubscribing.first { it.isNotEmpty() }.first()
                val result = snackbar.showSnackbar("Unsubscribing from ${blog.title}", actionLabel = "Undo", duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) {
                    rex.undoUnsubscribe(blog.id)
                    continue
                }
                val settled = try {
                    rex.finishUnsubscribing(blog.id)
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive() // only signing out stopped it, and this goes on
                    true
                }
                if (!settled) scope.launch {
                    snackbar.showSnackbar("Your server hasn't deleted ${blog.title} yet. Rex tries again at every sync.", duration = SnackbarDuration.Long)
                }
            }
        }
        // What the server refused, now or in a sync nobody watched
        LaunchedEffect(Unit) {
            while (true) {
                val (blog, why) = rex.notUnsubscribed.first { it.isNotEmpty() }.first()
                snackbar.showSnackbar("Couldn't unsubscribe from ${blog.title}, so it's back in Rex. $why", duration = SnackbarDuration.Long)
                rex.toldNotUnsubscribed(blog.id)
            }
        }

        if (!signedIn) {
            Scaffold(snackbarHost = { SnackbarHost(snackbar, Modifier.testTag("snackbar")) }) { padding ->
                WelcomeScreen(
                    platform = platform,
                    initialUrl = rex.serverUrl.orEmpty(),
                    onSignIn = { url, key ->
                        rex.signIn(url, key)
                        screens.startAfresh()
                        platform.onSignedIn()
                        syncNow()
                    },
                    checkSettings = { text ->
                        try { rex.previewSettings(text); null } catch (e: SettingsFileException) { e.message }
                    },
                    onStartOnPhone = { level, start ->
                        rex.startOnThisPhone(level)
                        newBlogLevel = level
                        fetchOnMobileData = rex.repo.fetchOnMobileData
                        screens.startAfresh()
                        when (start) {
                            is PhoneStart.Opml -> {
                                val r = runCatching { rex.importOpml(start.text) }.getOrNull()
                                if (r != null) scope.launch { snackbar.showSnackbar(importMessage(r)) }
                            }
                            is PhoneStart.Settings -> {
                                val r = runCatching { rex.importSettings(rex.previewSettings(start.text), subscribeMissing = true) }.getOrNull()
                                newBlogLevel = rex.repo.newBlogLevel
                                digestPeriod = rex.repo.digestPeriod
                                postsPerBlog = rex.repo.postsPerBlog
                                if (r != null) scope.launch {
                                    snackbar.showSnackbar(
                                        (if (r.subscribed == 1) "Added 1 blog" else "Added ${r.subscribed} blogs") +
                                            " from your settings file, with their levels."
                                    )
                                }
                            }
                            PhoneStart.AddBlog -> go(Screen.AddBlog())
                        }
                        platform.onSignedIn()
                        syncNow()
                    },
                    modifier = Modifier.padding(padding),
                    sharedAddress = sharedPage?.address,
                )
            }
            return@RexTheme
        }

        PlatformBackHandler(enabled = screens.size > 1) { back() }

        val blogIcons = remember(rex) { BlogIcons(rex.repo::iconData) }
        CompositionLocalProvider(LocalListenNext provides listenNext, LocalBlogIcons provides blogIcons) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar, Modifier.testTag("snackbar")) },
            // While a post is read aloud: its title and play or pause, on the lists (not in the reader, whose bar has them)
            bottomBar = {
                val listen = platform.listen
                if (listen != null && (screen == Screen.Home || screen == Screen.Digest || screen is Screen.Blog || screen is Screen.Search)) {
                    NowPlayingBar(rex, listen, onOpen = { id ->
                        rex.repo.post(id)?.let { go(Screen.Reader(id, ReaderOrigin.Blog(it.feedId))) }
                    }, onQueue = { queueOpen = true })
                }
            },
            topBar = {
                TopAppBar(
                    title = {
                        val title = titleFor(screen, rex)
                        if (screen is Screen.Reader) {
                            // The blog's name; tapping it opens the blog's page
                            val feedId = rex.repo.post(screen.entryId)?.feedId
                            Text(
                                title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("readerBlogName")
                                    .clickable(enabled = feedId != null) { feedId?.let { go(Screen.Blog(it)) } },
                            )
                        } else if (screen == Screen.Home || screen == Screen.Digest) {
                            RexWordmark(crownColor(theme), Modifier.testTag("wordmark"))
                        } else {
                            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                    navigationIcon = {
                        if (screens.size > 1) {
                            IconButton(onClick = { back() }, modifier = Modifier.testTag("back")) {
                                Icon(RexIcons.Back, contentDescription = "Back")
                            }
                        }
                    },
                    actions = {
                        if (screen is Screen.Reader) {
                            BarIcon(label = "Text options", tag = "textOptionsButton", onClick = { textOptionsOpen = !textOptionsOpen }) {
                                Text("Aa", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        if (screen == Screen.Home || screen == Screen.Digest) {
                            BarIcon(RexIcons.Search, label = "Search", tag = "searchButton", onClick = { go(Screen.Search()) })
                            TextButton(onClick = { go(Screen.Levels) }, modifier = Modifier.testTag("levels")) {
                                Text("Levels")
                            }
                            TextButton(onClick = { go(Screen.Settings) }, modifier = Modifier.testTag("settings")) {
                                Text("Settings")
                            }
                            Box {
                                BarIcon(RexIcons.More, label = "More", tag = "homeMenu", onClick = { homeMenuOpen = true })
                                DropdownMenu(expanded = homeMenuOpen, onDismissRequest = { homeMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("Everything") },
                                        onClick = { homeMenuOpen = false; go(Screen.Everything) },
                                        modifier = Modifier.testTag("everythingButton"),
                                    )
                                }
                            }
                        }
                    },
                )
            },
        ) { padding ->
            val inner = Modifier.padding(padding)
            // Each screen is found where it was left on coming back to it. The two tabs are held below, under the row
            // they share; the reader isn't, because a post's place is in the database
            val tabs = screen == Screen.Home || screen == Screen.Digest
            screens.Keeping(if (tabs || screen is Screen.Reader) null else top.place) { when (screen) {
                Screen.Home, Screen.Digest -> Column(inner.fillMaxSize()) {
                    // Home and Digest are the two tabs under every other screen
                    val tab = if (screen == Screen.Home) 0 else 1
                    PrimaryTabRow(selectedTabIndex = tab) {
                        Tab(selected = tab == 0, onClick = { replaceTop(Screen.Home) },
                            text = { Text("Home") }, modifier = Modifier.testTag("tabHome"))
                        Tab(selected = tab == 1, onClick = { replaceTop(Screen.Digest) },
                            text = { Text("Digest") }, modifier = Modifier.testTag("tabDigest"))
                    }
                    screens.Keeping(top.place) { if (screen == Screen.Home) {
                        HomeScreen(
                            rex = rex,
                            postsPerBlog = postsPerBlog,
                            refreshing = status.running,
                            onRefresh = { syncNow() },
                            onOpenPost = { go(Screen.Reader(it, ReaderOrigin.Home)) },
                            onOpenBlog = { go(Screen.Blog(it)) },
                            refreshHint = platform.refreshHint,
                            onHideLikeThis = { hideFrom = it },
                        )
                    } else {
                        DigestScreen(
                            rex = rex,
                            refreshing = status.running,
                            onRefresh = { syncNow() },
                            onOpenPost = { id, week -> go(Screen.Reader(id, ReaderOrigin.Digest(week))) },
                            onOpenBlog = { go(Screen.Blog(it)) },
                        )
                    } }
                }
                Screen.Settings -> SettingsScreen(
                    phoneOnly = rex.isPhoneOnly,
                    deviceName = platform.deviceName,
                    serverUrl = rex.serverUrl.orEmpty(),
                    username = rex.username.orEmpty(),
                    postsPerBlog = postsPerBlog,
                    onPostsPerBlog = { rex.repo.postsPerBlog = it; postsPerBlog = it },
                    newBlogLevel = newBlogLevel,
                    onNewBlogLevel = { rex.repo.newBlogLevel = it; newBlogLevel = it },
                    digestPeriod = digestPeriod,
                    onDigestPeriod = { rex.repo.digestPeriod = it; digestPeriod = it },
                    lastSync = rex.repo.lastSyncEnd,
                    now = rex.now(),
                    status = status,
                    onSyncNow = { syncNow() },
                    onChangeServer = { go(Screen.ChangeServer) },
                    onCrashReports = { go(Screen.CrashReports) },
                    onFilters = { go(Screen.Filters(null)) },
                    theme = theme,
                    onTheme = rex::setTheme,
                    onAbout = { go(Screen.About) },
                    onHelp = { go(Screen.Help) },
                    fetchOnMobileData = if (rex.isPhoneOnly && platform.hasMobileData) fetchOnMobileData else null,
                    onFetchOnMobileData = {
                        rex.repo.fetchOnMobileData = it
                        fetchOnMobileData = it
                        platform.fetchingRulesChanged()
                    },
                    blogs = { BlogsSection(rex, platform, onAddBlog = { go(Screen.AddBlog()) }, onImported = { syncNow() }) },
                    listening = platform.listen?.let { listen -> { ListeningSection(rex, listen) } },
                    transfer = if (platform.canUseFiles) {
                        { SettingsTransferSection(rex, platform, onImported = {
                            postsPerBlog = rex.repo.postsPerBlog
                            newBlogLevel = rex.repo.newBlogLevel
                            digestPeriod = rex.repo.digestPeriod
                        }, onSubscribed = { syncNow() }) }
                    } else null,
                    onExportFirst = if (platform.canUseFiles) {
                        { done -> platform.saveFile(rex.settingsFileName(), rex.exportSettings(), FileKind.Settings, done) }
                    } else null,
                    onSignOut = {
                        platform.onSignedOut()
                        scope.launch {
                            rex.signOut()
                            screens.startAfresh()
                        }
                    },
                    modifier = inner,
                )
                Screen.About -> AboutScreen(platform::licenceText, platform::openUrl, inner, version = rex.appVersion)
                Screen.Help -> HelpScreen(inner)
                Screen.CrashReports -> CrashReportsScreen(
                    reports = rex.crashReports,
                    onShare = platform::shareText,
                    debugBuild = platform.isDebugBuild,
                    modifier = inner,
                )
                Screen.Levels -> LevelsScreen(
                    rex = rex,
                    onOpenBlog = { go(Screen.Blog(it)) },
                    modifier = inner,
                )
                Screen.ChangeServer -> SignInScreen(
                    initialUrl = rex.serverUrl.orEmpty(),
                    onSignIn = { url, key ->
                        rex.signIn(url, key)
                        screens.forgetTabs() // another server, other blogs
                        back()
                        platform.onSignedIn()
                        syncNow()
                    },
                    modifier = inner,
                )
                is Screen.Reader -> ReaderScreen(
                    rex = rex,
                    entryId = screen.entryId,
                    origin = screen.origin,
                    platform = platform,
                    // Next replaces the post, so back still returns to the list
                    onOpenNext = { replaceTop(Screen.Reader(it, screen.origin)) },
                    showTextOptions = textOptionsOpen,
                    onDismissTextOptions = { textOptionsOpen = false },
                    modifier = inner,
                    onOpenBlog = { go(Screen.Blog(it)) },
                    onListenQueue = { queueOpen = true },
                    onBack = { back() },
                )
                is Screen.Blog -> BlogScreen(
                    rex = rex,
                    feedId = screen.feedId,
                    onOpenPost = { go(Screen.Reader(it, ReaderOrigin.Blog(screen.feedId))) },
                    onOpenSite = platform::openUrl,
                    onUnsubscribe = {
                        val feedId = screen.feedId
                        if (!rex.isPhoneOnly) {
                            rex.startUnsubscribing(feedId) // and then unsubscribing, above
                            back()
                            // A post of the blog it was opened from, say, has nothing to go back to
                            while (screens.size > 1 && isOf(screens.top.screen, feedId, rex)) back()
                        } else {
                            val title = rex.repo.feed(feedId)?.title.orEmpty()
                            val at = rex.unsubscribe(feedId)
                            back()
                            scope.launch {
                                val result = snackbar.showSnackbar(
                                    "Unsubscribed from $title", actionLabel = "Undo", duration = SnackbarDuration.Long,
                                )
                                if (result == SnackbarResult.ActionPerformed) rex.undoUnsubscribe(feedId)
                                else rex.purgeUnsubscribed(before = at)
                            }
                        }
                    },
                    modifier = inner,
                    onHideLikeThis = { hideFrom = it },
                    onOpenFilters = { go(Screen.Filters(screen.feedId)) },
                )
                is Screen.Filters -> FiltersScreen(rex, screen.feedId, inner, platform.postMenuHint)
                is Screen.Search -> SearchScreen(
                    rex = rex,
                    query = screen.query,
                    onQueryChange = { replaceTop(Screen.Search(it)) },
                    onOpenBlog = { go(Screen.Blog(it)) },
                    // Next goes on through the post's own blog
                    onOpenPost = { id, feedId -> go(Screen.Reader(id, ReaderOrigin.Blog(feedId))) },
                    modifier = inner,
                )
                Screen.Everything -> EverythingScreen(rex, onOpenPost = { go(Screen.Reader(it, ReaderOrigin.Everything)) }, modifier = inner)
                // A new share starts the screen afresh
                is Screen.AddBlog -> key(screen) {
                    AddBlogScreen(
                        rex = rex,
                        onAdded = {
                            replaceTop(Screen.Blog(it))
                            scope.launch { rex.fetchIcons() }
                        },
                        onOpenBlog = { replaceTop(Screen.Blog(it)) },
                        modifier = inner,
                        initialAddress = screen.address,
                        sharingHint = platform.takesSharedPages && screen.address.isEmpty(),
                    )
                }
            } }
            if (queueOpen) ListenQueueSheet(rex, onDismiss = { queueOpen = false })
            hideFrom?.let { entryId ->
                HidePostsLikeThis(
                    rex = rex,
                    entryId = entryId,
                    onDismiss = { hideFrom = null },
                    onHidden = { rule, hidden ->
                        hideFrom = null
                        scope.launch {
                            val result = snackbar.showSnackbar(
                                if (hidden == 1) "Hidden 1 post" else "Hidden $hidden posts",
                                actionLabel = "Undo", duration = SnackbarDuration.Long,
                            )
                            if (result == SnackbarResult.ActionPerformed) rex.repo.deleteRule(rule.id)
                        }
                    },
                )
            }
        }
        }
    }
}

/** Whether [screen] shows something of blog [feedId]. */
private fun isOf(screen: Screen, feedId: Long, rex: RexApp): Boolean = when (screen) {
    is Screen.Blog -> screen.feedId == feedId
    is Screen.Filters -> screen.feedId == feedId
    is Screen.Reader -> rex.repo.post(screen.entryId)?.feedId == feedId
    else -> false
}

private fun titleFor(screen: Screen, rex: RexApp): String = when (screen) {
    Screen.Home, Screen.Digest -> APP_NAME
    Screen.Settings -> "Settings"
    Screen.Levels -> "Levels"
    Screen.CrashReports -> "Crash reports"
    Screen.About -> "About"
    Screen.Help -> "Help"
    Screen.ChangeServer -> "Server"
    is Screen.AddBlog -> "Add a blog"
    is Screen.Blog -> rex.repo.feed(screen.feedId)?.title.orEmpty()
    is Screen.Filters -> if (screen.feedId == null) "Filters"
        else "Filters: ${rex.repo.feed(screen.feedId)?.title.orEmpty()}"
    is Screen.Reader -> rex.repo.post(screen.entryId)?.feedTitle.orEmpty()
    is Screen.Search -> "Search"
    Screen.Everything -> "Everything"
}
