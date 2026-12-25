package xyz.dnadve.openlauncher.ui

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.engine.EngineRuntime
import xyz.dnadve.openlauncher.runtime.RuntimeManifest
import xyz.dnadve.openlauncher.ui.theme.Palette

/**
 * Mono, the optional extra that runs .NET Framework games. Shown once the runtime is in, since
 * Mono is unpacked inside it. A game that needs it says so in its own dialog.
 */
@SuppressLint("UsableSpace")
@Composable
private fun MonoCard(app: LauncherApp, free: Long) {
  val install by app.runtime.monoState.collectAsStateWithLifecycle(null)
  val running = install?.running == true
  val installed by produceState<Boolean?>(null, running) { value = withContext(Dispatchers.IO) { EngineRuntime.isMonoInstalled(app) } }
  Card(title = "Mono, for .NET games") {
    Muted(
      "Games written for Microsoft's .NET Framework, which includes XNA and FNA games and many small indie titles, run on Mono. " +
        "It is optional: ${formatSize(RuntimeManifest.mono.size)} to download from WineHQ, about 225 MB on the device. A game that needs it says so when you open it in the Library."
    )
    when {
      installed == true -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Wine Mono 10.4.1")
        Tag("ready", color = Palette.OkText, line = Palette.Ok.copy(alpha = 0.5f))
      }
      running -> {
        Text(install?.step ?: "Starting", style = MaterialTheme.typography.bodySmall)
        val bar = Modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraSmall)
        val fraction = install?.fraction
        if (fraction != null) {
          LinearProgressIndicator(progress = { fraction }, modifier = bar, color = Palette.Accent, trackColor = Palette.Bg3, drawStopIndicator = {})
        } else {
          LinearProgressIndicator(modifier = bar, color = Palette.Accent, trackColor = Palette.Bg3)
        }
        OutlinedButton(onClick = app.runtime::cancelMono, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Cancel") }
      }
      else -> {
        install?.error?.let { Text("Failed: $it", color = Palette.DangerText, style = MaterialTheme.typography.bodySmall) }
        if (free < RuntimeManifest.MONO_SPACE_NEEDED) {
          Notice("This needs about ${formatSize(RuntimeManifest.MONO_SPACE_NEEDED)} free; the device has ${formatSize(free)}.", warn = true)
        }
        OutlinedButton(onClick = app.runtime::startMono, enabled = installed == false, modifier = Modifier.focusRing(MaterialTheme.shapes.small)) {
          Text(if (install?.error != null) "Try again" else "Install Mono")
        }
      }
    }
  }
}

/**
 * The Proton page. On the desktop it lists Proton builds to download; here there is one runtime to
 * install, made of the Proton build and the Linux root filesystem it runs inside.
 */
// The free-space figure is only for a warning before a large download, so the simple one will do.
@SuppressLint("UsableSpace")
@Composable
fun ProtonScreen(openMenu: (() -> Unit)?) {
  val app = LocalContext.current.applicationContext as LauncherApp
  val install by app.runtime.state.collectAsStateWithLifecycle(null)
  val running = install?.running == true
  // Looked at again whenever an install starts or stops. Null while the folders are being checked.
  val installed by produceState<Boolean?>(null, running) { value = withContext(Dispatchers.IO) { EngineRuntime.isInstalled(app) } }
  val free by produceState(Long.MAX_VALUE, running) { value = withContext(Dispatchers.IO) { app.filesDir.usableSpace } }

  Page(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    PageHead("Proton") { MenuButton(openMenu) }

    Card(title = "Installed") {
      when (installed) {
        null -> Muted("Checking…")
        true -> {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Proton 11.0-3 (ARM64EC)")
            Tag("ready", color = Palette.OkText, line = Palette.Ok.copy(alpha = 0.5f))
          }
          Muted("Valve's Proton built for 64-bit ARM, with FEX translating the game's x86 code. No Steam client is involved.", small = true)
        }
        false -> Muted("No Proton builds found. Download one below.")
      }
    }

    if (installed != true) {
      Card(title = "Download") {
        Muted(
          "Games run through Proton built for 64-bit ARM, inside a small Linux system that holds the libraries it needs. " +
            "Both are downloaded once: ${formatSize(RuntimeManifest.downloadSize)} to download, about 1.7 GB on the device afterwards."
        )
        val state = install
        if (running) {
          Text(state?.step ?: "Starting", style = MaterialTheme.typography.bodySmall)
          val bar = Modifier.fillMaxWidth().height(6.dp).clip(MaterialTheme.shapes.extraSmall)
          val fraction = state?.fraction
          if (fraction != null) {
            LinearProgressIndicator(progress = { fraction }, modifier = bar, color = Palette.Accent, trackColor = Palette.Bg3, drawStopIndicator = {})
          } else {
            LinearProgressIndicator(modifier = bar, color = Palette.Accent, trackColor = Palette.Bg3)
          }
          OutlinedButton(onClick = app.runtime::cancel, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Cancel") }
        } else {
          state?.error?.let { Text("Failed: $it", color = Palette.DangerText, style = MaterialTheme.typography.bodySmall) }
          if (free < RuntimeManifest.SPACE_NEEDED) {
            Notice("This needs about ${formatSize(RuntimeManifest.SPACE_NEEDED)} free while it installs; the device has ${formatSize(free)}.", warn = true)
          }
          Button(onClick = app.runtime::start, enabled = installed == false, modifier = Modifier.focusRing(MaterialTheme.shapes.small)) {
            Text(if (state?.error != null) "Try again" else "Download and install")
          }
        }
      }
    }

    if (installed == true) MonoCard(app, free)
  }
}
