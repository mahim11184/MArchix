package dev.mahim.marchix

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.PDFRenderer
import org.apache.pdfbox.text.PDFTextStripper
import java.awt.image.BufferedImage
import java.io.IOException
import java.nio.file.Path

object MediaToolkit {
    fun renderPdfFirstPage(path: Path): BufferedImage =
        PDDocument.load(path.toFile()).use { document ->
            if (document.numberOfPages == 0) throw IOException("This PDF has no pages.")
            PDFRenderer(document).renderImage(0, 1.25f)
        }

    fun readPdfText(path: Path, maxCharacters: Int = 12000): String =
        PDDocument.load(path.toFile()).use { document ->
            PDFTextStripper().getText(document).take(maxCharacters)
        }
}
