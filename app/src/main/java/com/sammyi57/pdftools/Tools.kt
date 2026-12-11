package com.sammyi57.pdftools

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.io.File

// Tool catalog: what each screen asks for and which engine op it runs.

/** A tool's settings, as the UI left them: strings, booleans, and editor state (page order, boxes, items…). */
typealias Opts = JsonObject

val NoOpts = JsonObject(emptyMap())
fun Opts.str(k: String): String = (this[k] as? JsonPrimitive)?.contentOrNull ?: ""
fun Opts.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
fun Opts.with(k: String, v: String): Opts = JsonObject(this + (k to JsonPrimitive(v)))
fun Opts.with(k: String, v: Boolean): Opts = JsonObject(this + (k to JsonPrimitive(v)))
fun Opts.with(k: String, v: JsonElement): Opts = JsonObject(this + (k to v))
inline fun <reified T> Opts.get(k: String): T? = this[k]?.let { runCatching { json.decodeFromJsonElement<T>(it) }.getOrNull() }
inline fun <reified T> Opts.put(k: String, v: T): Opts = with(k, json.encodeToJsonElement(v))

// Display text is held as lambdas and read on use, so it follows the current language instead of the one at startup.
sealed class OptDef(val key: String, private val labelOf: () -> String, val visible: ((Opts) -> Boolean)?) {
  val label: String get() = labelOf()

  class Seg(
    key: String, labelOf: () -> String, private val choicesOf: () -> List<Pair<String, String>>, val def: String,
    visible: ((Opts) -> Boolean)? = null,
  ) : OptDef(key, labelOf, visible) {
    constructor(key: String, label: String, choices: List<Pair<String, String>>, def: String, visible: ((Opts) -> Boolean)? = null) :
      this(key, { label }, { choices }, def, visible)

    val choices: List<Pair<String, String>> get() = choicesOf()
  }

  class Text(
    key: String, labelOf: () -> String, val def: String, private val placeholderOf: () -> String, val keyboard: KeyboardType = KeyboardType.Text,
    val strip: Regex? = null, visible: ((Opts) -> Boolean)? = null,
  ) : OptDef(key, labelOf, visible) {
    constructor(
      key: String, label: String, def: String, placeholder: String = "", keyboard: KeyboardType = KeyboardType.Text,
      strip: Regex? = null, visible: ((Opts) -> Boolean)? = null,
    ) : this(key, { label }, def, { placeholder }, keyboard, strip, visible)

    val placeholder: String get() = placeholderOf()
  }

  class Toggle(key: String, labelOf: () -> String, val def: Boolean, visible: ((Opts) -> Boolean)? = null) : OptDef(key, labelOf, visible) {
    constructor(key: String, label: String, def: Boolean, visible: ((Opts) -> Boolean)? = null) : this(key, { label }, def, visible)
  }
}

fun defaults(defs: List<OptDef>): Opts = JsonObject(defs.associate {
  it.key to when (it) {
    is OptDef.Seg -> JsonPrimitive(it.def)
    is OptDef.Text -> JsonPrimitive(it.def)
    is OptDef.Toggle -> JsonPrimitive(it.def)
  }
})

enum class Input { Pdf, Pdfs, Images }

class Output(val name: String, val bytes: ByteArray, val ext: String = "pdf", val full: Boolean = false) // full: name already includes the source file's

class Step(@StringRes private val titleRes: Int, val opts: List<OptDef>, val fixed: Opts) {
  val title: String get() = str(titleRes)
}

class Tool(
  val id: String,
  val section: Int,
  @StringRes private val titleRes: Int,
  @StringRes private val descRes: Int,
  @StringRes private val ctaRes: Int,
  @StringRes private val doingRes: Int, // shown on the button while it runs
  val input: Input,
  val min: Int? = null,
  val noPreview: Boolean = false, // output isn't a PDF, or the editor already shows the result
  val opts: List<OptDef> = emptyList(),
  val step: Step? = null, // as a workflow step: its own title and options, and options fixed for it
  val run: (List<Named>, Opts) -> List<Output>,
) {
  val title: String get() = str(titleRes)
  val desc: String get() = str(descRes)
  val cta: String get() = str(ctaRes)
  val doing: String get() = str(doingRes)
  val stepTitle get() = step?.title ?: title
  val stepOpts get() = step?.opts ?: opts
}

@Serializable
data class WorkflowStep(val id: String, val op: String, val opts: JsonObject)

// Grouped by the job you're doing, in the order those jobs usually come: get pages in, put them in order, put
// something on them, then finish up. "Capture" is shown as the Scan card on Home, and as a group only in search.
val SECTIONS: List<String> get() = listOf(
  str(R.string.tools_section_capture), str(R.string.tools_section_combine), str(R.string.tools_section_arrange),
  str(R.string.tools_section_fill), str(R.string.tools_section_protect), str(R.string.tools_section_automate),
)

// A label is a string resource id, or already-final text (numbers, sizes) that needs no translating.
private fun lbl(x: Any) = if (x is Int) str(x) else x as String

private fun seg(key: String, @StringRes label: Int, choices: List<Pair<String, Any>>, def: String, visible: ((Opts) -> Boolean)? = null) =
  OptDef.Seg(key, { str(label) }, { choices.map { (k, l) -> k to lbl(l) } }, def, visible)

private fun text(key: String, @StringRes label: Int, def: String, placeholder: Any = "", keyboard: KeyboardType = KeyboardType.Text) =
  OptDef.Text(key, { str(label) }, def, { lbl(placeholder) }, keyboard)

// Number keyboards still offer letters on many phones, and some have no comma or dash, so fields filter what they take.
private fun num(key: String, @StringRes label: Int, def: String, placeholder: String) =
  OptDef.Text(key, { str(label) }, def, { placeholder }, KeyboardType.Decimal, Regex("[^0-9.]"))

private fun pageList(key: String, @StringRes label: Int, placeholder: Any, visible: ((Opts) -> Boolean)? = null) =
  OptDef.Text(key, { str(label) }, "", { lbl(placeholder) }, KeyboardType.Text, Regex("[^0-9,\\-\\s]"), visible)

private object O {
  // "level" (or unset, in older drafts and workflow steps) picks a strength; "size" squeezes until it fits a limit.
  val squeeze = seg("mode", R.string.tools_opt_compress_by, listOf("level" to R.string.tools_opt_level, "size" to R.string.tools_opt_fit_size), "level")
  val quality = seg(
    "quality", R.string.tools_opt_compression_level,
    listOf("80" to R.string.tools_opt_light, "60" to R.string.tools_opt_balanced, "35" to R.string.tools_opt_strong), "60",
  ) { it.str("mode") != "size" }
  val target = OptDef.Text("targetMB", { str(R.string.tools_opt_fit_under_mb) }, "2", { "2" }, KeyboardType.Decimal, Regex("[^0-9.]")) { it.str("mode") == "size" }
  val wmText = text("text", R.string.tools_opt_watermark_text, "CONFIDENTIAL", "CONFIDENTIAL")
  val wmScale = seg("scale", R.string.tools_opt_size, listOf("0.6" to R.string.tools_opt_small, "1" to R.string.tools_opt_medium, "1.4" to R.string.tools_opt_large), "1")
  val opacity = seg("opacity", R.string.tools_opt_opacity, listOf("0.1" to "10%", "0.2" to "20%", "0.35" to "35%"), "0.2")
  val numPos = seg("position", R.string.tools_opt_position, listOf("left" to R.string.tools_opt_left, "center" to R.string.tools_opt_center, "right" to R.string.tools_opt_right), "center")
  val numFmt = seg("format", R.string.tools_opt_format, listOf("n" to "1, 2, 3", "of" to R.string.tools_opt_page_of_n), "n")
  val angle = seg("angle", R.string.tools_opt_rotate_by, listOf("90" to "90°", "180" to "180°", "270" to "270°"), "90")
  val axis = seg("axis", R.string.tools_opt_mirror, listOf("h" to R.string.tools_opt_horizontal, "v" to R.string.tools_opt_vertical, "both" to R.string.tools_opt_both), "h")
  val perSheet = seg("perSheet", R.string.tools_opt_pages_per_sheet, listOf("2" to "2", "4" to "4", "6" to "6", "9" to "9", "16" to "16"), "4")
}

// The crop editor renders these itself, above the page it draws on.
val CROP_OPTS: List<OptDef> = listOf(
  seg("mode", R.string.tools_opt_mode, listOf("crop" to R.string.tools_opt_crop_pages, "resize" to R.string.tools_step_resize_pages), "crop"),
  seg("size", R.string.tools_opt_page_size, SIZES.keys.map { it to it }, "A4") { it.str("mode") == "resize" },
)

private fun one(suffix: String, fn: (ByteArray, Opts) -> ByteArray) = { files: List<Named>, o: Opts -> listOf(Output(suffix, fn(files[0].bytes, o))) }
private fun many(fn: (ByteArray, Opts) -> List<Named>) = { files: List<Named>, o: Opts -> fn(files[0].bytes, o).map { Output(it.name, it.bytes) } }

// Workflow steps are the tools themselves: multi-PDF tools combine every current file, single-PDF tools run on each
// file. Excluded: camera input, custom editors, non-PDF output, and password (no step can read the PDF after it).
private val NOT_STEPS = setOf("scan", "workflow", "organize", "redact", "fillSign", "zip", "password", "unlock", "metadata")
fun stepTools() = TOOLS.filter { it.id !in NOT_STEPS }

private fun runWorkflow(files: List<Named>, steps: List<WorkflowStep>): List<Output> {
  if (steps.isEmpty()) fail(str(R.string.tools_err_add_step))
  var cur = files.map { Named(it.name.replace(Regex("\\.pdf$", RegexOption.IGNORE_CASE), ""), it.bytes) }
  for (step in steps) {
    val t = toolById(step.op) ?: fail(str(R.string.tools_err_step_gone))
    val opts = JsonObject(step.opts + (t.step?.fixed ?: NoOpts))
    if (t.input == Input.Pdfs) {
      val base = cur[0].name
      cur = t.run(cur, opts).map { Named("$base-${it.name}", it.bytes) }
      continue
    }
    cur = cur.flatMap { f -> // one file at a time keeps memory flat
      val outs = t.run(listOf(f), opts)
      outs.map { Named(if (outs.size > 1) "${f.name}-${it.name}" else f.name, it.bytes) }
    }
  }
  return if (cur.size == 1) listOf(Output("processed", cur[0].bytes)) else cur.map { Output("${it.name}-processed", it.bytes, full = true) }
}

val TOOLS: List<Tool> = listOf(
  Tool(
    "scan", 0, R.string.tools_scan_title, R.string.tools_scan_desc, R.string.tools_scan_cta, R.string.tools_scan_doing, Input.Images,
  ) { _, _ -> fail(str(R.string.tools_err_open_scanner)) }, // the scanner builds its own PDF
  Tool(
    "workflow", 5, R.string.tools_workflow_title, R.string.tools_workflow_desc, R.string.tools_workflow_cta, R.string.tools_workflow_doing,
    Input.Pdfs, min = 1,
  ) { files, o -> runWorkflow(files, o.get<List<WorkflowStep>>("steps") ?: emptyList()) },
  Tool(
    "merge", 1, R.string.tools_merge_title, R.string.tools_merge_desc, R.string.tools_merge_cta, R.string.tools_merge_doing, Input.Pdfs,
  ) { files, _ -> listOf(Output("merged", merge(files))) },
  Tool(
    "alternate", 1, R.string.tools_alternate_title, R.string.tools_alternate_desc, R.string.tools_alternate_cta, R.string.tools_alternate_doing, Input.Pdfs,
    opts = listOf(OptDef.Toggle("reverse", { str(R.string.tools_opt_reverse_later) }, false)),
  ) { files, o -> listOf(Output("mixed", alternate(files, o.bool("reverse")))) },
  Tool(
    "compress", 4, R.string.tools_compress_title, R.string.tools_compress_desc, R.string.tools_compress_cta, R.string.tools_compress_doing,
    Input.Pdf, opts = listOf(O.squeeze, O.quality, O.target),
    run = one("compressed") { b, o ->
      if (o.str("mode") == "size") compressToSize(b, o.str("targetMB")) else compress(b, o.str("quality").toIntOrNull() ?: 60)
    },
  ),
  Tool(
    "split", 1, R.string.tools_split_title, R.string.tools_split_desc, R.string.tools_split_cta, R.string.tools_split_doing, Input.Pdf,
    opts = listOf(
      seg("mode", R.string.tools_opt_split_into, listOf("every" to R.string.tools_opt_every_page, "ranges" to R.string.tools_opt_custom_ranges), "every"),
      pageList("ranges", R.string.tools_opt_page_ranges, "1-3, 4-6, 7-") { it.str("mode") == "ranges" },
    ),
    run = many { b, o -> split(b, o.str("mode"), o.str("ranges")) },
  ),
  Tool(
    "splitText", 1, R.string.tools_split_text_title, R.string.tools_split_text_desc, R.string.tools_split_text_cta, R.string.tools_split_text_doing,
    Input.Pdf, opts = listOf(text("phrase", R.string.tools_opt_phrase, "", R.string.tools_opt_phrase_hint)),
    run = many { b, o -> splitByText(b, o.str("phrase")) },
  ),
  Tool(
    "splitBookmarks", 1, R.string.tools_split_bookmarks_title, R.string.tools_split_bookmarks_desc, R.string.tools_split_bookmarks_cta,
    R.string.tools_split_bookmarks_doing, Input.Pdf, run = many { b, _ -> splitByBookmarks(b) },
  ),
  Tool(
    "splitHalf", 1, R.string.tools_split_half_title, R.string.tools_split_half_desc, R.string.tools_split_half_cta, R.string.tools_split_half_doing,
    Input.Pdf,
    opts = listOf(
      seg("mode", R.string.tools_opt_how_to_split, listOf("file" to R.string.tools_opt_two_files, "vertical" to R.string.tools_opt_left_right, "horizontal" to R.string.tools_opt_top_bottom), "file"),
    ),
    run = many { b, o -> splitHalf(b, o.str("mode")) },
  ),
  Tool(
    "splitSize", 1, R.string.tools_split_size_title, R.string.tools_split_size_desc, R.string.tools_split_size_cta, R.string.tools_split_size_doing,
    Input.Pdf, opts = listOf(num("maxMB", R.string.tools_opt_max_part_mb, "5", "5")),
    run = many { b, o -> splitBySize(b, o.str("maxMB")) },
  ),
  Tool(
    "organize", 2, R.string.tools_organize_title, R.string.tools_organize_desc, R.string.tools_organize_cta, R.string.tools_organize_doing,
    Input.Pdf, noPreview = true,
  ) { files, o -> listOf(Output("organized", organize(files[0].bytes, o.get<List<PageOrder>>("order") ?: emptyList()))) },
  Tool(
    "rotate", 2, R.string.tools_rotate_title, R.string.tools_rotate_desc, R.string.tools_rotate_cta, R.string.tools_rotate_doing, Input.Pdf,
    opts = listOf(O.angle, pageList("pages", R.string.tools_opt_pages_blank_all, R.string.tools_opt_pages_hint)),
    run = one("rotated") { b, o -> rotate(b, o.str("angle").toIntOrNull() ?: 90, o.str("pages")) },
  ),
  Tool(
    "flip", 2, R.string.tools_flip_title, R.string.tools_flip_desc, R.string.tools_flip_cta, R.string.tools_flip_doing, Input.Pdf,
    opts = listOf(O.axis), run = one("flipped") { b, o -> flip(b, o.str("axis")) },
  ),
  Tool(
    "nup", 2, R.string.tools_nup_title, R.string.tools_nup_desc, R.string.tools_nup_cta, R.string.tools_nup_doing, Input.Pdf,
    opts = listOf(O.perSheet, OptDef.Toggle("lines", { str(R.string.tools_opt_thin_lines) }, false)),
    run = one("n-up") { b, o -> nUp(b, o.str("perSheet"), o.bool("lines")) },
  ),
  Tool(
    "crop", 2, R.string.tools_crop_title, R.string.tools_crop_desc, R.string.tools_crop_cta, R.string.tools_crop_doing, Input.Pdf, opts = CROP_OPTS,
    step = Step(R.string.tools_step_resize_pages, listOf(seg("size", R.string.tools_opt_page_size, SIZES.keys.map { it to it }, "A4")), JsonObject(mapOf("mode" to JsonPrimitive("resize")))),
    run = one("resized") { b, o -> cropResize(b, o.str("mode").ifEmpty { "crop" }, o.str("size").ifEmpty { "A4" }, o.get<Map<String, List<Float>>>("boxes") ?: emptyMap()) },
  ),
  Tool(
    "zip", 1, R.string.tools_zip_title, R.string.tools_zip_desc, R.string.tools_zip_cta, R.string.tools_zip_doing, Input.Pdfs, min = 1, noPreview = true,
  ) { files, _ -> listOf(Output("bundle", zipFiles(files), ext = "zip")) },
  Tool(
    "fillSign", 3, R.string.tools_fill_sign_title, R.string.tools_fill_sign_desc, R.string.tools_fill_sign_cta, R.string.tools_fill_sign_doing,
    Input.Pdf,
    run = one("signed") { b, o ->
      val items = o.get<List<SignItem>>("items") ?: emptyList()
      if (items.isEmpty()) fail(str(R.string.tools_err_add_text_or_picture))
      val images = HashMap<String, ByteArray>()
      for (it in items) {
        if (it.kind != "image" || it.uri in images) continue
        // A resumed draft can point at a picture the OS has since cleared from the cache.
        val f = File(pathOf(it.uri))
        if (!f.exists()) fail(str(R.string.tools_err_picture_gone, it.page + 1))
        images[it.uri] = f.readBytes()
      }
      fillSign(b, items, images)
    },
  ),
  Tool(
    "watermark", 3, R.string.tools_watermark_title, R.string.tools_watermark_desc, R.string.tools_watermark_cta, R.string.tools_watermark_doing,
    Input.Pdf, opts = listOf(O.wmText, O.wmScale, O.opacity),
    run = one("watermarked") { b, o -> watermark(b, o.str("text"), o.str("opacity").toFloatOrNull() ?: 0.2f, o.str("scale").toFloatOrNull() ?: 1f) },
  ),
  Tool(
    "pageNumbers", 3, R.string.tools_page_numbers_title, R.string.tools_page_numbers_desc, R.string.tools_page_numbers_cta, R.string.tools_page_numbers_doing,
    Input.Pdf, opts = listOf(O.numPos, O.numFmt), run = one("numbered") { b, o -> pageNumbers(b, o.str("position"), o.str("format")) },
  ),
  Tool(
    "redact", 3, R.string.tools_redact_title, R.string.tools_redact_desc, R.string.tools_redact_cta, R.string.tools_redact_doing, Input.Pdf,
  ) { files, o ->
    val boxes = o.get<Map<String, List<List<Float>>>>("boxes") ?: emptyMap()
    if (boxes.isEmpty()) fail(str(R.string.tools_err_redact_area))
    listOf(Output("redacted", redactPdf(files[0].bytes, boxes)))
  },
  Tool(
    "ocr", 4, R.string.tools_ocr_title, R.string.tools_ocr_desc, R.string.tools_ocr_cta, R.string.tools_ocr_doing, Input.Pdf,
    run = one("searchable") { b, _ -> ocrPdf(b) },
  ),
  Tool(
    "unlock", 4, R.string.tools_unlock_title, R.string.tools_unlock_desc, R.string.tools_unlock_cta, R.string.tools_unlock_doing, Input.Pdf,
    noPreview = true,
    run = one("unlocked") { b, _ -> removePassword(b) }, // the screen asks for the password when the file is picked
  ),
  Tool(
    "metadata", 3, R.string.tools_metadata_title, R.string.tools_metadata_desc, R.string.tools_metadata_cta, R.string.tools_metadata_doing,
    Input.Pdf, noPreview = true,
  ) { files, o -> listOf(Output("details", writeDetails(files[0].bytes, o.str("title"), o.str("author"), o.str("subject"), o.str("keywords")))) },
  Tool(
    "password", 4, R.string.tools_password_title, R.string.tools_password_desc, R.string.tools_password_cta, R.string.tools_password_doing,
    Input.Pdf,
    noPreview = true, opts = listOf(text("password", R.string.tools_opt_password, "", R.string.tools_opt_password_hint, KeyboardType.Password)),
    run = one("protected") { b, o ->
      val pw = o.str("password")
      if (pw.isEmpty()) fail(str(R.string.tools_err_enter_password))
      setPdfPassword(b, pw) ?: fail(str(R.string.tools_err_already_password))
    },
  ),
)

fun toolById(id: String?) = TOOLS.find { it.id == id }

/** Tools pinned to the top of Home, in the order they were pinned. */
object Pins {
  private val file get() = File(appContext.filesDir, "pinned-tools.txt")
  var ids by mutableStateOf(runCatching { file.readLines().filter { toolById(it) != null } }.getOrDefault(emptyList()))
    private set

  fun toggle(id: String) {
    ids = if (id in ids) ids - id else ids + id
    runCatching { file.writeText(ids.joinToString("\n")) }
  }
}

// ── The tool left unfinished ────────────────────────────────────────────────
// Its picked files and options, kept after going back or the app closing, so it can be reopened as you left it.

@Serializable
data class ToolDraft(val tool: String, val files: List<DraftFile>, val opts: JsonObject)

@Serializable
data class DraftFile(val name: String, @SerialName("uri") val path: String, val size: Long? = null)

object Drafts {
  private val file get() = File(appContext.filesDir, "tool-draft.json") // same file the Expo app used
  var current by mutableStateOf(read())
    private set

  private fun read(): ToolDraft? = try {
    val d = json.decodeFromString<ToolDraft>(file.readText())
    // Device picks live in the cache folder, which the OS may have cleared since.
    val files = d.files.map { it.copy(path = pathOf(it.path)) }.filter { File(it.path).exists() }
    if (files.isEmpty()) null else d.copy(files = files)
  } catch (_: Exception) {
    null
  }

  fun set(d: ToolDraft?) {
    current = d
    try {
      if (d == null) file.delete() else file.writeText(json.encodeToString(d))
    } catch (_: Exception) {} // disk trouble: the draft just won't survive a restart
  }
}

fun Picked.toDraft() = DraftFile(name, path, size)
fun DraftFile.toPicked() = Picked(name, path, size)
