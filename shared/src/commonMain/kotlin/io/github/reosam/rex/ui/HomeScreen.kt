package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import io.github.reosam.rex.RexApp

/** Home. Filled in by step 4. */
@Composable
fun HomeScreen(
    rex: RexApp,
    postsPerBlog: Int,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenPost: (Long) -> Unit,
    onOpenBlog: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize())
}
