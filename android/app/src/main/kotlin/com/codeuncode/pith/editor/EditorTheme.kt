package com.codeuncode.pith.editor

/**
 * The editor's colours, the same as the Mac version's defaults, so text looks
 * the same on both. Bars and menus around the editor follow Material instead.
 */
class EditorTheme(
    val text: Int, val background: Int, val currentLine: Int,
    val gutterText: Int, val gutterCurrent: Int, val separator: Int,
    val selection: Int, val caret: Int, val handle: Int,
    val findMatch: Int, val brace: Int, val badBrace: Int, val longLine: Int,
    /** Indexed by TokenKind: keyword, type, string, number, comment, tag, attribute, property, preprocessor, escape. */
    val tokens: IntArray,
) {
    companion object {
        private fun c(rgb: Int) = 0xFF000000.toInt() or rgb

        val light = EditorTheme(
            text = c(0x24262B), background = c(0xFFFFFF), currentLine = c(0xF3F5F8),
            gutterText = c(0x6F737B), gutterCurrent = c(0x24262B), separator = c(0xE4E6EA),
            selection = c(0xC6DAFB), caret = c(0x2F6FEB), handle = c(0x2F6FEB),
            findMatch = c(0xFCE8A6), brace = c(0xC8DAFA), badBrace = c(0xF9D3D3), longLine = c(0xE2E4E8),
            tokens = intArrayOf(c(0x8A3FA0), c(0x1F6F8B), c(0x2E7D4F), c(0xA8501A), c(0x687080),
                c(0x2459B3), c(0x96570B), c(0x2459B3), c(0xA33A5B), c(0xA8501A)),
        )

        val dark = EditorTheme(
            text = c(0xD9DBE0), background = c(0x1C1D20), currentLine = c(0x26282C),
            gutterText = c(0x8A8E96), gutterCurrent = c(0xE6E7EA), separator = c(0x303237),
            selection = c(0x34497A), caret = c(0x86AEF0), handle = c(0x86AEF0),
            findMatch = c(0x5A4813), brace = c(0x34497A), badBrace = c(0x642A2A), longLine = c(0x34363B),
            tokens = intArrayOf(c(0xC792DE), c(0x7CC4D8), c(0x93CBA0), c(0xE5A872), c(0x8B919C),
                c(0x86AEF0), c(0xDDBB78), c(0x86AEF0), c(0xE793AC), c(0xE5A872)),
        )
    }
}
