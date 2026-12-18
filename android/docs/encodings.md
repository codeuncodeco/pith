# Encodings on Android

The Mac version offers Unicode plus Notepad2's code pages, converted by Core
Foundation. The Android port (`core/.../TextEncoding.kt`) converts the same
code pages and is tested against what the Mac does (`fixtures/encodings.json`,
checked by `EncodingsTest`), on the desktop JVM and on Android
(`Scripts/android-core-on-device.sh`). The Mac is the reference.

Desktop Java and Android have different charsets: the JVM has its own tables,
Android has ICU's, and neither always agrees with Core Foundation (ICU's DOS
pages move the controls at 0x1A, 0x1C and 0x7F, its Windows pages read the
Mac's undefined bytes as C1 controls, its GBK has the euro sign at 0x80, and
so on). So the port doesn't rely on them where it can help it:

- **Single-byte code pages use the Mac's own tables.**
  `Scripts/make-codepage-tables.swift` asks Core Foundation what each byte of
  each code page reads as, exactly as the Mac version decodes (the byte must
  also write back as itself), and writes `core/.../CodePageTables.kt`: 256
  characters per page, with U+FFFF for the bytes the Mac refuses. Decoding and
  encoding are then table lookups, the same on every runtime. The script also
  checks that every pair of bytes converts as the two bytes do one by one, and
  leaves out a code page where they don't (Mac Arabic and Mac Hebrew). The
  47 tables come to about 12,000 characters, a 22 KB class file.
- **Multi-byte code pages use the platform's charset**, the first of the Java
  and ICU names in `TextEncoding.TABLE` that it has, put right where it is
  known to differ from the Mac: `macDefines` (bytes the charset reads as
  another character: that character is read as the Mac's, and the Mac's is
  written in its place), `macUndefined` (bytes the Mac refuses: the character
  the charset gives for them is refused both ways) and `noPrivateUse`. A
  character the charset writes as bytes it reads as something else (Java's
  windows-31j writes ¥ as a backslash) is refused too.

The result: the port never shows other text than the Mac would for the same
bytes, and never writes bytes the Mac would read differently. Where the Mac
converts something the port refuses, that is a *known difference*, listed
below; it can only make the port refuse a file or a character, never get it
wrong.

Unicode (UTF-8, UTF-16 LE/BE, with and without byte order marks) is done by
hand and is the same everywhere.

## Known differences

The fixtures show none: every case matches on the JVM and on Android. These
are the differences found by comparing the port with the Mac beyond the
fixtures; all are refusals.

- **Characters the Mac writes but reads back as something else.** With
  `allowLossyConversion: false`, Core Foundation still writes some characters
  it has no byte for: Ĳ as "IJ", Œ as "OE", a soft hyphen as nothing, and so on.
  This is in about 115 characters each of ISO-8859-3 and -4, KOI8-U, EBCDIC 037
  and DOS-860, 862, 863, 865 and 869; and in those DOS pages U+001A, U+001C and
  U+007F come back as other controls, in Windows-1255 the C1 controls U+0080–U+009F
  come back as € and the like, in ISO-8859-7 U+02BC and U+02BD come back as
  quotation marks, and in DOS-861 67 characters (Ó, Á, ¡ …) are written as bytes
  the Mac can't read back at all. The port refuses all of them, so the user is
  told which character can't be saved instead of losing it. The same holds for
  the multi-byte pages (Shift-JIS writes ¢ £ ¬ as the full-width forms, GBK
  ¢ £ ¥ …).
- **Shift-JIS (cp932):** the Mac reads the NEC-selected IBM extensions in rows
  ED and EE (373 kanji and symbols); Java and ICU have those characters in rows
  FA to FC, which the Mac lacks, so the port refuses them.
- **GBK (cp936):** the Mac reads 173 codes (A2AB, A3A0, A4F4 …) as Private
  Use Area characters; the port refuses all Private Use characters in GBK, which
  also keeps out the user-defined rows (refused on the Mac).
- **Big5 (cp950):** the Mac reads A2A4–A2A7 as box drawing (═ ╞ ╪ ╡) and
  F9E9–F9EB, F9F9–F9FD, A2CC and A2CE as box drawing or a hanzi followed by
  U+F87F, a marker Java and ICU don't have. Bytes and characters involved are
  refused, so ═ ╞ ╪ ╡ can't be saved in Big5.
- **Korean (cp949):** none beyond one-way characters.
- **GB18030 (cp54936):** none beyond one-way characters (the Mac writes the 18
  private-use characters GB18030-2005 moved out of rows A6, A8 and FE in their
  old two-byte places, which it reads as the new characters).

## The list

"JVM" is the desktop JVM 17 the tests run on, "Android" the API 34 emulator.
"Table" means the Mac's own table, the same everywhere.

| Raw | Label | Converted with | JVM | Android | Notes |
|---|---|---|---|---|---|
| utf8, utf8BOM, utf16LE, utf16BE, utf16LENoBOM, utf16BENoBOM | UTF-8, UTF-16 … | by hand | yes | yes | |
| cp28596 | Arabic (ISO-8859-6) | table | yes | yes | |
| cp10004 | Arabic (Mac) | none | **no** | **no** | Apple's table wraps runs of characters whose direction depends on context in bidi overrides (U+202D, U+202E … U+202C), so bytes don't convert one by one, and no Java or ICU charset does this. |
| cp1256 | Arabic (Windows-1256) | table | yes | yes | The Mac's table is the pre-1998 one: 0x8A 0x8F 0x98 0x9A 0x9F 0xAA 0xC0 0xFF are undefined. |
| cp775 | Baltic (DOS-775) | table | yes | yes | |
| cp28594 | Baltic (ISO-8859-4) | table | yes | yes | One-way characters refused. |
| cp1257 | Baltic (Windows-1257) | table | yes | yes | |
| cp852 | Central European (DOS-852) | table | yes | yes | |
| cp28592 | Central European (ISO-8859-2) | table | yes | yes | The C1 controls 0x80–0x9F are undefined on the Mac. |
| cp10029 | Central European (Mac) | table | yes | yes | |
| cp1250 | Central European (Windows-1250) | table | yes | yes | |
| cp54936 | Chinese Simplified (GB18030) | GB18030 | yes | yes | A3A0 is undefined on the Mac; the four-byte forms of 18 private-use characters, U+FEFF and U+FFFE are refused. |
| cp936 | Chinese Simplified (GBK) | GBK | yes | yes | € is A2E3, as in GB18030 (Android's GBK is Microsoft's table, with € at 0x80 and U+E76C at A2E3: both put right). A892 is ⊕ U+2295, not ♁ U+2641; A8BC and A8BF are ḿ and ǹ, where Java and ICU have private use. No Private Use Area. |
| cp10008 | Chinese Simplified (Mac) | none | **no** | **no** | Apple's GB2312 has its own additions, and maps A1E9 to ¢ where Java's has ￠. |
| cp950 | Chinese Traditional (Big5) | x-windows-950, windows-950 | yes | yes | No € at A3E1, nothing at 0x80, no Private Use Area. A1F3 is ☉ U+2609, not ⊙ U+2299. See the known differences. |
| cp10002 | Chinese Traditional (Mac) | none | **no** | **no** | Apple's Big5 has its own additions; Java's Big5 has the ETEN rows (kana and more) that the Mac lacks. |
| cp10082 | Croatian (Mac) | table | yes | yes | Apple's table: € at 0xDB, Ω U+03A9 at 0xBD. |
| cp866 | Cyrillic (DOS-866) | table | yes | yes | |
| cp28595 | Cyrillic (ISO-8859-5) | table | yes | yes | |
| cp20866 | Cyrillic (KOI8-R) | table | yes | yes | • U+2022 at 0x95, where Java has ∙ U+2219. |
| cp21866 | Cyrillic (KOI8-U) | table | yes | yes | One-way characters refused. |
| cp10007 | Cyrillic (Mac) | table | yes | yes | Ґ ґ € at 0xA2 0xB6 0xFF. |
| cp1251 | Cyrillic (Windows-1251) | table | yes | yes | |
| cp28603 | Estonian (ISO-8859-13) | table | yes | yes | ´ U+00B4 at 0xFF, where Java has ’ U+2019. |
| cp863 | French Canadian (DOS-863) | table | yes | yes | 0x1A 0x1C 0x7F undefined on the Mac (as in DOS-860, 862, 865 and 869); μ U+03BC at 0xE6. One-way characters refused. |
| cp737 | Greek (DOS-737) | table | yes | yes | |
| cp28597 | Greek (ISO-8859-7) | table | yes | yes | The 1987 table: 0xA4 0xA5 0xAA (€ ₯ ͺ, added in 2003) undefined, and 0xAE 0xD2 0xFF. One-way characters refused. |
| cp10006 | Greek (Mac) | table | yes | yes | € · and a soft hyphen at 0x9C 0xAF 0xFF. |
| cp1253 | Greek (Windows-1253) | table | yes | yes | |
| cp869 | Greek, Modern (DOS-869) | table | yes | yes | 0x1A 0x1C 0x7F undefined. One-way characters refused. |
| cp862 | Hebrew (DOS-862) | table | yes | yes | 0x1A 0x1C 0x7F undefined; μ at 0xE6. One-way characters refused. |
| cp28598 | Hebrew (ISO-8859-8) | table | yes | yes | No LRM and RLM at 0xFD 0xFE (1999 additions). |
| cp10005 | Hebrew (Mac) | none | **no** | **no** | As Mac Arabic: bidi overrides. |
| cp1255 | Hebrew (Windows-1255) | table | yes | yes | One-way characters (the C1 controls) refused. |
| cp37 | IBM EBCDIC (US-Canada) | table | yes | yes | LF is 0x25 and NEL 0x15 (Java's IBM037 has them the other way round). One-way characters refused. |
| cp861 | Icelandic (DOS-861) | table | yes | yes | The Mac reads 67 bytes (0x80 0x83 … 0xFC) as characters it then writes elsewhere, so it refuses files that hold them; so does the port. |
| cp10079 | Icelandic (Mac) | table | yes | yes | As Mac Croatian. |
| cp10001 | Japanese (Mac) | none | **no** | **no** | Apple's Shift_JIS has its own additions in places Java's tables use differently. |
| cp932 | Japanese (Shift-JIS) | windows-31j, MS932 | yes | yes | No IBM extensions in rows FA40–FC4B (refused). ICU's table (Android's) moves the controls at 0x1A 0x1C 0x7F: put right. |
| cp10003 | Korean (Mac) | none | **no** | **no** | Apple's EUC-KR has its own additions and differs from Java's. |
| cp949 | Korean (Windows-949) | x-windows-949, windows-949 | yes | yes | No € at A2E6 or ® at A2E7 (1998 additions), no user-defined row FE, nothing at 0x80 or 0xFF (ICU has U+0080 and U+F8F7 there). |
| cp28593 | Latin 3 (ISO-8859-3) | table | yes | yes | One-way characters refused. |
| cp28605 | Latin 9 (ISO-8859-15) | table | yes | yes | |
| cp865 | Nordic (DOS-865) | table | yes | yes | 0x1A 0x1C 0x7F undefined. One-way characters refused. |
| cp437 | OEM United States (DOS-437) | table | yes | yes | |
| cp860 | Portuguese (DOS-860) | table | yes | yes | 0x1A 0x1C 0x7F undefined. One-way characters refused. |
| cp10010 | Romanian (Mac) | table | yes | yes | As Mac Croatian, and Ș ș Ț ț (comma below) at 0xAF 0xBF 0xDE 0xDF. |
| cp10021 | Thai (Mac) | table | yes | yes | |
| cp874 | Thai (Windows-874) | table | yes | yes | |
| cp857 | Turkish (DOS-857) | table | yes | yes | 0xD5 0xE7 0xF2 undefined. |
| cp28599 | Turkish (ISO-8859-9) | table | yes | yes | |
| cp10081 | Turkish (Mac) | table | yes | yes | Ω U+03A9 at 0xBD, U+F8A0 at 0xF5. |
| cp1254 | Turkish (Windows-1254) | table | yes | yes | |
| cp10017 | Ukrainian (Mac) | table | yes | yes | € at 0xFF. |
| cp1258 | Vietnamese (Windows-1258) | table | yes | yes | |
| cp850 | Western European (DOS-850) | table | yes | yes | |
| latin1 | Western European (ISO-8859-1) | table | yes | yes | |
| macRoman | Western European (Mac) | table | yes | yes | |
| windows1252 | Western European (Windows-1252) | table | yes | yes | |

On both the desktop JVM and Android: 6 Unicode encodings and 52 code pages
are offered; 6 code pages are left out (cp10004, cp10005, cp10008, cp10002,
cp10001, cp10003).

Per encoding, the fixtures decode a string of all 256 byte values and 30
random byte strings, and encode 15 sample strings. The single-byte tables are
the Mac's for every byte. The multi-byte pages were also compared with the Mac
for every one- and two-byte code and every character in the Basic
Multilingual Plane, on the JVM and on Android; the differences that showed
are the ones put right above or listed as known differences.

To regenerate the tables after a macOS update, run
`swift Scripts/make-codepage-tables.swift` from the repository root; it prints
each page's undefined bytes and one-way characters.

## Names

`TextEncoding.named` follows the Mac: Notepad2's alias lists first, then each
code page's IANA name and its `cpNNN`, `windows-NNNN` and `ibmNNN` forms, then
Java's own aliases for the code page's Java charsets, where the platform has
them (such as `latin2` or `csKOI8R`). The
Mac uses Core Foundation's IANA table for that last step, so a rare alias can
be known on one side only; every name in the fixtures agrees.
