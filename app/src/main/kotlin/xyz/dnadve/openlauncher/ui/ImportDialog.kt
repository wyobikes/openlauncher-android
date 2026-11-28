package xyz.dnadve.openlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.dnadve.openlauncher.library.ExeCandidate
import xyz.dnadve.openlauncher.library.ExeScanner
import xyz.dnadve.openlauncher.ui.theme.Palette
import java.io.File

/**
 * The desktop's "Add to library" dialog: a name, and the game's executable chosen from the `.exe`
 * files found in [folder], likeliest first. [onAdd] is given the name and the executable's path
 * relative to the folder (empty when the folder has none).
 */
@Composable
fun ImportDialog(folder: File, onDismiss: () -> Unit, onAdd: (title: String, exe: String) -> Unit) {
  var name by remember(folder) { mutableStateOf(folder.name) }
  // Null while the folder is being read.
  val candidates by produceState<List<ExeCandidate>?>(null, folder) { value = withContext(Dispatchers.IO) { ExeScanner.find(folder) } }
  var picked by remember(folder) { mutableStateOf<String?>(null) }
  val found = candidates
  val exe = picked ?: found?.firstOrNull()?.path
  val selected = found?.firstOrNull { it.path == exe }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add to library") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
        Text("Game executable", style = MaterialTheme.typography.labelLarge)
        when {
          found == null -> Muted("Scanning for .exe files…")
          found.isEmpty() -> Muted("No .exe files found. The game can be added anyway and its executable chosen later.", small = true)
          else -> ExeList(found, exe) { picked = it }
        }
        if (selected?.installer == true) {
          Notice("This looks like an installer. Running it needs the game runtime, which this edition does not have yet.")
        }
        Muted("Folder: ${folder.path}", small = true)
      }
    },
    confirmButton = {
      TextButton(
        onClick = { onAdd(name.trim(), exe.orEmpty()) },
        enabled = name.isNotBlank() && found != null,
        modifier = Modifier.focusRing(MaterialTheme.shapes.small),
      ) {
        Text("Add game")
      }
    },
    dismissButton = { TextButton(onClick = onDismiss, Modifier.focusRing(MaterialTheme.shapes.small)) { Text("Cancel") } },
  )
}

/** The executables as a short scrolling list; the chosen one carries the accent border. */
@Composable
private fun ExeList(candidates: List<ExeCandidate>, chosen: String?, onChoose: (String) -> Unit) {
  val shape = MaterialTheme.shapes.small
  LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    items(candidates, key = { it.path }) { candidate ->
      val isChosen = candidate.path == chosen
      Row(
        Modifier.fillMaxWidth().clip(shape).background(Palette.Bg3).border(1.dp, if (isChosen) Palette.Accent else Palette.Line, shape).focusRing(shape)
          .selectable(selected = isChosen, role = Role.RadioButton, onClick = { onChoose(candidate.path) })
          .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(Modifier.weight(1f)) {
          // The file name is what tells two paths apart, so keep the end of a long one.
          Text(candidate.path, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.StartEllipsis)
          Muted(formatSize(candidate.size), small = true)
        }
        if (candidate.installer) Tag("installer")
      }
    }
  }
}
