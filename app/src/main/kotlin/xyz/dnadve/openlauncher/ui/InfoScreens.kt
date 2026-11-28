package xyz.dnadve.openlauncher.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.diagnostics.DiagnosticLog
import xyz.dnadve.openlauncher.ui.theme.CodeStyle
import xyz.dnadve.openlauncher.ui.theme.Palette

/*
 * The pages whose desktop features are not on Android yet. Each keeps the desktop's title and
 * section headings, and says plainly what is and is not here, so the layout is in place when
 * the features arrive.
 */

@Composable
fun DevicesScreen(openMenu: (() -> Unit)?) {
  Page(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    PageHead("Devices") { MenuButton(openMenu) }
    Card {
      Text("Sync is off.")
      Muted(
        "Pairing with your other machines over Syncthing, copying games between them and keeping saves in sync are " +
          "coming to the Android edition. The desktop editions have them today."
      )
    }
  }
}

@Composable
fun ProtonScreen(openMenu: (() -> Unit)?) {
  Page(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    PageHead("Proton") { MenuButton(openMenu) }
    Card(title = "Installed") { Muted("No Proton builds found. Download one below.") }
    Card(title = "Download") {
      Muted(
        "On Android, games run through Proton built for 64-bit ARM, with FEX translating the game's x86 code. " +
          "This page will list those builds and fetch them from their GitHub releases, the way the desktop edition fetches GE-Proton."
      )
      Notice("The game runtime is not part of this build yet. Downloads and the browser work; launching games does not.", warn = true)
    }
  }
}

@Composable
fun SettingsScreen(openMenu: (() -> Unit)?) {
  val app = LocalContext.current.applicationContext as LauncherApp
  var showLog by rememberSaveable { mutableStateOf(false) }
  Page(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    PageHead("Settings") { MenuButton(openMenu) }
    Card(title = "Library") {
      Muted("Games are extracted into and launched from this folder.")
      Code(app.gamesDir.path)
    }
    Card(title = "Downloads") {
      Muted("Finished downloads wait here until they are extracted and added to the library.")
      Code(app.downloadsDir.path)
    }
    Card(title = "Browser") {
      Muted("The built-in browser blocks ads with Brave's engine and the uBlock Origin filter lists, refuses pop-ups, and hands downloads to the downloader with the page's cookies and referrer.")
    }
    Card(title = "Where things are") {
      PathRow("App data", app.dataRoot.path)
      PathRow("Library list", app.filesDir.resolve("library.json").path)
      PathRow("Browser profile", app.filesDir.resolve("adblock").path)
      PathRow("Diagnostic log", app.filesDir.resolve("diagnostics.log").path)
    }
    Card(title = "Diagnostic log") {
      Muted("A short record of downloads and errors, kept on this device. It holds file names and site names, never cookies or sign-ins.")
      OutlinedButton(onClick = { showLog = true }, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("View log") }
    }
  }
  if (showLog) DiagnosticLogDialog(onDismiss = { showLog = false })
}

@Composable
private fun PathRow(label: String, path: String) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    Text(path, style = CodeStyle, color = Palette.Muted)
  }
}

@Composable
fun AboutScreen(openMenu: (() -> Unit)?) {
  val context = LocalContext.current
  val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
  Page(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
    PageHead("About") {
      MenuButton(openMenu)
      if (version != null) Muted("Open Launcher $version", small = true)
    }
    Card(title = "About Open Launcher") {
      Text("This is an experimental launcher with a few main goals:")
      Goal("1.", "Provide a simple and easy to use game launcher, without relying on Steam.")
      Goal("2.", "Provide a fast download tool for games added through the built-in browser, with pause and retry for people on VPNs or weak internet.")
      Goal("3.", "Provide easier navigation and organization for Proton prefix locations and save files.")
      Goal("4.", "Provide a self-hosted option to move and copy games between local devices, and a built-in cross-save sync for those devices.")
      Goal(
        "5.",
        "This project is in no way affiliated with Valve or Steam. It has been created as a free and open source option for people to use. " +
          "Any download tools are built in for convenience and should be used only for legitimate copies of games that you have legally acquired.",
      )
    }
    Card(title = "License") {
      Text(
        "Open Launcher is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License " +
          "as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version."
      )
      Muted(
        "This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of " +
          "MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details. A copy of the license is included with the app.",
        small = true,
      )
    }
    Card(title = "Third-party software") {
      Muted("Brave's adblock-rust engine (MPL 2.0) and the EasyList, EasyPrivacy and uBlock Origin filter lists (GPL 3.0 / CC BY-SA 3.0), downloaded at run time.")
      Muted("libarchive (BSD 2-clause), built from source, to read game archives.")
      Muted("Noto Sans and Noto Sans Mono, the same faces the desktop launcher uses.")
      Muted("AndroidX, Jetpack Compose, OkHttp and kotlinx.serialization (Apache 2.0).")
    }
  }
}

@Composable
private fun Goal(number: String, text: String) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(number, color = Palette.Muted)
    Text(text, Modifier.fillMaxWidth())
  }
}

/** Shows the diagnostic log, with a copy button so it can be pasted into a bug report. */
@Composable
fun DiagnosticLogDialog(onDismiss: () -> Unit) {
  val context = LocalContext.current
  var text by remember { mutableStateOf(DiagnosticLog.text()) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Diagnostic log") },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        Text(text.ifEmpty { "Nothing has been recorded yet." }, style = CodeStyle, color = Palette.ConsoleText)
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
          clipboard.setPrimaryClip(ClipData.newPlainText("Open Launcher log", text))
        }
      ) {
        Text("Copy")
      }
    },
    dismissButton = {
      Row {
        TextButton(
          onClick = {
            DiagnosticLog.clear()
            text = ""
          }
        ) {
          Text("Clear")
        }
        TextButton(onClick = onDismiss) { Text("Close") }
      }
    },
  )
}
