package com.sammyi57.pdftools

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import java.io.File
import java.util.Locale
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private const val FEEDBACK_FORM = "https://forms.gle/Fc3RHMTXAiA8fT5VA"

@Composable
fun SettingsTab() {
  val files = remember(Store.version) { listAllFiles() }
  var clearConfirm by remember { mutableStateOf(false) }
  var clearChoice by remember { mutableStateOf(false) } // files are also in Google Drive
  var driveConfirm by remember { mutableStateOf(false) }
  var wiping by remember { mutableStateOf(false) }
  var terms by remember { mutableStateOf(false) }
  var language by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  // Drive goes first: if it fails, the phone keeps its files and the error shows under Google Drive.
  val wipeBoth = {
    wiping = true
    scope.launch {
      try { Backup.deleteEverything() } catch (e: Exception) { Backup.update { it.copy(error = Backup.describe(e)) } }
      wiping = false
    }
    Unit
  }
  val clearAll = { keepDrive: Boolean ->
    if (keepDrive) Backup.keepInDriveOnly(files.map { it.path })
    clearFiles()
    clearChoice = false
  }
  val version = remember { runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName }.getOrNull() ?: "" }

  Screen {
    LargeTitle(stringResource(R.string.app_settings_title))

    Updates.latest?.let { (tag, url) ->
      // A newer release on GitHub: a tonal card at the top, the same place the tab's dot points to.
      val shape = RoundedCornerShape(Radius.group)
      Row(
        Modifier.padding(bottom = 6.dp).fillMaxWidth().tap(shape = shape, scaleTo = 0.98f, label = stringResource(R.string.app_settings_download, tag)) { openUrl(url) }
          .background(c.accentSoft, shape).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(I.downloadOutline, 24.dp, c.accentInk)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
          T(stringResource(R.string.app_settings_update_title, tag), Type.bold, c.accentInk)
          T(stringResource(R.string.app_settings_update_message, version), Type.small, c.accentInk.copy(alpha = 0.8f))
        }
        Icon(I.openInNew, 18.dp, c.accentInk)
      }
    }

    GroupLabel(stringResource(R.string.app_settings_appearance), first = true)
    ThemePicker()
    if (ThemeState.wallpaperSupported) Group(Modifier.padding(top = 14.dp)) {
      ListRow(
        stringResource(R.string.app_settings_wallpaper), first = true, lead = { Lead(I.paletteOutline) },
        subtitle = stringResource(R.string.app_settings_wallpaper_sub),
        onClick = { ThemeState.useWallpaper(!ThemeState.wallpaper) },
      ) { Toggle(ThemeState.wallpaper) { ThemeState.useWallpaper(it) } }
    }

    Group(Modifier.padding(top = 14.dp)) {
      val tag = remember { AppLanguage.current() }
      ListRow(
        stringResource(R.string.app_settings_language), first = true, lead = { Lead(I.translate) },
        value = if (tag.isEmpty()) stringResource(R.string.app_language_phone) else AppLanguage.name(tag),
        chevron = true, onClick = { language = true },
      )
    }

    GroupLabel(stringResource(R.string.app_settings_storage))
    Group {
      ListRow(stringResource(R.string.app_settings_saved_files), first = true, lead = { Lead(I.folderOutline) }, value = files.size.toString())
      ListRow(stringResource(R.string.app_settings_space_used), lead = { Lead(I.harddisk) }, value = fmtSize(files.sumOf { it.size }))
      ListRow(
        stringResource(R.string.app_settings_delete_all), lead = { Lead(I.trashCanOutline, true) }, danger = true, value = if (wiping) stringResource(R.string.app_settings_deleting) else null,
        onClick = if (files.isEmpty() || wiping) null else ({ if (Backup.hasDriveCopies(files.map { it.path })) clearChoice = true else clearConfirm = true }),
      )
    }

    if (Viewer.supported) {
      GroupLabel(stringResource(R.string.app_settings_opening_pdfs))
      Group { DefaultPdfRow() }
    }

    GroupLabel(stringResource(R.string.app_settings_scanning))
    Group {
      ListRow(
        stringResource(R.string.app_settings_searchable), first = true, lead = { Lead(I.textRecognition) },
        subtitle = stringResource(R.string.app_settings_searchable_sub),
        onClick = { ScanPrefs.save(!ScanPrefs.searchable) },
      ) { Toggle(ScanPrefs.searchable) { ScanPrefs.save(it) } }
    }

    GroupLabel(stringResource(R.string.app_settings_drive))
    DriveBackup()

    GroupLabel(stringResource(R.string.app_settings_privacy))
    Group {
      if (Backup.state.enabled) {
        ListRow(stringResource(R.string.app_settings_processed_here), first = true, lead = { Lead(I.cellphoneLock) }, subtitle = stringResource(R.string.app_settings_processed_here_sub))
      } else {
        ListRow(stringResource(R.string.app_settings_stay_here), first = true, lead = { Lead(I.cellphoneLock) }, subtitle = stringResource(R.string.app_settings_stay_here_sub))
      }
      ListRow(stringResource(R.string.app_settings_no_account), lead = { Lead(I.accountOffOutline) }, subtitle = stringResource(R.string.app_settings_no_account_sub))
      ListRow(stringResource(R.string.app_settings_offline), lead = { Lead(I.airplane) }, subtitle = stringResource(R.string.app_settings_offline_sub))
    }

    GroupLabel(stringResource(R.string.app_settings_about))
    Group {
      ListRow(
        stringResource(R.string.app_settings_version), first = true, lead = { Lead(I.informationOutline) }, value = version,
        subtitle = if (Updates.latest != null) stringResource(R.string.app_settings_newer_version) else if (Updates.checked) stringResource(R.string.app_settings_latest_version) else null,
        onClick = { openUrl("${Star.REPO}/releases") },
      )
      ListRow(stringResource(R.string.app_settings_engine), lead = { Lead(I.codeTags) }, value = "PdfBox")
      ListRow(stringResource(R.string.app_settings_terms), lead = { Lead(I.shieldCheckOutline) }, chevron = true, onClick = { terms = true })
      ListRow(
        stringResource(R.string.app_settings_feedback), lead = { Lead(I.messageTextOutline) }, subtitle = stringResource(R.string.app_settings_feedback_sub),
        onClick = { openUrl(FEEDBACK_FORM) },
      ) { Icon(I.openInNew, 18.dp, c.faint) }
    }

    GroupLabel(stringResource(R.string.app_settings_open_source))
    Group {
      ListRow("GitHub", first = true, lead = { Lead(I.github) }, subtitle = "github.com/${Star.ACCOUNT}", onClick = { openUrl("https://github.com/${Star.ACCOUNT}") }) {
        Icon(I.openInNew, 18.dp, c.faint)
      }
      ListRow(
        stringResource(R.string.app_settings_star), lead = { Lead(I.starOutline) }, subtitle = stringResource(R.string.app_settings_star_sub),
        onClick = { openUrl(Star.REPO) },
      ) { Icon(I.openInNew, 18.dp, c.faint) }
    }
  }

  if (terms) FullSheet({ terms = false }) { Consent(onClose = { terms = false }) }
  if (language) {
    val now = remember { AppLanguage.current() }
    AppDialog({ language = false }, stringResource(R.string.app_settings_language)) {
      Column(Modifier.padding(top = 12.dp).heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
        (listOf("") + AppLanguage.tags).forEachIndexed { i, tag ->
          ListRow(
            if (tag.isEmpty()) stringResource(R.string.app_language_phone) else AppLanguage.name(tag), first = i == 0,
            onClick = { language = false; AppLanguage.set(tag) },
          ) { if (AppLanguage.same(tag, now)) Icon(I.check, 20.dp, c.accent, Modifier.padding(end = 12.dp)) }
        }
      }
    }
  }
  if (clearConfirm) {
    ConfirmDialog(
      stringResource(R.string.app_settings_delete_title), pluralStringResource(R.plurals.app_settings_delete_message, files.size, files.size),
      stringResource(R.string.app_settings_delete_action), danger = true, requireTyping = stringResource(R.string.app_confirm_word), onDismiss = { clearConfirm = false },
    ) { clearFiles() }
  }
  if (clearChoice) {
    AppDialog({ clearChoice = false }, stringResource(R.string.app_settings_delete_title), pluralStringResource(R.plurals.app_settings_choice_message, files.size, files.size)) {
      Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Btn(stringResource(R.string.app_settings_delete_phone_only), Modifier.fillMaxWidth(), I.cellphoneRemove, BtnKind.Secondary) { clearAll(true) }
        Btn(stringResource(R.string.app_settings_delete_phone_drive), Modifier.fillMaxWidth(), I.deleteOutline, BtnKind.Danger) { clearChoice = false; driveConfirm = true }
        T(
          stringResource(R.string.app_settings_delete_choice_note),
          Type.small, c.sub, align = TextAlign.Center,
        )
      }
    }
  }
  if (driveConfirm) {
    ConfirmDialog(
      stringResource(R.string.app_settings_drive_confirm_title), pluralStringResource(R.plurals.app_settings_drive_confirm_message, files.size, files.size),
      stringResource(R.string.app_settings_delete_action), danger = true, requireTyping = stringResource(R.string.app_confirm_word), onDismiss = { driveConfirm = false },
    ) { wipeBoth() }
  }
}

@Composable
fun Lead(glyph: Int, danger: Boolean = false) {
  Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { Icon(glyph, 20.dp, if (danger) c.accent else c.sub) }
}

@Composable
private fun DriveBackup() {
  val scope = rememberCoroutineScope()
  val state = Backup.state
  val syncing = Backup.syncing
  var busy by remember { mutableStateOf(false) }
  var error by remember { mutableStateOf("") }
  var confirmOff by remember { mutableStateOf(false) }
  // Turning sync on and changing accounts both go through the account picker.
  val connect = {
    scope.launch {
      busy = true
      error = ""
      try { Backup.connect() } catch (e: Exception) { error = e.message ?: str(R.string.app_drive_sign_in_failed) }
      busy = false
    }
    Unit
  }
  val status = when {
    !state.enabled -> stringResource(R.string.app_drive_status_off)
    syncing -> stringResource(R.string.app_drive_status_syncing)
    state.error != null -> stringResource(R.string.app_drive_status_attention)
    state.lastSync != null -> stringResource(R.string.app_drive_status_synced, fmtDate(state.lastSync))
    else -> stringResource(R.string.app_drive_status_never)
  }
  Group {
    ListRow(
      stringResource(R.string.app_drive_sync), first = true, lead = { Lead(I.googleDrive) },
      subtitle = if (state.enabled) state.email ?: stringResource(R.string.app_drive_signed_in) else stringResource(R.string.app_drive_sync_sub),
    ) {
      if (busy) Spinner(c.accent) else Toggle(state.enabled) { on -> if (on) connect() else confirmOff = true }
    }
    if (state.enabled) {
      ListRow(stringResource(R.string.app_drive_status), lead = { Lead(I.cloudSyncOutline) }, value = status)
      ListRow(stringResource(R.string.app_drive_sync_now), lead = { Lead(I.sync) }, onClick = if (syncing) null else ({ Backup.syncNow(); Unit }))
      ListRow(stringResource(R.string.app_drive_change_account), lead = { Lead(I.accountSwitchOutline) }, subtitle = stringResource(R.string.app_drive_change_account_sub), onClick = if (busy) null else connect)
    }
  }
  // The last run's problem is hidden while a new run is trying again.
  val problem = error.ifEmpty { if (state.enabled && !syncing) state.error ?: "" else "" }
  if (problem.isNotEmpty()) T(problem, Type.small, c.accent, Modifier.padding(top = 8.dp))
  if (state.enabled) {
    T(
      stringResource(R.string.app_drive_note),
      Type.small, c.sub, Modifier.padding(top = 8.dp),
    )
  }
  if (confirmOff) {
    ConfirmDialog(
      stringResource(R.string.app_drive_off_title), stringResource(R.string.app_drive_off_message),
      stringResource(R.string.app_drive_off_action), onDismiss = { confirmOff = false },
    ) { scope.launch { busy = true; Backup.disable(); busy = false } }
  }
}

@Composable
private fun ThemePicker() {
  Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    listOf(
      ThemePref.System to stringResource(R.string.app_theme_system),
      ThemePref.Light to stringResource(R.string.app_theme_light),
      ThemePref.Dark to stringResource(R.string.app_theme_dark),
    ).forEach { (p, label) ->
      val on = ThemeState.pref == p
      val border by animateColorAsState(if (on) c.accent else c.lineStrong, tween(220), label = "theme")
      val width by animateDpAsState(if (on) 2.5.dp else 1.dp, tween(220), label = "themeW")
      val shape = RoundedCornerShape(Radius.control)
      Column(Modifier.weight(1f).tap(scaleTo = 0.95f, label = label) { ThemeState.set(p) }, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().height(88.dp).clip(shape).border(width, border, shape)) {
          if (p == ThemePref.System) {
            Mini(LightPalette, Modifier.weight(1f))
            Mini(DarkPalette, Modifier.weight(1f))
          } else Mini(if (p == ThemePref.Light) LightPalette else DarkPalette, Modifier.weight(1f))
        }
        T(label, if (on) Type.bold.copy(fontSize = Type.small.fontSize) else Type.small, if (on) c.ink else c.sub, Modifier.padding(top = 8.dp))
      }
    }
  }
}

// A tiny drawing of the app in that palette: a title, the hero card, the floating bar.
@Composable
private fun Mini(p: Palette, modifier: Modifier) {
  Column(modifier.fillMaxHeight().background(p.bg).padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Box(Modifier.height(6.dp).fillMaxWidth(0.65f).background(p.ink, RoundedCornerShape(3.dp)))
    Box(Modifier.weight(1f).fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(p.hero), RoundedCornerShape(5.dp)))
    Box(Modifier.height(7.dp).fillMaxWidth(0.8f).align(Alignment.CenterHorizontally).background(p.panel, RoundedCornerShape(4.dp)))
  }
}

/**
 * The app's language: the phone's unless one is picked in Settings. Android 13+ keeps the choice itself (it's the same
 * setting as the system's App languages page); older phones keep it in a file and apply it to every context we make.
 */
object AppLanguage {
  // Every values-* folder with strings; "id" is Indonesian (values-in).
  val tags = listOf("en", "ar", "bn", "de", "es", "fr", "hi", "id", "it", "ja", "ko", "pt-BR", "ru", "tr", "ur", "vi", "zh-CN")
  private fun file(ctx: Context) = File(ctx.filesDir, "language.txt")

  /** "" means the phone's language. */
  fun current(): String =
    if (Build.VERSION.SDK_INT >= 33) appContext.getSystemService(LocaleManager::class.java).applicationLocales.toLanguageTags()
    else runCatching { file(appContext).readText().trim() }.getOrDefault("")

  fun set(tag: String) {
    if (Build.VERSION.SDK_INT >= 33) {
      appContext.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag) // the system recreates the screen
    } else {
      runCatching { file(appContext).writeText(tag) }
      hostActivity?.recreate()
    }
  }

  /** Each language in its own words: "Deutsch", "Português (Brasil)". */
  fun name(tag: String): String = Locale.forLanguageTag(tag).let { it.getDisplayName(it).replaceFirstChar { ch -> ch.titlecase(it) } }

  // Locale objects, not strings: "in" and "id" are both Indonesian.
  fun same(a: String, b: String) = if (a.isEmpty() || b.isEmpty()) a == b else Locale.forLanguageTag(a) == Locale.forLanguageTag(b)

  /** Before Android 13: the saved language over the phone's. */
  fun wrap(base: Context): Context {
    if (Build.VERSION.SDK_INT >= 33) return base
    val tag = runCatching { file(base).readText().trim() }.getOrDefault("")
    val locale = if (tag.isEmpty()) Resources.getSystem().configuration.locales[0] else Locale.forLanguageTag(tag)
    Locale.setDefault(locale) // dates and numbers follow too
    return if (tag.isEmpty()) base else base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(locale) })
  }
}

// A newer release on GitHub: checked once per launch with one request to GitHub's public API (no account, nothing
// about the user sent). `latest` is set only when that release is newer than this build.
object Updates {
  var latest by mutableStateOf<Pair<String, String>?>(null) // tag, release page
    private set
  var checked by mutableStateOf(false)
    private set

  suspend fun check() {
    if (checked) return
    val found = withContext(Dispatchers.IO) {
      runCatching {
        val conn = URL("https://api.github.com/repos/${Star.ACCOUNT}/pdf-tools/releases/latest").openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        try { JSONObject(conn.inputStream.bufferedReader().use { it.readText() }) } finally { conn.disconnect() }
      }.getOrNull()
    } ?: return // offline or rate-limited: try again next launch
    val current = runCatching { appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName }.getOrNull() ?: return
    val tag = found.optString("tag_name")
    if (isNewer(tag, current)) latest = tag to found.optString("html_url", "${Star.REPO}/releases")
    checked = true
  }
}

/** "v2.2.0" against "2.1.0": numeric part by part, a missing part counts as 0, a "v" prefix is ignored. */
fun isNewer(tag: String, current: String): Boolean {
  fun parts(s: String) = s.trim().trimStart('v', 'V').substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
  val a = parts(tag)
  val b = parts(current)
  for (i in 0 until maxOf(a.size, b.size)) {
    val x = a.getOrElse(i) { 0 }
    val y = b.getOrElse(i) { 0 }
    if (x != y) return x > y
  }
  return false
}
