package com.sammyi57.pdftools

import android.graphics.PointF
import android.graphics.RectF
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.pdf.ExperimentalPdfApi
import androidx.pdf.PdfPoint
import androidx.pdf.compose.PdfViewerState
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDBorderStyleDictionary
import java.io.File
import java.util.Calendar

// Markup in the viewer, as in Acrobat: highlight, underline or strike through selected text, and draw with a pen. Marks
// wait on screen until saved, then go into the PDF as real annotations, so every PDF app shows (and can remove) them.
// Positions are page points from the top-left, as the viewer reports them.
// ponytail: rotated pages aren't mapped yet (marks land unrotated); handle /Rotate when someone hits it.

enum class MarkKind(@StringRes val labelRes: Int, val glyph: Int, val subtype: String) {
  Highlight(R.string.tools_mark_highlight, I.marker, PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT),
  Underline(R.string.tools_mark_underline, I.formatUnderline, PDAnnotationTextMarkup.SUB_TYPE_UNDERLINE),
  Strike(R.string.tools_mark_strike, I.formatStrikethrough, PDAnnotationTextMarkup.SUB_TYPE_STRIKEOUT),
}

sealed interface Mark { val page: Int; val color: Int }
data class TextMark(val kind: MarkKind, override val page: Int, val rects: List<RectF>, override val color: Int) : Mark
data class InkMark(override val page: Int, val points: List<PointF>, override val color: Int) : Mark

/** Ink colours: the usual pen set. Highlights use their own marker yellow. */
val INKS = listOf(0xFF1B1B1B.toInt(), 0xFFE53935.toInt(), 0xFF1E63D6.toInt(), 0xFF1B9E4B.toInt(), 0xFFFF5C34.toInt())
const val HIGHLIGHT = 0xFFFFD54F.toInt()
private const val INK_WIDTH = 2f // points

/** The marks not yet saved, drawn over the pages, following scroll and zoom; plus the stroke being drawn. */
@OptIn(ExperimentalPdfApi::class)
@Composable
fun MarksOverlay(state: PdfViewerState, marks: List<Mark>, live: InkMark?) {
  Canvas(Modifier.fillMaxSize()) {
    state.zoom; state.firstVisiblePageOffset // read so the marks follow scrolling and zooming
    fun at(page: Int, x: Float, y: Float) = state.pdfPointToVisibleOffset(PdfPoint(page, x, y))
    fun ink(m: InkMark) {
      val pts = m.points.mapNotNull { at(m.page, it.x, it.y) }
      if (pts.size < 2) return
      val o = at(m.page, 0f, 0f) ?: return
      val scale = ((at(m.page, 100f, 0f)?.x ?: (o.x + 100f)) - o.x) / 100f // screen pixels per page point
      val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
      drawPath(path, Color(m.color), style = Stroke(INK_WIDTH * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    for (m in marks + listOfNotNull(live)) when (m) {
      is InkMark -> ink(m)
      is TextMark -> m.rects.forEach { r ->
        val a = at(m.page, r.left, minOf(r.top, r.bottom)) ?: return@forEach
        val b = at(m.page, r.right, maxOf(r.top, r.bottom)) ?: return@forEach
        val w = 1.6.dp.toPx()
        when (m.kind) {
          MarkKind.Highlight -> drawRect(Color(m.color).copy(alpha = 0.4f), a, Size(b.x - a.x, b.y - a.y))
          MarkKind.Underline -> drawLine(Color(m.color), Offset(a.x, b.y), b, w)
          MarkKind.Strike -> drawLine(Color(m.color), Offset(a.x, (a.y + b.y) / 2), Offset(b.x, (a.y + b.y) / 2), w)
        }
      }
    }
  }
}

/** Catches pen strokes while the pen is on (the page doesn't scroll then). */
@OptIn(ExperimentalPdfApi::class)
fun Modifier.penInput(state: PdfViewerState, color: Int, onLive: (InkMark?) -> Unit, onDone: (InkMark) -> Unit): Modifier = pointerInput(color) {
  var page = -1
  val pts = ArrayList<PointF>()
  detectDragGestures(
    onDragStart = { o ->
      pts.clear()
      val p = state.visibleOffsetToPdfPoint(o)
      page = p?.pageNum ?: -1
      if (p != null) pts += PointF(p.x, p.y)
    },
    onDrag = { change, _ ->
      val p = state.visibleOffsetToPdfPoint(change.position)
      if (p != null && p.pageNum == page) {
        pts += PointF(p.x, p.y)
        onLive(InkMark(page, pts.toList(), color))
      }
    },
    onDragEnd = { if (page >= 0 && pts.size > 1) onDone(InkMark(page, pts.toList(), color)); onLive(null) },
    onDragCancel = { onLive(null) },
  )
}

/** The markup bar: the text tools (for the current selection), the pen and its colours. */
@Composable
fun MarkupBar(hasSelection: Boolean, pen: Boolean, color: Int, onMark: (MarkKind) -> Unit, onPen: () -> Unit, onColor: (Int) -> Unit) {
  Column(Modifier.background(c.panel.copy(alpha = 0.95f), androidx.compose.foundation.shape.RoundedCornerShape(Radius.card)).padding(6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      MarkKind.entries.forEach { k -> IconBtn(k.glyph, 22.dp, if (hasSelection) c.onPanel else c.onPanel.copy(alpha = 0.35f), stringResource(k.labelRes), enabled = hasSelection) { onMark(k) } }
      Box(Modifier.padding(horizontal = 4.dp).size(1.dp, 24.dp).background(c.onPanel.copy(alpha = 0.2f)))
      Box(Modifier.background(if (pen) c.accent else Color.Transparent, CircleShape)) { IconBtn(I.draw, 22.dp, if (pen) c.onAccent else c.onPanel, stringResource(if (pen) R.string.tools_mark_stop_drawing else R.string.tools_mark_draw)) { onPen() } }
    }
    if (pen) Row(
      Modifier.padding(top = 4.dp, start = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      val penColour = stringResource(R.string.tools_mark_pen_colour)
      INKS.forEach { ink ->
        Box(
          Modifier.size(24.dp).tap(shape = CircleShape, scaleTo = 0.85f, label = penColour) { onColor(ink) }.background(Color(ink), CircleShape)
            .border(if (ink == color) 2.5.dp else 1.dp, if (ink == color) c.onPanel else c.onPanel.copy(alpha = 0.3f), CircleShape),
        )
      }
    }
  }
}

/** Writes the marks into the PDF as annotations, with appearances, so they show in any viewer. */
fun writeMarks(src: File, password: String?, marks: List<Mark>, out: File) {
  PDDocument.load(src, password ?: "").use { doc ->
    doc.isAllSecurityToBeRemoved = doc.isEncrypted // the copy is saved unlocked, as every tool here does
    for (m in marks) {
      val page = doc.getPage(m.page)
      val box = page.cropBox
      fun x(v: Float) = box.lowerLeftX + v
      fun y(v: Float) = box.upperRightY - v
      val rgb = PDColor(floatArrayOf(((m.color shr 16) and 0xFF) / 255f, ((m.color shr 8) and 0xFF) / 255f, (m.color and 0xFF) / 255f), PDDeviceRGB.INSTANCE)
      val a = when (m) {
        is TextMark -> PDAnnotationTextMarkup(m.kind.subtype).apply {
          quadPoints = m.rects.flatMap { r ->
            val top = y(minOf(r.top, r.bottom))
            val bottom = y(maxOf(r.top, r.bottom))
            listOf(x(r.left), top, x(r.right), top, x(r.left), bottom, x(r.right), bottom)
          }.toFloatArray()
          val xs = m.rects.flatMap { listOf(x(it.left), x(it.right)) }
          val ys = m.rects.flatMap { listOf(y(it.top), y(it.bottom)) }
          rectangle = PDRectangle(xs.min() - 1, ys.min() - 1, xs.max() - xs.min() + 2, ys.max() - ys.min() + 2)
        }
        is InkMark -> PDAnnotationMarkup().apply {
          cosObject.setName(COSName.SUBTYPE, PDAnnotationMarkup.SUB_TYPE_INK)
          inkList = arrayOf(m.points.flatMap { listOf(x(it.x), y(it.y)) }.toFloatArray())
          borderStyle = PDBorderStyleDictionary().apply { width = INK_WIDTH }
          val xs = m.points.map { x(it.x) }
          val ys = m.points.map { y(it.y) }
          rectangle = PDRectangle(xs.min() - INK_WIDTH, ys.min() - INK_WIDTH, xs.max() - xs.min() + 2 * INK_WIDTH, ys.max() - ys.min() + 2 * INK_WIDTH)
        }
      }
      a.color = rgb
      a.isPrinted = true
      a.setCreationDate(Calendar.getInstance())
      a.titlePopup = "PDF Tools"
      page.annotations = page.annotations.apply { add(a) } // set back: a page with no /Annots yet gets a detached list
      a.constructAppearances(doc)
    }
    doc.save(out)
  }
}
