package com.kt.caesuravo.feature.library

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kt.caesuravo.core.database.model.*
import com.kt.caesuravo.core.designsystem.theme.LocalFloatingNavigationInset
import com.kt.caesuravo.core.designsystem.tokens.Paddings
import com.kt.caesuravo.core.designsystem.tokens.Spacing
import com.kt.caesuravo.core.resources.R

internal fun newlyAddedBooks(books: List<Book>, recent: List<Book>, threshold: Float): List<Book> {
    val displayed = recent.mapTo(mutableSetOf()) { it.id }
    return books.asSequence()
        .filter { it.id !in displayed && it.hasLocalReadableSource() && it.isActiveForReading() && !it.isFinishedNow(threshold) }
        .sortedWith(compareByDescending<Book> { it.createdAt }.thenByDescending { it.id })
        .take(3).toList()
}

/** The same open-book action as the full desk. Starting audio remains an explicit choice. */
@Composable
internal fun ListeningDesk(
    state: DeskState, recent: List<Book>, onRead: (Long) -> Unit,
    onLibrary: () -> Unit, onCatalogs: () -> Unit, onSearch: () -> Unit, onSettings: () -> Unit,
    onRetry: () -> Unit, activeTimer: @Composable () -> Unit,
) {
    val added = remember(state.all, recent, state.threshold) { newlyAddedBooks(state.all, recent, state.threshold) }
    val target = Modifier.fillMaxWidth().heightIn(min = 64.dp)
    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(
                start = Paddings.screenHorizontal, end = Paddings.screenHorizontal, top = Spacing.sm,
                bottom = Spacing.xl + LocalFloatingNavigationInset.current,
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            item { DeskHeading(stringResource(R.string.listening_desk)) }
            if (state.loading) item { Text(stringResource(R.string.desk_loading)) }
            if (state.failed) item {
                Text(stringResource(R.string.desk_load_failed))
                OutlinedButton(onClick = onRetry, modifier = target) { Text(stringResource(R.string.desk_retry)) }
            }
            recent.firstOrNull()?.let { book ->
                item(key = "resume") {
                    Button(onClick = { onRead(book.id) }, modifier = target) {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.desk_last_listened))
                            Text(book.title, style = MaterialTheme.typography.titleLarge)
                            book.author?.takeIf { it.isNotBlank() }?.let { Text(it) }
                        }
                    }
                }
            }
            item { activeTimer() }
            item { FilledTonalButton(onClick = onLibrary, modifier = target) { Text(stringResource(R.string.listen_browse)) } }
            item { OutlinedButton(onClick = onCatalogs, modifier = target) { Text(stringResource(R.string.opds_title)) } }
            item { OutlinedButton(onClick = onSearch, modifier = target) { Text(stringResource(R.string.desk_search_books)) } }
            item { OutlinedButton(onClick = onSettings, modifier = target) { Text(stringResource(R.string.desk_settings)) } }
            if (recent.size > 1) {
                item { DeskHeading(stringResource(R.string.listen_recent)) }
                items(recent.drop(1), key = { it.id }) { book -> OpenBookButton(book, onRead, target) }
            }
            if (added.isNotEmpty()) {
                item { DeskHeading(stringResource(R.string.listen_added)) }
                items(added, key = { it.id }) { book -> OpenBookButton(book, onRead, target) }
            }
        }
    }
}

@Composable
private fun DeskHeading(label: String) {
    Text(label, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
}

@Composable
private fun OpenBookButton(book: Book, onRead: (Long) -> Unit, modifier: Modifier) {
    FilledTonalButton(onClick = { onRead(book.id) }, modifier = modifier) {
        Column(Modifier.fillMaxWidth()) {
            Text(book.title, style = MaterialTheme.typography.titleMedium)
            book.author?.takeIf { it.isNotBlank() }?.let { Text(it) }
        }
    }
}
