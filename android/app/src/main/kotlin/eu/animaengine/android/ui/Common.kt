package eu.animaengine.android.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.animaengine.android.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

/** An icon from the app's drawables, with what it does for screen readers. */
@Composable
fun AppIcon(@DrawableRes id: Int, description: String?, modifier: Modifier = Modifier) {
    Icon(painterResource(id), contentDescription = description, modifier = modifier)
}

/** A top bar with a back arrow. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    TopAppBar(
        title = { Text(title, maxLines = 1) },
        navigationIcon = {
            IconButton(onClick = onBack) {
                AppIcon(R.drawable.ic_arrow_back, stringResource(R.string.action_back))
            }
        },
        actions = { actions() },
    )
}

/** A titled part of a list of settings, a line above it. */
@Composable
fun Section(title: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

/** Show each message of [messages] in [host]: what the engine refused, and why. */
/** A line explaining what is above it, quieter than it. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Where [ShowMessages] shows its messages: above the keyboard when it is up. */
@Composable
fun MessageHost(host: SnackbarHostState) {
    SnackbarHost(host, Modifier.imePadding())
}

@Composable
fun ShowMessages(messages: Flow<String>, host: SnackbarHostState) {
    LaunchedEffect(messages, host) {
        messages.collect { host.showSnackbar(it) }
    }
}

/** Open each share sheet [intents] brings, or say that no app can take the file. */
@Composable
fun ShareSheets(intents: Flow<Intent>, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val none = stringResource(R.string.share_no_app)
    LaunchedEffect(intents) {
        intents.collect { intent ->
            try {
                context.startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                snackbar.showSnackbar(none)
            }
        }
    }
}

/**
 * The picture at [path] — a thumbnail the engine made — scaled down to
 * about [maxSide] pixels, or an empty tile while it loads or if it cannot.
 * A new [version] reads a file written over again.
 */
@Composable
fun FileImage(
    path: String?,
    description: String?,
    modifier: Modifier = Modifier,
    maxSide: Int = 256,
    version: Any? = null,
    scale: ContentScale = ContentScale.Fit,
) {
    val image by produceState<ImageBitmap?>(null, path, version) {
        value = path?.let { withContext(Dispatchers.IO) { decode(it, maxSide) } }
    }
    val current = image
    if (current != null) {
        Image(
            bitmap = current,
            contentDescription = description,
            contentScale = scale,
            modifier = modifier,
        )
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}

private fun decode(path: String, maxSide: Int): ImageBitmap? {
    val file = File(path)
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxSide && bounds.outHeight / (sample * 2) >= maxSide) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(path, options)?.asImageBitmap()
}
