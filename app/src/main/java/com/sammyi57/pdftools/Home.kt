package com.sammyi57.pdftools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Tokenized search: every word in the query must appear somewhere in the target. "split text" finds "Split PDF by Text".
private fun matches(target: String, tokens: List<String>) = target.lowercase().let { t -> tokens.all { it in t } }

@Composable
fun Home() {
  val nav = LocalNav.current
  var q by rememberSaveable { mutableStateOf("") }
  val files = remember(Store.version) { listAllFiles() }
  val tokens = q.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
  val searching = tokens.isNotEmpty()
  val tools = if (searching) TOOLS.filter { matches("${it.title} ${it.desc}", tokens) } else TOOLS
  val found = if (searching) files.filter { matches(it.name, tokens) } else emptyList()
  // Sections with something to show besides the camera (the hero card already opens it).
  val sections = remember { SECTIONS.indices.filter { si -> TOOLS.any { it.section == si && it.id != "scan" } } }
  var section by rememberSaveable { mutableStateOf(-1) } // -1: every section

  Screen {
    LargeTitle(stringResource(R.string.app_home_title), stringResource(R.string.app_home_subtitle, TOOLS.size))
    SearchField(q, { q = it }, stringResource(R.string.app_home_search))

    if (!searching) {
      Stagger(0) { Hero(files) { nav.scan() } }
      if (files.isNotEmpty()) Stagger(1) { RecentPanel(files.take(3)) { nav.show(Tab.Files) } }
      Row(
        Modifier.padding(top = 22.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Chip(stringResource(R.string.app_home_all_tools), section == -1) { section = -1 }
        sections.forEach { si -> Chip(SECTIONS[si], section == si) { section = si } }
      }
    }

    if (found.isNotEmpty()) {
      GroupLabel(stringResource(R.string.app_files_title), stringResource(R.string.app_all_files), { nav.show(Tab.Files) })
      Group {
        found.take(5).forEachIndexed { i, f ->
          ListRow(
            stem(f.name), first = i == 0, lead = { DocGlyph(kindOf(f.name)) }, marquee = true,
            subtitle = "${fmtSize(f.size)} · ${fmtDate(f.modified)}", onClick = { openFile(f.path, f.name) },
          ) { IconBtn(I.shareVariantOutline, 18.dp, c.sub, stringResource(R.string.app_share)) { share(f.path, f.name) } }
        }
      }
    }

    // Pinned tools first, in the order they were pinned (hold any tool, or use the pin on its screen).
    val pinned = Pins.ids.mapNotNull { toolById(it) }
    // The section grows open on the first pin and folds away on the last unpin; the last list stays drawn while it folds.
    val lastPins = remember { arrayOf(pinned) }
    if (pinned.isNotEmpty()) lastPins[0] = pinned
    AnimatedVisibility(
      !searching && section == -1 && pinned.isNotEmpty(),
      enter = expandVertically(spring(0.8f, Spring.StiffnessMediumLow)) + fadeIn(tween(220, 80)),
      exit = shrinkVertically(spring(1f, Spring.StiffnessMedium)) + fadeOut(tween(140)),
    ) {
      // Grows and shrinks smoothly as cards are added or removed, so the sections below glide instead of jumping.
      Column(Modifier.animateContentSize(spring(0.85f, Spring.StiffnessMediumLow))) {
        GroupLabel(stringResource(R.string.app_home_pinned, lastPins[0].size))
        PinnedCards(lastPins[0]) { nav.tool(it.id) } // the section below owns the flying art
      }
    }

    SECTIONS.forEachIndexed { si, name ->
      if (!searching && section != -1 && section != si) return@forEachIndexed
      val items = tools.filter { it.section == si && (searching || it.id != "scan") }
      if (items.isEmpty()) return@forEachIndexed
      Stagger(si + 3) {
        Column {
          GroupLabel(stringResource(R.string.app_home_section_count, name, items.size))
          ToolGrid(items) { nav.tool(it.id) }
        }
      }
    }

    if (tools.isEmpty() && found.isEmpty()) {
      Empty(
        { Illustration(R.drawable.illo_file_searching, Modifier.fillMaxWidth(0.6f)) },
        stringResource(R.string.app_home_empty_title, q.trim()), stringResource(R.string.app_home_empty_message),
      )
    }
  }
}

@Composable
private fun greeting(): String = stringResource(
  when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> R.string.app_greeting_morning
    in 12..16 -> R.string.app_greeting_afternoon
    else -> R.string.app_greeting_evening
  },
)

// The loud card: a warm gradient and one plain sentence about what's on the phone, with little icons in the words.
@Composable
private fun Hero(files: List<Saved>, onScan: () -> Unit) {
  val shape = RoundedCornerShape(Radius.hero)
  val today = files.count { isToday(it.modified) }
  val bytes = files.sumOf { it.size }
  val soft = c.quiet
  val hello = greeting()
  val ready = stringResource(R.string.app_hero_ready)
  val scan = stringResource(R.string.app_hero_scan)
  // Short on purpose: the numbers sit in the stats row below, so the sentence only says hello and points at the camera.
  val sentence = buildAnnotatedString {
    withStyle(SpanStyle(color = Color.White)) { append(hello) }
    withStyle(SpanStyle(color = soft)) { append(ready) }
    appendInlineContent("cam", "[camera]")
    withStyle(SpanStyle(color = Color.White)) { append(scan) }
  }
  // Sized in sp like the words, so it follows the font scale. The glyph's body spans 2..20 of its 24 box: dropping it by
  // 4/24 sits the camera on the baseline, about as tall as a capital.
  val camSize = Type.hero.fontSize
  val drop = with(androidx.compose.ui.platform.LocalDensity.current) { (camSize * (4f / 24f)).toDp() }
  val inline = mapOf(
    "cam" to InlineTextContent(Placeholder(1.1.em, 1.em, PlaceholderVerticalAlign.AboveBaseline)) {
      Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        BasicText(
          String(Character.toChars(I.cameraOutline)), Modifier.offset(y = drop),
          TextStyle(fontFamily = Mdi, fontSize = camSize, lineHeight = camSize, color = Color.White),
        )
      }
    },
  )
  Column(
    Modifier.padding(top = 16.dp).fillMaxWidth().tap(shape = shape, scaleTo = 0.98f, label = stringResource(R.string.app_nav_scan), onClick = onScan)
      .clip(shape).glow(c.hero, 0.9f, 1.05f).padding(22.dp), // Black Cherry with Tangerine rising from the bottom right
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      T(SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date()), Type.bold.copy(fontSize = Type.bold.fontSize * 1.1f), Color.White.copy(alpha = 0.85f), Modifier.weight(1f))
      if (Backup.state.enabled) {
        Row(Modifier.background(Color.White.copy(alpha = 0.16f), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
          Icon(I.googleDrive, 14.dp, Color.White)
          Spacer(Modifier.size(5.dp))
          T(stringResource(if (Backup.syncing) R.string.app_hero_syncing else R.string.app_hero_synced), Type.num, Color.White)
        }
      }
    }
    BasicText(sentence, Modifier.padding(top = 14.dp), Type.hero, inlineContent = inline)
    Spacer(Modifier.height(26.dp))
    Row(verticalAlignment = Alignment.Bottom) {
      Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Stat(stringResource(R.string.app_hero_stat_today), pluralStringResource(R.plurals.app_files, today, today))
        Stat(stringResource(R.string.app_hero_stat_on_phone), fmtSize(bytes).ifEmpty { "0 KB" })
      }
      Row(
        Modifier.background(c.quiet, CircleShape).padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        T(stringResource(R.string.app_hero_open_camera), Type.label, c.onQuiet)
        Spacer(Modifier.size(4.dp))
        Icon(I.arrowRight, 16.dp, c.onQuiet)
      }
    }
  }
}

// Two cards a row, each the height of the taller one, so titles and descriptions line up across the grid.
@Composable
private fun ToolGrid(items: List<Tool>, onOpen: (Tool) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    items.chunked(2).forEach { pair ->
      Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        pair.forEach { t -> ToolCard(t, Modifier.weight(1f)) { onOpen(t) } }
        if (pair.size == 1) Spacer(Modifier.weight(1f))
      }
    }
  }
}

// A Material outlined card: outline-variant edge, 16dp inside, the picture and pin sharing the top row so the title
// and description get the card's full width.
@Composable
private fun ToolCard(t: Tool, modifier: Modifier, onClick: () -> Unit) {
  val shape = RoundedCornerShape(Radius.group)
  val pinned = t.id in Pins.ids
  val haptics = LocalHapticFeedback.current
  // Pinned cards keep a warm edge, so the grid shows what's pinned; the change eases rather than snaps.
  val edge by animateColorAsState(if (pinned) c.accent.copy(alpha = 0.55f) else c.line, tween(260), label = "pinEdge")
  val pinTint by animateColorAsState(if (pinned) c.accent else c.faint, tween(200), label = "pinTint")
  // The pin pops on a toggle: squashed small and tilted, then springing back with a little overshoot.
  val pop = remember { Animatable(1f) }
  val was = remember { booleanArrayOf(pinned) }
  LaunchedEffect(pinned) {
    if (was[0] == pinned) return@LaunchedEffect // not on first show, or when the card comes back into view
    was[0] = pinned
    pop.snapTo(0.55f)
    pop.animateTo(1f, spring(0.32f, Spring.StiffnessMedium))
  }
  Column(
    modifier.fillMaxHeight().tap(shape = shape, scaleTo = 0.96f, label = t.title, onClick = onClick)
      .background(c.surface, shape).border(1.dp, edge, shape).padding(start = 16.dp, top = 16.dp, end = 6.dp, bottom = 16.dp),
  ) {
    Row {
      ArtTile(t.id, 48.dp, Modifier.sharedArt(t.id))
      Spacer(Modifier.weight(1f))
      // Always there, so pinning is found without a hidden long-press: faint outline off, solid accent on.
      Box(Modifier.offset(y = (-8).dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value; rotationZ = (1f - pop.value) * -50f }) {
        IconBtn(if (pinned) I.pin else I.pinOutline, 18.dp, pinTint, stringResource(if (pinned) R.string.app_home_unpin else R.string.app_home_pin_top, t.title)) {
          haptics.performHapticFeedback(if (pinned) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
          Pins.toggle(t.id)
        }
      }
    }
    T(t.title, Type.bold, modifier = Modifier.padding(top = 14.dp, end = 10.dp), maxLines = 2)
    T(t.desc, Type.small.copy(fontSize = 12.sp, lineHeight = 17.sp), c.sub, Modifier.padding(top = 4.dp, end = 10.dp), maxLines = 2)
  }
}

@Composable
private fun Stat(label: String, value: String) {
  Column {
    T(label, Type.num.copy(fontSize = Type.num.fontSize * 0.95f), Color.White.copy(alpha = 0.7f))
    T(value, Type.bold, Color.White)
  }
}

// The quiet card under the loud one: Cool Blue with Black Cherry type, kept compact: small label, one line per file,
// a small round share button.
@Composable
private fun RecentPanel(recent: List<Saved>, onAll: () -> Unit) {
  val shape = RoundedCornerShape(Radius.card)
  val ink = c.onQuiet
  val dim = ink.copy(alpha = 0.62f)
  Column(Modifier.padding(top = 12.dp).fillMaxWidth().clip(shape).background(c.quiet, shape).grain().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      T(stringResource(R.string.app_home_recent), Type.caption, dim, Modifier.weight(1f))
      T(stringResource(R.string.app_all_files), Type.small, dim, Modifier.tap(scaleTo = 0.92f, onClick = onAll).padding(horizontal = 6.dp, vertical = 2.dp))
    }
    recent.forEach { f ->
      Row(
        Modifier.fillMaxWidth().tap(scaleTo = 0.98f, label = stringResource(R.string.app_home_open_named, stem(f.name))) { openFile(f.path, f.name) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(Modifier.weight(1f)) {
          Marquee(stem(f.name), Type.item, ink)
          T("${kindOf(f.name).name.uppercase()} · ${fmtSize(f.size)} · ${fmtDate(f.modified)}", Type.small.copy(fontSize = 11.5.sp, lineHeight = 15.sp), dim, maxLines = 1)
        }
        Spacer(Modifier.size(8.dp))
        RoundBtn(I.shareVariantOutline, ink, c.quiet, 34.dp, stringResource(R.string.app_share)) { share(f.path, f.name) }
      }
    }
  }
}

// Pinned tools as compact shortcut cards that wrap onto as many lines as they need, so every pin is on screen.
// A new pin springs in; hold one to unpin it.
@Composable
private fun PinnedCards(items: List<Tool>, onOpen: (Tool) -> Unit) {
  val haptics = LocalHapticFeedback.current
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items.forEach { t ->
      key(t.id) {
        val shape = RoundedCornerShape(Radius.group)
        val shown = remember { Animatable(0f) }
        LaunchedEffect(Unit) { shown.animateTo(1f, spring(0.6f, Spring.StiffnessMediumLow)) }
        Row(
          Modifier.graphicsLayer { alpha = shown.value.coerceIn(0f, 1f); scaleX = 0.8f + 0.2f * shown.value; scaleY = scaleX }
            .tap(shape = shape, scaleTo = 0.95f, label = t.title, onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); Pins.toggle(t.id) }) { onOpen(t) }
            .background(c.accentSoft, shape).padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          ArtTile(t.id, 36.dp, bg = c.surface)
          T(t.title, Type.bold, c.accentInk, Modifier.padding(start = 10.dp), maxLines = 1)
        }
      }
    }
  }
}
