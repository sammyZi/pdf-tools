package com.sammyi57.pdftools

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import java.io.File
import java.io.FileOutputStream

// Being the phone's PDF app: becoming the default, running any tool on the PDF that's open, printing it.

/** Which app opens PDFs when one is tapped. Android lets only the user choose it ("Always" in the app picker). */
object DefaultPdf {
  sealed interface Holder {
    data object Us : Holder
    data object Nobody : Holder // the phone asks every time
    data class Other(val pkg: String, val label: String) : Holder
  }

  fun holder(): Holder {
    val pm = appContext.packageManager
    val probe = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://${appContext.packageName}.files/cache/x.pdf"), "application/pdf")
    val pkg = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    return when (pkg) {
      appContext.packageName -> Holder.Us
      null, "android" -> Holder.Nobody // "android" is the app picker itself
      else -> Holder.Other(pkg, runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg))
    }
  }

  /**
   * Opens a small PDF the way any app would. With no default set, the phone shows its app picker: choosing PDF Tools
   * and "Always" makes it the default, and the PDF then opens in our viewer.
   */
  fun ask() {
    val act = hostActivity ?: return
    val f = sample()
    act.startActivity(Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(FileProvider.getUriForFile(appContext, "${appContext.packageName}.files", f), "application/pdf")
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    })
  }

  /** Another app is the default: its settings page, where "Open by default → Clear defaults" frees PDFs up. */
  fun openSettingsOf(pkg: String) {
    hostActivity?.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
  }

  private fun sample(): File {
    val f = File(appContext.cacheDir, "Welcome to PDF Tools.pdf")
    if (f.exists()) return f
    PDDocument().use { d ->
      val page = PDPage(PDRectangle.A4)
      d.addPage(page)
      PDPageContentStream(d, page).use { s ->
        s.beginText(); s.setFont(PDType1Font.HELVETICA_BOLD, 24f); s.newLineAtOffset(56f, 740f); s.showText("PDF Tools opens your PDFs now"); s.endText()
        s.beginText(); s.setFont(PDType1Font.HELVETICA, 13f); s.newLineAtOffset(56f, 712f)
        s.showText("Tap the toolbox at the top of any PDF to merge, sign, compress, protect and more."); s.endText()
      }
      d.save(f)
    }
    return f
  }
}

/** Settings → Default PDF app: says who opens PDFs now, and gets PDF Tools chosen. */
@Composable
fun DefaultPdfRow() {
  var holder by remember { mutableStateOf(DefaultPdf.holder()) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { holder = DefaultPdf.holder() } // back from the picker or settings
  var other by remember { mutableStateOf<DefaultPdf.Holder.Other?>(null) }
  val h = holder
  ListRow(
    stringResource(R.string.app_default_pdf), first = true, lead = { Lead(I.filePdfBox) }, value = if (h == DefaultPdf.Holder.Us) "PDF Tools" else null,
    subtitle = when (h) {
      DefaultPdf.Holder.Us -> stringResource(R.string.app_default_pdf_us)
      DefaultPdf.Holder.Nobody -> stringResource(R.string.app_default_pdf_nobody)
      is DefaultPdf.Holder.Other -> stringResource(R.string.app_default_pdf_other, h.label)
    },
    onClick = when (h) {
      DefaultPdf.Holder.Us -> null
      DefaultPdf.Holder.Nobody -> ({ DefaultPdf.ask() })
      is DefaultPdf.Holder.Other -> ({ other = h })
    },
  )
  other?.let { o ->
    AppDialog({ other = null }, stringResource(R.string.app_default_pdf_switch_title, o.label), stringResource(R.string.app_default_pdf_switch_message, o.label)) {
      Btn(stringResource(R.string.app_default_pdf_open_settings, o.label), Modifier.fillMaxWidth().padding(top = 18.dp), I.openInNew) { other = null; DefaultPdf.openSettingsOf(o.pkg) }
    }
  }
}

/** Opens a tool with this PDF already picked, as if it had been chosen in the tool. */
fun Nav.toolWith(id: String, path: String, name: String) {
  val t = toolById(id) ?: return
  Drafts.set(ToolDraft(t.id, listOf(DraftFile(name, path, File(path).length())), defaults(t.opts)))
  tool(t.id, resume = true)
}

/** Tools that take one or more PDFs, for the viewer's Tools sheet. */
fun pdfTools() = TOOLS.filter { it.input != Input.Images }

/** The system print dialog for a PDF: save as PDF, or any printer the phone knows. */
fun printPdf(path: String, name: String) {
  val act = hostActivity ?: return
  val pm = act.getSystemService(PrintManager::class.java) ?: return
  pm.print(stem(name), object : PrintDocumentAdapter() {
    override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, cb: LayoutResultCallback, extras: Bundle?) {
      if (cancel.isCanceled) return cb.onLayoutCancelled()
      cb.onLayoutFinished(PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), old != new)
    }

    override fun onWrite(pages: Array<out PageRange>, dest: ParcelFileDescriptor, cancel: CancellationSignal, cb: WriteResultCallback) {
      try {
        File(path).inputStream().use { input -> FileOutputStream(dest.fileDescriptor).use { input.copyTo(it) } }
        cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
      } catch (e: Exception) {
        cb.onWriteFailed(e.message)
      }
    }
  }, null)
}
