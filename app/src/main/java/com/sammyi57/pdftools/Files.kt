package com.sammyi57.pdftools

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Filter {
  All, Pdf, Zip, Recent;

  val label get() = when (this) { All -> str(R.string.files_filter_all); Pdf -> "PDF"; Zip -> "ZIP"; Recent -> str(R.string.files_filter_recent) }
}

private enum class DriveFilter {
  All, Recent, OnPhone, DriveOnly;

  val label get() = str(when (this) { All -> R.string.files_filter_all; Recent -> R.string.files_filter_recent; OnPhone -> R.string.files_filter_on_phone; DriveOnly -> R.string.files_filter_drive_only })
}

/** Saved: what the app made. Phone: every PDF on the device. Drive: the synced Google Drive folder. */
private enum class Place { Saved, Phone, Drive }

private sealed interface Menu {
  data class OfFile(val f: Saved) : Menu
  data class OfFolder(val f: Folder, val count: Int) : Menu
}

@Composable
fun FilesTab() {
  val nav = LocalNav.current
  val scope = rememberCoroutineScope()
  var folderPath by rememberSaveable { mutableStateOf<String?>(null) }
  var driveFolder by rememberSaveable { mutableStateOf<String?>(null) }
  var place by rememberSaveable { mutableStateOf(Place.Saved) }
  val onDrive = place == Place.Drive
  var filter by rememberSaveable { mutableStateOf(Filter.All) }
  var query by rememberSaveable { mutableStateOf("") }

  val version = Store.version
  val folders = remember(version) { listFolders().map { it to listFiles(it.path).size } }
  val folder = folders.firstOrNull { it.first.path == folderPath }?.first
  val files = remember(version, folderPath) { listFiles(folderPath) }
  val all = remember(version) { listAllFiles() }
  val scans = remember(version) { listDocs().mapNotNull { d -> d.pdf?.let { it.name to d.id } }.toMap() }

  // Opening Files also pulls in changes made in Drive.
  LaunchedEffect(Unit) { if (Backup.state.enabled) Backup.syncNow() }

  val folderName = if (onDrive) driveFolder else if (place == Place.Phone) null else folder?.name
  val goBack = { folderPath = null; driveFolder = null; query = ""; filter = Filter.All }
  BackHandler(folderName != null) { goBack() }

  var prompt by remember { mutableStateOf<PromptSpec?>(null) }
  var confirm by remember { mutableStateOf<ConfirmSpec?>(null) }
  var menu by remember { mutableStateOf<Menu?>(null) }
  var moving by remember { mutableStateOf<Saved?>(null) }
  var deleteChoice by remember { mutableStateOf<DeleteChoice?>(null) }
  var exporting by remember { mutableStateOf<Pair<Saved, Boolean>?>(null) }

  val needle = query.trim().lowercase()
  val filtered = files.filter {
    when (filter) {
      Filter.Pdf -> it.name.lowercase().endsWith(".pdf")
      Filter.Zip -> it.name.lowercase().endsWith(".zip")
      Filter.Recent -> System.currentTimeMillis() - it.modified < 7 * 86_400_000L
      Filter.All -> true
    } && (needle.isEmpty() || it.name.lowercase().contains(needle))
  }
  val filteredBytes = filtered.sumOf { it.size }
  val subtitle = when {
    needle.isNotEmpty() || filter != Filter.All -> if (filtered.isNotEmpty()) stringResource(R.string.files_sub_count_size, pluralStringResource(R.plurals.files_n_files, filtered.size, filtered.size), fmtSize(filteredBytes)) else stringResource(R.string.files_sub_none_match)
    folder != null -> if (files.isNotEmpty()) stringResource(R.string.files_sub_count_size, pluralStringResource(R.plurals.files_n_files, files.size, files.size), fmtSize(filteredBytes)) else stringResource(R.string.files_sub_empty_folder)
    all.isNotEmpty() && folders.isNotEmpty() -> stringResource(R.string.files_sub_across, pluralStringResource(R.plurals.files_n_files, all.size, all.size), pluralStringResource(R.plurals.files_n_folders, folders.size, folders.size), fmtSize(all.sumOf { it.size }))
    all.isNotEmpty() -> stringResource(R.string.files_sub_on_phone, pluralStringResource(R.plurals.files_n_files, all.size, all.size), fmtSize(all.sumOf { it.size }))
    folders.isNotEmpty() -> pluralStringResource(R.plurals.files_n_folders, folders.size, folders.size)
    else -> null
  }

  val newFolder = { prompt = PromptSpec(str(R.string.files_new_folder_title), str(R.string.files_new_folder_msg), str(R.string.files_folder_name), "", str(R.string.files_create)) { createFolder(it) } }
  val deleteFile = { f: Saved ->
    if (Backup.hasDriveCopies(listOf(f.path))) deleteChoice = DeleteChoice(str(R.string.files_delete_file_q), "\"${f.name}\"", listOf(f.path)) { removeFile(f.path) }
    else confirm = ConfirmSpec(str(R.string.files_delete_file_q), str(R.string.files_delete_file_msg, f.name)) { removeFile(f.path) }
  }
  val deleteFolder = { f: Folder, count: Int ->
    val paths = listFiles(f.path).map { it.path }
    // Both sides: the whole Drive folder goes to the Trash, Drive-only files too, not just the copies sync linked.
    val both = {
      scope.launch { try { Backup.deleteFolder(f.name) } catch (e: Exception) { Backup.update { it.copy(error = Backup.describe(e)) } } }
      Unit
    }
    if (Backup.hasDriveCopies(paths)) deleteChoice = DeleteChoice(str(R.string.files_delete_folder_q), str(R.string.files_folder_and_files, f.name, plurals(R.plurals.files_n_files, count)), paths, both) { removeFolder(f.path) }
    else confirm = ConfirmSpec(str(R.string.files_delete_folder_q), if (count == 0) str(R.string.files_delete_folder_msg_empty, f.name) else str(R.string.files_delete_folder_msg, f.name, plurals(R.plurals.files_n_files, count))) { removeFolder(f.path) }
  }

  Screen {
    if (folderName != null) {
      Row(Modifier.padding(top = 4.dp).tap(scaleTo = 0.95f, onClick = goBack).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(I.arrowLeft, 20.dp)
        Spacer(Modifier.size(6.dp))
        T(stringResource(R.string.files_all_files), Type.med, c.sub)
      }
      LargeTitle(folderName, if (onDrive) stringResource(R.string.files_in_drive) else subtitle)
    } else {
      LargeTitle(stringResource(R.string.files_title), when (place) { Place.Drive -> stringResource(R.string.files_sub_drive); Place.Phone -> stringResource(R.string.files_sub_phone); Place.Saved -> subtitle })
    }

    // Saved / Phone / Google Drive, only at the top level: inside a folder the subtitle already says which side it is.
    if (folderName == null) {
      Segmented(listOf(Place.Saved to stringResource(R.string.files_place_saved), Place.Phone to stringResource(R.string.files_place_phone), Place.Drive to stringResource(R.string.files_place_drive)), place, icons = listOf(I.folderOutline, I.cellphone, I.googleDrive)) { place = it; query = "" }
      Spacer(Modifier.height(12.dp))
    }
    SearchField(query, { query = it }, if (place == Place.Phone) stringResource(R.string.files_search_phone) else stringResource(R.string.files_search))

    AnimatedContent(place, label = "place", transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) }) { where ->
      Column {
        if (where == Place.Drive) {
          DriveFiles(query, driveFolder) { driveFolder = it; query = "" }
          return@Column
        }
        if (where == Place.Phone) {
          PhoneFiles(query)
          return@Column
        }
        // Folders sit on top as a strip of cards; the filters below only narrow the files.
        val showFolders = folder == null && needle.isEmpty() && (folders.isNotEmpty() || files.isNotEmpty())
        if (showFolders) {
          GroupLabel(if (folders.isEmpty()) stringResource(R.string.files_folders) else stringResource(R.string.files_folders_n, folders.size), first = true)
          Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NewFolderCard(newFolder)
            folders.forEach { (f, n) ->
              FolderCard(f.name, n, onOpen = { folderPath = f.path; query = ""; filter = Filter.All }) { menu = Menu.OfFolder(f, n) }
            }
          }
        }
        when {
          files.isEmpty() && needle.isEmpty() && showFolders -> T(
            stringResource(R.string.files_outside_folder), Type.small, c.sub, Modifier.fillMaxWidth().padding(top = 28.dp), align = TextAlign.Center,
          )
          files.isEmpty() && needle.isEmpty() -> Empty(
            { Illustration(R.drawable.illo_add_files, Modifier.fillMaxWidth(0.56f)) },
            if (folder != null) stringResource(R.string.files_folder_empty) else stringResource(R.string.files_no_files_yet),
            if (folder != null) stringResource(R.string.files_folder_empty_hint) else stringResource(R.string.files_no_files_hint),
          ) {
            if (folder != null) Btn(stringResource(R.string.files_back_to_all), Modifier.fillMaxWidth(), kind = BtnKind.Secondary, onClick = goBack)
            else {
              Btn(stringResource(R.string.files_create_folder), Modifier.fillMaxWidth(), I.folderPlusOutline, onClick = newFolder)
              Btn(stringResource(R.string.files_scan_document), Modifier.fillMaxWidth(), I.cameraOutline, BtnKind.Secondary) { nav.scan() }
              Btn(stringResource(R.string.files_browse_tools), Modifier.fillMaxWidth(), kind = BtnKind.Secondary) { nav.show(Tab.Tools) }
            }
          }
          else -> {
            Row(
              Modifier.padding(top = if (showFolders) 22.dp else 12.dp, bottom = 14.dp).horizontalScroll(rememberScrollState()),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Filter.entries.forEach { f -> Chip(f.label, filter == f) { filter = f } }
            }
            if (filtered.isEmpty()) {
              T(stringResource(R.string.files_no_match, needle.ifEmpty { filter.label }), Type.body, c.sub, Modifier.fillMaxWidth().padding(top = 28.dp), align = TextAlign.Center)
            }
            byDay(filtered) { it.modified }.forEachIndexed { gi, (label, items) ->
              GroupLabel(label, first = gi == 0)
              Group {
                items.forEachIndexed { i, f ->
                  ListRow(
                    stem(f.name), first = i == 0, lead = { DocGlyph(kindOf(f.name)) }, marquee = true,
                    subtitle = "${fmtSize(f.size)} · ${fmtTime(f.modified)}", onClick = { openFile(f.path, f.name) }, onLongClick = { menu = Menu.OfFile(f) },
                  ) {
                    // Only files still waiting to upload get a cloud: "Synced" is the normal state.
                    if (Backup.waiting(f.path, f.name)) Icon(I.cloudUploadOutline, 17.dp, c.accent)
                    IconBtn(I.dotsVertical, color = c.sub, label = stringResource(R.string.files_more)) { menu = Menu.OfFile(f) }
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  menu?.let { m ->
    ModalBottomSheet({ menu = null }, containerColor = c.surface) {
      Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 18.dp).navigationBarsPadding()) {
        val title = when (m) { is Menu.OfFile -> m.f.name; is Menu.OfFolder -> m.f.name }
        T(title, Type.bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 1)
        val pick = { run: () -> Unit -> { menu = null; run() } }
        when (m) {
          is Menu.OfFile -> {
            val f = m.f
            scans[f.name]?.let { id -> MenuRow(I.fileDocumentEditOutline, stringResource(R.string.files_edit_scan), onClick = pick { nav.scan(id) }) }
            MenuRow(I.shareVariantOutline, stringResource(R.string.files_share), onClick = pick { share(f.path, f.name) })
            if (kindOf(f.name) == DocKind.Pdf) {
              MenuRow(I.fileWordOutline, stringResource(R.string.files_save_word), onClick = pick { exporting = f to true })
              MenuRow(I.fileImageOutline, stringResource(R.string.files_save_jpeg), onClick = pick { exporting = f to false })
            }
            MenuRow(I.pencilOutline, stringResource(R.string.files_rename), onClick = pick {
              prompt = PromptSpec(str(R.string.files_rename_file_title), str(R.string.files_rename_quoted, f.name), str(R.string.files_file_name), stem(f.name), str(R.string.files_save)) { relinkPdf(f.path, renameFile(f, it)) }
            })
            MenuRow(I.folderMoveOutline, stringResource(R.string.files_move_to_folder), onClick = pick { moving = f })
            MenuRow(I.deleteOutline, stringResource(R.string.files_delete), color = c.accent, onClick = pick { deleteFile(f) })
          }
          is Menu.OfFolder -> {
            MenuRow(I.pencilOutline, stringResource(R.string.files_rename), onClick = pick {
              prompt = PromptSpec(str(R.string.files_rename_folder_title), str(R.string.files_rename_quoted, m.f.name), str(R.string.files_folder_name), m.f.name, str(R.string.files_save)) { renameFolder(m.f.path, it) }
            })
            MenuRow(I.deleteOutline, stringResource(R.string.files_delete), color = c.accent, onClick = pick { deleteFolder(m.f, m.count) })
          }
        }
      }
    }
  }

  prompt?.let { p -> PromptDialog(p.title, p.initial, p.subtitle, p.placeholder, p.submit, onClose = { prompt = null }, onSubmit = p.run) }
  confirm?.let { cf -> ConfirmDialog(cf.title, cf.message, stringResource(R.string.files_delete), danger = true, onDismiss = { confirm = null }, onConfirm = cf.run) }

  deleteChoice?.let { d ->
    AppDialog({ deleteChoice = null }, d.title, pluralStringResource(R.plurals.files_also_in_drive, d.paths.size, d.what)) {
      Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Btn(stringResource(R.string.files_delete_phone_only), Modifier.fillMaxWidth(), I.cellphoneRemove, BtnKind.Secondary) { Backup.keepInDriveOnly(d.paths); d.remove(); deleteChoice = null }
        Btn(stringResource(R.string.files_delete_phone_and_drive), Modifier.fillMaxWidth(), I.deleteOutline, BtnKind.Danger) { (d.removeBoth ?: d.remove)(); deleteChoice = null }
        T(
          stringResource(R.string.files_delete_explain),
          Type.small, c.sub, align = TextAlign.Center,
        )
      }
    }
  }

  moving?.let { f ->
    AppDialog({ moving = null }, stringResource(R.string.files_move_file), f.name) {
      Column(Modifier.padding(top = 12.dp, bottom = 16.dp)) {
        if (folder != null) {
          MenuRow(I.homeOutline, stringResource(R.string.files_move_root), stringResource(R.string.files_move_out), c.accent, trailing = { Icon(I.chevronRight, 20.dp, c.faint) }) { moveFileToRoot(f.path); moving = null }
        }
        val targets = folders.filter { it.first.path != folder?.path }
        targets.forEach { (t, n) ->
          Row(
            Modifier.fillMaxWidth().tap(pressed = c.sunken, shape = RoundedCornerShape(Radius.tile)) { moveFile(f.path, t.path); moving = null }.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            FolderGlyph(28.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
              T(t.name, Type.item)
              T(pluralStringResource(R.plurals.files_n_files, n, n), Type.small, c.sub)
            }
            Icon(I.chevronRight, 20.dp, c.faint)
          }
        }
        if (targets.isEmpty() && folder == null) {
          T(stringResource(R.string.files_no_folders), Type.small, c.sub, Modifier.fillMaxWidth().padding(vertical = 16.dp), align = TextAlign.Center)
        }
      }
      Btn(stringResource(R.string.files_cancel), Modifier.fillMaxWidth(), kind = BtnKind.Secondary) { moving = null }
    }
  }

  exporting?.let { (pdf, word) -> ExportDialog(pdf, word) { exporting = null } }
}

private val FOLDER_CARD = 128.dp

@Composable
private fun NewFolderCard(onClick: () -> Unit) {
  val shape = RoundedCornerShape(Radius.group)
  Column(
    Modifier.width(FOLDER_CARD).height(112.dp).tap(shape = shape, scaleTo = 0.95f, label = stringResource(R.string.files_new_folder_card), onClick = onClick)
      .background(c.accentSoft, shape).padding(14.dp),
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Box(Modifier.size(38.dp).background(c.surface, CircleShape), contentAlignment = Alignment.Center) { Icon(I.plus, 20.dp, c.accent) }
    T(stringResource(R.string.files_new_folder_card), Type.bold, c.accent, maxLines = 1)
  }
}

@Composable
private fun FolderCard(name: String, count: Int, onOpen: () -> Unit, onMore: () -> Unit) {
  val shape = RoundedCornerShape(Radius.group)
  Box(
    Modifier.width(FOLDER_CARD).height(112.dp).tap(shape = shape, scaleTo = 0.95f, label = stringResource(R.string.files_open_folder, name), onLongClick = onMore, onClick = onOpen)
      .background(c.surface, shape).border(0.6.dp, c.lineStrong, shape),
  ) {
    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
      FolderGlyph(40.dp)
      Column {
        T(name, Type.bold, maxLines = 1)
        T(pluralStringResource(R.plurals.files_n_files, count, count), Type.small, c.sub, maxLines = 1)
      }
    }
    Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) { IconBtn(I.dotsVertical, 18.dp, c.sub, stringResource(R.string.files_more), onClick = onMore) }
  }
}

private class PromptSpec(val title: String, val subtitle: String, val placeholder: String, val initial: String, val submit: String, val run: (String) -> Unit)
private class ConfirmSpec(val title: String, val message: String, val run: () -> Unit)
private class DeleteChoice(val title: String, val what: String, val paths: List<String>, val removeBoth: (() -> Unit)? = null, val remove: () -> Unit)

// Files → Save as Word doc / Save as JPEG: converts, then offers where else the result should go.
@Composable
private fun ExportDialog(pdf: Saved, word: Boolean, onClose: () -> Unit) {
  val scope = rememberCoroutineScope()
  val nav = LocalNav.current
  var file by remember { mutableStateOf<Saved?>(null) }
  var failed by remember { mutableStateOf(false) }
  var busy by remember { mutableStateOf("") }
  var notes by remember { mutableStateOf(mapOf<String, String>()) }
  LaunchedEffect(pdf) {
    // Closing while it converts only hides the dialog: the file still lands in Files.
    try { file = withContext(Dispatchers.IO) { exportAs(pdf, word) } } catch (_: Exception) { failed = true }
  }
  val f = file
  when {
    failed -> AppDialog(onClose, stringResource(R.string.files_export_failed), stringResource(R.string.files_export_failed_hint)) {
      Btn(stringResource(R.string.files_ok), Modifier.fillMaxWidth().padding(top = 18.dp), kind = BtnKind.Secondary, onClick = onClose)
    }
    f == null -> AppDialog(onClose, if (word) stringResource(R.string.files_saving_word) else stringResource(R.string.files_saving_jpeg), stringResource(R.string.files_saving_hint)) {
      Spinner(modifier = Modifier.padding(vertical = 20.dp).align(Alignment.CenterHorizontally))
    }
    else -> {
      val many = f.name.lowercase().endsWith(".zip")
      val drive = Backup.state
      val run = { key: String, fn: suspend () -> String? ->
        if (busy.isEmpty()) scope.launch {
          busy = key
          try { fn()?.let { notes = notes + (key to it) } } catch (e: Exception) { notes = notes + (key to (e.message ?: str(R.string.files_something_wrong))) }
          busy = ""
        }
        Unit
      }
      AppDialog(onClose, if (word) stringResource(R.string.files_word_saved) else if (many) stringResource(R.string.files_jpegs_saved) else stringResource(R.string.files_jpeg_saved), stringResource(R.string.files_saved_sub, f.name, fmtSize(f.size))) {
        Column(Modifier.padding(top = 10.dp)) {
          val option = @Composable { key: String, glyph: Int, title: String, sub: String, fn: suspend () -> String? ->
            MenuRow(glyph, title, notes[key] ?: sub, trailing = { if (busy == key) Spinner() }) { run(key, fn) }
          }
          option("open", I.openInNew, stringResource(R.string.files_open), if (word) stringResource(R.string.files_open_word_sub) else if (many) stringResource(R.string.files_open_zip_sub) else stringResource(R.string.files_open_jpeg_sub)) { openFile(f.path, f.name); null }
          option("device", I.cellphoneArrowDown, stringResource(R.string.files_save_device), stringResource(R.string.files_save_device_sub)) { saveToDevice(f).takeIf { it.isNotEmpty() }?.let { str(R.string.files_saved_to, it) } }
          option("drive", I.googleDrive, stringResource(R.string.files_save_drive), if (drive.enabled) stringResource(R.string.files_save_drive_sub, drive.email ?: "") else stringResource(R.string.files_save_drive_off)) {
            if (!drive.enabled) { onClose(); nav.show(Tab.Settings); null }
            else try { Backup.saveCopy(f, mimeOf(f.name)); str(R.string.files_uploaded_drive) } catch (e: Exception) { throw UserError(Backup.describe(e)) }
          }
          option("share", I.shareVariantOutline, stringResource(R.string.files_share), stringResource(R.string.files_share_sub)) { share(f.path, f.name); null }
        }
      }
    }
  }
}

// Files → Google Drive: what's in the synced "PDF Tools" folder. Files only in Drive stay there until chosen: tap the
// download icon, or hold a file to select several (a whole day at once) and download them.
@Composable
private fun ColumnScope.DriveFiles(query: String, folder: String?, onOpenFolder: (String) -> Unit) {
  val nav = LocalNav.current
  val scope = rememberCoroutineScope()
  val state = Backup.state
  var error by remember { mutableStateOf("") }
  var busyId by remember { mutableStateOf("") }
  var picked by remember { mutableStateOf<Set<String>?>(null) } // selected file ids; null when not selecting
  var downloading by remember { mutableStateOf("") }
  var folderMenu by remember { mutableStateOf<String?>(null) }
  var renaming by remember { mutableStateOf<String?>(null) }
  var deleting by remember { mutableStateOf<String?>(null) }
  val data = Backup.cached()
  var filter by rememberSaveable { mutableStateOf(DriveFilter.All) }

  // Only the first visit fetches: after that every sync, which lists Drive anyway, leaves a fresh listing behind.
  LaunchedEffect(state.email, state.enabled) {
    if (!state.enabled || Backup.cached() != null) return@LaunchedEffect
    error = ""
    try { Backup.list() } catch (e: Exception) { error = Backup.describe(e) }
  }
  BackHandler(picked != null) { picked = null } // back leaves selection before it leaves a folder

  if (!state.enabled) {
    Empty({ Illustration(R.drawable.illo_cloud_sync, Modifier.fillMaxWidth(0.66f)) }, stringResource(R.string.files_drive_off_title), stringResource(R.string.files_drive_off_hint)) {
      Btn(stringResource(R.string.files_turn_on_settings), Modifier.fillMaxWidth(), I.cogOutline) { nav.show(Tab.Settings) }
    }
    return
  }

  val all = data?.files ?: emptyList()
  val chosen = all.filter { picked?.contains(it.id) == true }
  val toFetch = chosen.filter { !Backup.isOnPhone(it) }
  val download = { list: List<DriveFile> ->
    val todo = list.filter { !Backup.isOnPhone(it) }
    if (todo.isEmpty()) picked = null
    else scope.launch {
      error = ""
      val label = { done: Int -> if (todo.size > 1) str(R.string.files_downloading_n, minOf(done + 1, todo.size), todo.size) else str(R.string.files_downloading) }
      downloading = label(0)
      try {
        Backup.downloadToPhone(todo) { downloading = label(it) }
        picked = null
      } catch (e: Exception) {
        error = Backup.describe(e)
      }
      downloading = ""
    }
    Unit
  }
  val act = { f: DriveFile, fn: suspend () -> Unit ->
    scope.launch {
      busyId = f.id
      error = ""
      try { fn() } catch (e: Exception) { error = Backup.describe(e) }
      busyId = ""
    }
    Unit
  }
  val toggle = { ids: List<String>, on: Boolean ->
    val next = (picked ?: emptySet()).toMutableSet().apply { if (on) addAll(ids) else removeAll(ids.toSet()) }
    picked = next.ifEmpty { null } // unticking the last one leaves selection
  }

  // The selection bar floats over the bottom of the screen, so it stays in reach however far the list is scrolled.
  Floating(picked != null) {
    val shape = RoundedCornerShape(Radius.card)
    Row(
      Modifier.fillMaxWidth().shadow(14.dp, shape).background(c.surface, shape).border(0.6.dp, c.lineStrong, shape).padding(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconBtn(I.close, label = stringResource(R.string.files_cancel_selection)) { picked = null }
      Column(Modifier.weight(1f).padding(start = 2.dp)) {
        T(pluralStringResource(R.plurals.files_n_selected, chosen.size, chosen.size), Type.bold)
        T(
          downloading.ifEmpty {
            if (toFetch.isEmpty()) stringResource(R.string.files_already_on_phone)
            else if (toFetch.size < chosen.size) stringResource(R.string.files_to_download_some, fmtSize(toFetch.sumOf { it.size }), chosen.size - toFetch.size)
            else stringResource(R.string.files_to_download, fmtSize(toFetch.sumOf { it.size }))
          },
          Type.small, c.sub, maxLines = 1,
        )
      }
      Btn(stringResource(R.string.files_download), icon = I.downloadOutline, busy = downloading.isNotEmpty(), enabled = toFetch.isNotEmpty(), height = 46.dp) { download(chosen) }
    }
  }

  val needle = query.trim().lowercase()
  // Searching looks everywhere (inside this folder when one is open); otherwise show just this level.
  val matches = if (needle.isNotEmpty()) all.filter { (folder == null || it.folder == folder) && "${it.folder}/${it.name}".lowercase().contains(needle) }
  else all.filter { it.folder == (folder ?: "") }
  val shown = matches.filter {
    when (filter) {
      DriveFilter.All -> true
      DriveFilter.Recent -> System.currentTimeMillis() - it.modified < 7 * 86_400_000L
      DriveFilter.OnPhone -> Backup.isOnPhone(it)
      DriveFilter.DriveOnly -> !Backup.isOnPhone(it)
    }
  }
  val folders = if (folder == null && needle.isEmpty() && filter == DriveFilter.All) data?.folders ?: emptyList() else emptyList()
  val problem = error.ifEmpty { if (!Backup.syncing) state.error ?: "" else "" }

  Spacer(Modifier.height(12.dp))
  GroupLabel(state.email ?: stringResource(R.string.files_google_drive), if (Backup.syncing) stringResource(R.string.files_syncing) else stringResource(R.string.files_sync_now), if (Backup.syncing) null else ({ Backup.syncNow(); Unit }), first = true, caps = false)
  Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(0.6.dp).background(c.line)) // sets the account apart from the files under it
  if (problem.isNotEmpty()) T(problem, Type.small, c.accent, Modifier.padding(top = 4.dp, bottom = 4.dp))
  if (downloading.isNotEmpty() && picked == null) T(downloading, Type.small, c.sub, Modifier.padding(vertical = 4.dp))

  if (data != null) ChipRow(DriveFilter.entries.map { it to it.label }, filter, Modifier.padding(top = 12.dp, bottom = 4.dp)) { filter = it }
  when {
    data == null && problem.isEmpty() -> Spinner(c.accent, modifier = Modifier.padding(top = 40.dp).align(Alignment.CenterHorizontally))
    folders.isEmpty() && shown.isEmpty() && filter != DriveFilter.All && data != null -> T(
      stringResource(R.string.files_none_here, filter.label.lowercase()), Type.body, c.sub, Modifier.fillMaxWidth().padding(top = 28.dp), align = TextAlign.Center,
    )
    folders.isNotEmpty() || shown.isNotEmpty() -> {
      if (folders.isNotEmpty()) {
        GroupLabel(stringResource(R.string.files_folders))
        Group {
          folders.forEachIndexed { i, name ->
            ListRow(
              name, first = i == 0, lead = { FolderGlyph() }, subtitle = all.count { it.folder == name }.let { pluralStringResource(R.plurals.files_n_files, it, it) },
              onClick = { onOpenFolder(name) }, onLongClick = { folderMenu = name },
            ) {
              if (busyId == name) Spinner(c.accent, modifier = Modifier.padding(horizontal = 10.dp))
              else IconBtn(I.dotsVertical, color = c.sub, label = stringResource(R.string.files_more)) { folderMenu = name }
            }
          }
        }
      }
      byDay(shown) { it.modified }.forEachIndexed { gi, (label, items) ->
        val ids = items.map { it.id }
        val allOn = picked != null && ids.all { picked!!.contains(it) }
        GroupLabel(label, if (picked != null) (if (allOn) stringResource(R.string.files_deselect) else stringResource(R.string.files_select_all)) else null, { toggle(ids, !allOn) })
        Group {
          items.forEachIndexed { i, f ->
            val here = Backup.isOnPhone(f)
            val on = picked?.contains(f.id) == true
            ListRow(
              stem(f.name), first = i == 0, marquee = true,
              lead = { if (picked != null) CheckMark(on) else DocGlyph() },
              subtitle = listOfNotNull(f.folder.takeIf { needle.isNotEmpty() && it.isNotEmpty() }, fmtSize(f.size), fmtTime(f.modified), stringResource(R.string.files_filter_on_phone).takeIf { here }).joinToString(" · "),
              onClick = if (picked != null) ({ toggle(listOf(f.id), !on) }) else if (busyId.isNotEmpty()) null else ({ act(f) { Backup.fetch(f).let { openFile(it.path, it.name) } } }),
              onLongClick = { if (downloading.isEmpty()) toggle(listOf(f.id), !on) },
            ) {
              if (picked == null) {
                if (busyId == f.id) Spinner(c.accent, modifier = Modifier.padding(horizontal = 10.dp))
                else {
                  if (!here) IconBtn(I.downloadOutline, label = stringResource(R.string.files_download)) { if (downloading.isEmpty()) download(listOf(f)) }
                  IconBtn(I.shareVariantOutline, label = stringResource(R.string.files_share)) { act(f) { Backup.fetch(f).let { share(it.path, it.name) } } }
                }
              }
            }
          }
        }
      }
    }
    data != null -> T(
      if (needle.isNotEmpty()) stringResource(R.string.files_drive_no_match, query.trim()) else if (folder != null) stringResource(R.string.files_drive_folder_empty) else stringResource(R.string.files_drive_empty),
      Type.body, c.sub, Modifier.fillMaxWidth().padding(top = 40.dp), align = TextAlign.Center,
    )
  }
  val folderAct = { name: String, fn: suspend () -> Unit ->
    scope.launch {
      busyId = name
      error = ""
      try { fn() } catch (e: Exception) { error = Backup.describe(e) }
      busyId = ""
    }
    Unit
  }
  folderMenu?.let { name ->
    val inside = all.filter { it.folder == name }
    val toGet = inside.filter { !Backup.isOnPhone(it) }
    ModalBottomSheet({ folderMenu = null }, containerColor = c.surface) {
      Column(Modifier.padding(horizontal = 14.dp).padding(bottom = 18.dp).navigationBarsPadding()) {
        T(name, Type.bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), maxLines = 1)
        val pick = { run: () -> Unit -> { folderMenu = null; run() } }
        MenuRow(
          I.downloadOutline, stringResource(R.string.files_download_all),
          if (toGet.isEmpty()) stringResource(R.string.files_already_on_phone) else stringResource(R.string.files_sub_count_size, pluralStringResource(R.plurals.files_n_files, toGet.size, toGet.size), fmtSize(toGet.sumOf { it.size })),
          onClick = pick { if (downloading.isEmpty()) download(toGet) },
        )
        MenuRow(I.pencilOutline, stringResource(R.string.files_rename), onClick = pick { renaming = name })
        MenuRow(I.deleteOutline, stringResource(R.string.files_delete), color = c.accent, onClick = pick { deleting = name })
      }
    }
  }
  renaming?.let { name ->
    PromptDialog(stringResource(R.string.files_rename_folder_title), name, stringResource(R.string.files_renamed_in_drive), stringResource(R.string.files_folder_name), stringResource(R.string.files_save), onClose = { renaming = null }) { typed ->
      folderAct(name) { Backup.renameFolder(name, typed) }
    }
  }
  deleting?.let { name ->
    ConfirmDialog(
      stringResource(R.string.files_delete_folder_q),
      stringResource(R.string.files_delete_drive_folder_msg, name, all.count { it.folder == name }.let { pluralStringResource(R.plurals.files_n_files, it, it) }),
      stringResource(R.string.files_delete), danger = true, requireTyping = "confirm", onDismiss = { deleting = null },
    ) { folderAct(name) { Backup.deleteFolder(name) } }
  }

  T(
    if (picked != null) stringResource(R.string.files_hint_selecting) else stringResource(R.string.files_hint_hold),
    Type.small.copy(fontSize = Type.small.fontSize * 0.9f), c.faint, Modifier.fillMaxWidth().padding(top = 12.dp), align = TextAlign.Center,
  )
}
