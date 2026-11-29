package com.msa.lola.work

fun main() {
    var n = 0
    fun test(name: String, block: () -> Unit) { block(); println("PASS $name"); n++ }
    test("case-insensitive image name") { check(OcrImportPolicy.kind("photo.JPG", null) == OcrImportPolicy.Kind.IMAGE) }
    test("PDF by MIME") { check(OcrImportPolicy.kind("unknown", "application/pdf") == OcrImportPolicy.Kind.PDF) }
    test("ordinary text stays in text importer") { check(OcrImportPolicy.kind("notes.txt", "text/plain") == null) }
    test("conflicting formats rejected") { check(runCatching { OcrImportPolicy.kind("file.pdf", "image/png") }.isFailure) }
    test("bounded landscape") { check(OcrImportPolicy.dimensions(10000, 5000) == (2048 to 1024)) }
    test("bounded extreme portrait") { check(OcrImportPolicy.dimensions(1, Int.MAX_VALUE) == (1 to 2048)) }
    test("small image not upscaled") { check(OcrImportPolicy.dimensions(100, 200) == (100 to 200)) }
    test("invalid dimensions") { check(runCatching { OcrImportPolicy.dimensions(0, 10) }.isFailure) }
    test("source name sanitized") { check(OcrImportPolicy.label("a\nb.pdf") == "a b.pdf.ocr.txt") }
    test("page evidence preserved") { val t=OcrImportPolicy.text(listOf("one\ntwo", "three"), 2); check(t.contains("[OCR page 1] two") && t.contains("[OCR page 2] three")) }
    test("page cap disclosed") { check(OcrImportPolicy.text(List(8){"sample"}, 40).contains("scanned 8 of 40 pages")) }
    test("partial failed scan rejected") { check(runCatching { OcrImportPolicy.text(listOf("one"), 2) }.isFailure) }
    test("empty recognition rejected") { check(runCatching { OcrImportPolicy.text(listOf(" "), 1) }.isFailure) }
    test("UTF8 budget enforced") { check(runCatching { OcrImportPolicy.text(listOf("界".repeat(400000)), 1) }.isFailure) }
    println("$n/14 OCR policy checks passed")
}
