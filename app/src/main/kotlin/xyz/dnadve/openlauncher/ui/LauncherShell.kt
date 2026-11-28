package xyz.dnadve.openlauncher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import xyz.dnadve.openlauncher.LauncherApp
import xyz.dnadve.openlauncher.browser.BrowserState
import xyz.dnadve.openlauncher.download.DownloadItem
import xyz.dnadve.openlauncher.ui.theme.Palette

/** The pages, in the desktop sidebar's order; About sits at the foot as it does there. */
enum class Section(val label: String, val icon: ImageVector) {
  LIBRARY("Library", Icons.Default.Home),
  BROWSER("Browser", Icons.Default.Search),
  DOWNLOADS("Downloads", Icons.Default.KeyboardArrowDown),
  DEVICES("Devices", Icons.Default.Share),
  PROTON("Proton", Icons.Default.Build),
  SETTINGS("Settings", Icons.Default.Settings),
  ABOUT("About", Icons.Default.Info),
}

/** Below this width the sidebar becomes a drawer. Handhelds in landscape are always above it. */
private val SIDEBAR_BREAKPOINT = 720.dp

/**
 * The desktop layout: a 200dp sidebar on the left with the brand and the pages, the current page
 * filling the rest. On a narrow screen the same sidebar slides in from the edge instead.
 */
@Composable
fun LauncherShell() {
  val app = LocalContext.current.applicationContext as LauncherApp
  var sectionIndex by rememberSaveable { mutableIntStateOf(0) }
  val section = Section.entries[sectionIndex]
  val snackbar = remember { SnackbarHostState() }
  val downloads by app.downloads.items.collectAsStateWithLifecycle(emptyList())
  val activeDownloads = downloads.count { it.status == DownloadItem.Status.RUNNING || it.status == DownloadItem.Status.QUEUED }

  // Leaving the Browser discards the engine view, so remember the address to return to.
  var lastUrl by rememberSaveable { mutableStateOf(BrowserState.HOME_URL) }
  val browser = remember { BrowserState(lastUrl) }
  LaunchedEffect(browser.url) { lastUrl = browser.url }
  BackHandler(enabled = section == Section.BROWSER && browser.canGoBack) { browser.controls?.back() }

  BoxWithConstraints(Modifier.fillMaxSize()) {
    val wide = maxWidth >= SIDEBAR_BREAKPOINT
    val content: @Composable (Modifier, (() -> Unit)?) -> Unit = { modifier, openMenu ->
      Box(modifier) {
        when (section) {
          Section.LIBRARY -> LibraryScreen(snackbar, openMenu)
          Section.BROWSER -> BrowserScreen(browser, snackbar, openMenu)
          Section.DOWNLOADS -> DownloadsScreen(snackbar, openMenu)
          Section.DEVICES -> DevicesScreen(openMenu)
          Section.PROTON -> ProtonScreen(openMenu)
          Section.SETTINGS -> SettingsScreen(openMenu)
          Section.ABOUT -> AboutScreen(openMenu)
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
      }
    }

    if (wide) {
      Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Sidebar(section, activeDownloads, onSelect = { sectionIndex = it.ordinal }, modifier = Modifier.fillMaxHeight())
        content(Modifier.fillMaxSize(), null)
      }
    } else {
      val drawer = rememberDrawerState(DrawerValue.Closed)
      val scope = rememberCoroutineScope()
      ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
          ModalDrawerSheet(drawerContainerColor = Palette.Bg2, drawerContentColor = Palette.Text) {
            Sidebar(
              section,
              activeDownloads,
              onSelect = {
                sectionIndex = it.ordinal
                scope.launch { drawer.close() }
              },
              modifier = Modifier.fillMaxHeight().statusBarsPadding(),
            )
          }
        },
      ) {
        content(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { scope.launch { drawer.open() } }
      }
    }
  }
}

/** The desktop `.sidebar`: brand in accent, one row per page, About and the version at the foot. */
@Composable
private fun Sidebar(current: Section, activeDownloads: Int, onSelect: (Section) -> Unit, modifier: Modifier = Modifier) {
  Column(
    modifier.width(200.dp).background(Palette.Bg2)
      .drawBehind { drawLine(Palette.Line, Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx()) }
      .padding(horizontal = 10.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      "Open Launcher",
      color = Palette.Accent,
      style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = androidx.compose.ui.unit.TextUnit.Unspecified),
      modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 16.dp),
    )
    for (section in Section.entries.filter { it != Section.ABOUT }) {
      NavItem(section, section == current, badge = if (section == Section.DOWNLOADS && activeDownloads > 0) activeDownloads.toString() else null) { onSelect(section) }
    }
    Spacer(Modifier.weight(1f))
    NavItem(Section.ABOUT, current == Section.ABOUT) { onSelect(Section.ABOUT) }
    Muted("Android edition", Modifier.padding(start = 10.dp, top = 6.dp), small = true)
  }
}

/** One `.nav-item`: transparent until active, then `bg-3` with a `line` border. Focusable for controllers. */
@Composable
private fun NavItem(section: Section, active: Boolean, badge: String? = null, onClick: () -> Unit) {
  val shape = MaterialTheme.shapes.small
  Row(
    Modifier.fillMaxWidth().clip(shape)
      .background(if (active) Palette.Bg3 else Color.Transparent)
      .then(if (active) Modifier.drawBehind { drawRoundRect(Palette.Line, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())) } else Modifier)
      .focusRing(shape)
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 9.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(section.icon, contentDescription = null, Modifier.size(18.dp), tint = Palette.Text.copy(alpha = 0.85f))
    Text(section.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
    if (badge != null) {
      Text(
        badge,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier = Modifier.clip(MaterialTheme.shapes.extraLarge).background(Palette.Accent2).padding(horizontal = 7.dp),
      )
    }
  }
}

/** On narrow screens each page head starts with the menu button that opens the sidebar. */
@Composable
fun MenuButton(openMenu: (() -> Unit)?) {
  if (openMenu != null) {
    IconButton(onClick = openMenu, Modifier.focusRing(MaterialTheme.shapes.small)) { Icon(Icons.Default.Menu, contentDescription = "Open the menu") }
  }
}
