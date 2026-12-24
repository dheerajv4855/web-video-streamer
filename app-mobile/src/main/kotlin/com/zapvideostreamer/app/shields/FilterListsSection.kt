package com.zapvideostreamer.app.shields

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.zapvideostreamer.app.R
import com.zapvideostreamer.app.ui.components.ToggleRow
import com.zapvideostreamer.core.adblock.filters.FilterListManagerState
import com.zapvideostreamer.core.adblock.filters.FilterListSource
import com.zapvideostreamer.core.adblock.filters.FilterListStatus

@Suppress("FunctionNaming")
@Composable
fun FilterListsSection(
    state: FilterListManagerState,
    onToggle: (String, Boolean) -> Unit,
    onUpdate: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.filter_lists_section),
                style = MaterialTheme.typography.titleMedium,
            )
            when {
                !state.engineAvailable -> {
                    Text(text = stringResource(R.string.engine_unavailable))
                }
                state.engineLoaded -> {
                    Text(text = stringResource(R.string.engine_loaded))
                }
                else -> {
                    Text(text = stringResource(R.string.engine_loading))
                }
            }
            if (state.lists.isEmpty()) {
                Text(text = stringResource(R.string.filter_lists_loading))
            } else {
                state.lists.forEach { status ->
                    FilterListRow(status = status, onToggle = onToggle)
                }
            }
            if (state.isUpdating) {
                Text(text = stringResource(R.string.filter_lists_updating))
            }
            state.error?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onUpdate,
                enabled = !state.isUpdating,
            ) {
                Text(text = stringResource(R.string.filter_lists_update))
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun FilterListRow(
    status: FilterListStatus,
    onToggle: (String, Boolean) -> Unit,
) {
    val sourceLabel =
        when (status.source) {
            FilterListSource.BUNDLED -> stringResource(R.string.filter_list_status_bundled)
            FilterListSource.CACHE -> stringResource(R.string.filter_list_status_cached)
            FilterListSource.MISSING -> stringResource(R.string.filter_list_status_missing)
        }
    val subtitle =
        pluralStringResource(
            R.plurals.filter_list_status,
            status.ruleCount,
            sourceLabel,
            status.ruleCount,
        )
    ToggleRow(
        title = status.descriptor.title,
        subtitle = status.lastError?.let { "$subtitle • $it" } ?: subtitle,
        checked = status.enabled,
        onCheckedChange = { enabled -> onToggle(status.descriptor.id, enabled) },
    )
}
