package eu.animaengine.android.ui

import android.app.Application
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import eu.animaengine.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One piece of the licences file: the names a licence text comes with, or
 * a paragraph of it.
 */
data class LicenceBlock(val names: Boolean, val text: String)

/** The app's licence and its components' (`scripts/android-third-party-licenses.py`). */
class LicencesViewModel(app: Application) : AndroidViewModel(app) {
    var blocks by mutableStateOf<List<LicenceBlock>?>(null)
        private set

    init {
        viewModelScope.launch {
            blocks = withContext(Dispatchers.IO) {
                app.assets.open(FILE).bufferedReader().use { parse(it.readText()) }
            }
        }
    }

    private companion object {
        const val FILE = "THIRD-PARTY-LICENSES.txt"
    }
}

/**
 * The file's paragraphs. Its lines are wrapped for a terminal; a paragraph
 * is joined back up for the screen's width, but the names heading each
 * licence (between two rules) stay one to a line.
 */
private fun parse(text: String): List<LicenceBlock> =
    text.split(Regex("\n{2,}")).mapNotNull { chunk ->
        val lines = chunk.lines().filter { line -> line.isNotBlank() && !line.all { it == '=' } }
        when {
            lines.isEmpty() -> null
            lines.first().startsWith("---") ->
                LicenceBlock(names = true, text = lines.filterNot { it.startsWith("---") }.joinToString("\n"))
            else -> LicenceBlock(names = false, text = lines.joinToString(" ") { it.trim() })
        }
    }

@Composable
fun LicencesScreen(viewModel: LicencesViewModel, onBack: () -> Unit) {
    Scaffold(topBar = { BackTopBar(stringResource(R.string.licences_title), onBack) }) { padding ->
        val blocks = viewModel.blocks ?: return@Scaffold
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            items(blocks) { block ->
                if (block.names) {
                    HorizontalDivider(Modifier.padding(top = 16.dp))
                    Text(
                        block.text,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(vertical = 8.dp).semantics { heading() },
                    )
                } else {
                    Text(
                        block.text,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
            }
        }
    }
}
