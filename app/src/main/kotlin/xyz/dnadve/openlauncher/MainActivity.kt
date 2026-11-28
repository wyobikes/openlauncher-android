package xyz.dnadve.openlauncher

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import xyz.dnadve.openlauncher.ui.LauncherShell
import xyz.dnadve.openlauncher.ui.theme.LauncherTheme
import xyz.dnadve.openlauncher.ui.validDownloadUrl

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    // The app is always dark, so the system bar icons are always light.
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
    )
    // Only handle a share on first launch, not again when the screen rotates.
    if (savedInstanceState == null) handleShare(intent)
    setContent {
      LauncherTheme {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { LauncherShell() }
        sharedLink?.let { link ->
          AlertDialog(
            onDismissRequest = { sharedLink = null },
            title = { Text("Download this link?") },
            text = { Text(link, maxLines = 6, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
              TextButton(
                onClick = {
                  download(link)
                  sharedLink = null
                }
              ) {
                Text("Download")
              }
            },
            dismissButton = { TextButton(onClick = { sharedLink = null }) { Text("Cancel") } },
          )
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    handleShare(intent)
  }

  /** A link shared from another app, waiting for the user to approve the download. */
  private var sharedLink by mutableStateOf<String?>(null)

  private fun handleShare(intent: Intent?) {
    if (intent?.action != Intent.ACTION_SEND) return
    val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
    // Shared text is often "Page title https://link"; take the link.
    val url = text.split(Regex("\\s+")).firstNotNullOfOrNull(::validDownloadUrl)
    if (url == null) {
      Toast.makeText(this, "No link found in the shared text", Toast.LENGTH_LONG).show()
      return
    }
    // Another app chose this link, so it is shown for approval instead of being fetched at once.
    sharedLink = url
  }

  private fun download(url: String) {
    val app = application as LauncherApp
    app.downloads.enqueue(title = url.substringAfterLast('/').substringBefore('?').ifEmpty { url }, url = url)
    Toast.makeText(this, "Added to downloads", Toast.LENGTH_SHORT).show()
  }
}
