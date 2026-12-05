package com.sammyi57.pdftools

import android.graphics.PointF
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

// Viewer markup saved into a PDF: real annotations with appearances, placed where they were drawn.
@RunWith(AndroidJUnit4::class)
class MarkupTest {
  @Before
  fun setUp() {
    appContext = InstrumentationRegistry.getInstrumentation().targetContext
    PDFBoxResourceLoader.init(appContext)
  }

  @Test
  fun marksBecomeAnnotations() {
    val src = File(appContext.cacheDir, "markup-src.pdf")
    val out = File(appContext.cacheDir, "markup-out.pdf")
    PDDocument().use { it.addPage(PDPage(PDRectangle.A4)); it.addPage(PDPage(PDRectangle.A4)); it.save(src) }
    writeMarks(
      src, null,
      listOf(
        TextMark(MarkKind.Highlight, 0, listOf(RectF(100f, 100f, 300f, 120f)), HIGHLIGHT),
        TextMark(MarkKind.Strike, 1, listOf(RectF(50f, 200f, 150f, 214f)), INKS[1]),
        InkMark(1, listOf(PointF(10f, 10f), PointF(60f, 40f), PointF(90f, 90f)), INKS[0]),
      ),
      out,
    )
    PDDocument.load(out).use { doc ->
      val first = doc.getPage(0).annotations
      assertEquals(1, first.size)
      val hl = first[0] as PDAnnotationTextMarkup
      assertEquals(PDAnnotationTextMarkup.SUB_TYPE_HIGHLIGHT, hl.subtype)
      assertNotNull(hl.appearance) // drawn by any viewer, not just ones that build their own
      // Top-left page points flip to PDF's bottom-left: y 100..120 on an 842pt page is 722..742.
      assertEquals(742f, hl.quadPoints[1], 0.5f)
      assertEquals(722f, hl.quadPoints[5], 0.5f)
      assertEquals(listOf("StrikeOut", "Ink"), doc.getPage(1).annotations.map { it.subtype })
    }
  }
}
