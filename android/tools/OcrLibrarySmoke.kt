package com.msa.lola.work

import java.nio.file.Files

fun main() {
    val root = Files.createTempDirectory("ocr-library-test").toFile()
    try {
        val library = OfflineFileLibrary(root)
        val body = OcrImportPolicy.text(listOf("first page", "x".repeat(600) + " uniquevalve"), 2)
        val name = OcrImportPolicy.label("manual.pdf")
        check(library.add(name, body.byteInputStream()))
        println("PASS import OCR text")
        check(!library.add(name, body.byteInputStream()))
        println("PASS duplicate OCR import")
        val hits = library.search("uniquevalve")
        check(hits.single().source == name && hits.single().text.startsWith("[OCR page 2] "))
        println("PASS distant hit retains page attribution")
        check(OfflineFileLibrary.evidence(hits).contains("uniquevalve"))
        println("PASS evidence includes matching term")
        check(library.clear() == 1 && library.search("uniquevalve").isEmpty())
        println("PASS clear removes OCR private copy")
        println("5/5 OCR library checks passed")
    } finally { root.deleteRecursively() }
}
