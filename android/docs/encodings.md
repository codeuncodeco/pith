# Encodings on Android

The Mac version offers Unicode plus Notepad2's code pages, converted by Core
Foundation. The Android port (`core/.../TextEncoding.kt`) converts the same
code pages with `java.nio.charset`, and is tested against what the Mac does
(`fixtures/encodings.json`, checked by `EncodingsTest`).

The desktop JVM and Android have different charsets: the JVM has its own
tables, Android has ICU's, and neither always agrees with Core Foundation.
So each code page in `TextEncoding.TABLE` says:

- **Java charsets to try**, in order: the desktop JVM's name, then the ICU
  name Android may know it by. The first one the platform has is used.
- **Required conversions**: a charset that doesn't do these exactly as the
  Mac is not used, and the code page is left out of the list on that
  platform. Used for line breaks in EBCDIC and the euro sign in GBK.
- **The Mac's table where vendor tables differ**: bytes the Mac leaves
  undefined, and bytes the Mac reads as a particular character. Whatever the
  platform's charset gives for those bytes instead is *refused*: decoding
  bytes that hold it fails, and encoding text that holds it fails (the user
  is told which character can't be saved). The refused characters are worked
  out at run time from the charset in use, so the same facts protect the JVM
  and Android.
- **No Private Use Area**: for code pages where the Mac maps nothing to
  U+E000–U+F8FF, text or bytes that would involve it are refused.

The result: the port never shows other text than the Mac would for the same
bytes, and never writes bytes the Mac would read differently. Where the Mac
converts something the port refuses, that is a *known difference*, named one
by one in `EncodingsTest.knownDifferences` and below. A code page whose
differences can't be pinned down this way is left out.

Unicode (UTF-8, UTF-16 LE/BE, with and without byte order marks) is done by
hand and is the same everywhere. Windows-1252 and ISO-8859-1 match the Mac
exactly and are in every Java runtime, so detection always has its fallbacks.

## The list

"JVM" is the desktop JVM 17 the tests run on. "Android" is still to be
confirmed on an emulator (see the end).

| Raw | Label | Java charset (JVM, then ICU) | JVM | Mac table facts, and known differences |
|---|---|---|---|---|
| utf8, utf8BOM, utf16LE, utf16BE, utf16LENoBOM, utf16BENoBOM | UTF-8, UTF-16 … | none (done by hand) | yes | Exact. |
| cp28596 | Arabic (ISO-8859-6) | ISO-8859-6 | yes | Exact. |
| cp10004 | Arabic (Mac) | none | **no** | Apple's table wraps characters whose direction depends on context in bidi overrides (U+202D, U+202E … U+202C); no Java or ICU charset does this. |
| cp1256 | Arabic (Windows-1256) | windows-1256 | yes | The Mac has the pre-1998 table: 0x88 0x8A 0x8F 0x98 0x9A 0x9F 0xAA 0xC0 0xFF are undefined, so ˆ ٹ ڈ ک ڑ ں ھ ہ ے are refused (the bytes the fixtures don't reach are inferred from the same revision). 0x81 0x8D 0x90 are defined on the Mac. |
| cp775 | Baltic (DOS-775) | IBM775 | yes | Exact. |
| cp28594 | Baltic (ISO-8859-4) | ISO-8859-4 | yes | Exact. |
| cp1257 | Baltic (Windows-1257) | windows-1257 | yes | Exact. |
| cp852 | Central European (DOS-852) | IBM852 | yes | Exact. |
| cp28592 | Central European (ISO-8859-2) | ISO-8859-2 | yes | The Mac leaves the C1 controls 0x80–0x9F undefined; U+0080–U+009F are refused. |
| cp10029 | Central European (Mac) | x-MacCentralEurope, x-mac-centraleurroman | yes | Exact. |
| cp1250 | Central European (Windows-1250) | windows-1250 | yes | Exact. |
| cp54936 | Chinese Simplified (GB18030) | GB18030 | yes | Exact. |
| cp936 | Chinese Simplified (GBK) | GBK | yes | Required: € is A2E3 (as in GB18030). Microsoft's table, which Android's GBK may be, has it at 0x80 and then isn't used. No Private Use Area (the user-defined rows). |
| cp10008 | Chinese Simplified (Mac) | none | **no** | Apple's GB2312 has its own additions, and maps A1E9 to ¢ where Java's has ￠. |
| cp950 | Chinese Traditional (Big5) | x-windows-950, windows-950 | yes | The Mac has no € at A3E1 (refused), and no Private Use Area (the user-defined rows). |
| cp10002 | Chinese Traditional (Mac) | none | **no** | Apple's Big5 has its own additions; Java's Big5 has the ETEN rows (kana and more) that the Mac lacks. |
| cp10082 | Croatian (Mac) | x-MacCroatian, x-mac-croatian | yes | The Mac has € at 0xDB and Ω U+03A9 at 0xBD; Java has ¤ and Ω U+2126 (refused). **Known difference**: the Mac reads 0xBD and 0xDB and writes €; the port refuses them. |
| cp866 | Cyrillic (DOS-866) | IBM866 | yes | Exact. |
| cp28595 | Cyrillic (ISO-8859-5) | ISO-8859-5 | yes | Exact. |
| cp20866 | Cyrillic (KOI8-R) | KOI8-R | yes | The Mac has • U+2022 at 0x95; Java has ∙ U+2219 (refused). **Known difference**: the Mac reads 0x95; the port refuses it. |
| cp21866 | Cyrillic (KOI8-U) | KOI8-U | yes | Exact. |
| cp10007 | Cyrillic (Mac) | x-MacCyrillic, x-mac-cyrillic | yes | The Mac has Ґ ґ € at 0xA2 0xB6 0xFF; Java has ¢ ∂ ¤ (refused). **Known difference**: the Mac reads those bytes and writes €; the port refuses them. |
| cp1251 | Cyrillic (Windows-1251) | windows-1251 | yes | Exact. |
| cp28603 | Estonian (ISO-8859-13) | ISO-8859-13 | yes | The Mac has ´ U+00B4 at 0xFF; Java has ’ U+2019 (refused). **Known difference**: the Mac reads 0xFF; the port refuses it. |
| cp863 | French Canadian (DOS-863) | IBM863 | yes | The Mac leaves 0x1A 0x1C 0x7F undefined (those controls are refused) and has μ U+03BC at 0xE6, where Java has µ U+00B5 (refused). **Known difference**: the Mac reads 0xE6; the port refuses it. |
| cp737 | Greek (DOS-737) | x-IBM737, IBM737 | yes | Exact. |
| cp28597 | Greek (ISO-8859-7) | ISO-8859-7 | yes | The Mac has the 1987 table: 0xA4 0xA5 0xAA (€ ₯ ͺ, added in 2003) are undefined and refused. |
| cp10006 | Greek (Mac) | x-MacGreek, x-mac-greek | yes | The Mac has € · and a soft hyphen at 0x9C 0xAF 0xFF; Java has a soft hyphen, ΄ U+0387 and nothing (the soft hyphen and ΄ are refused). **Known difference**: the Mac reads those bytes and writes €; the port refuses them. |
| cp1253 | Greek (Windows-1253) | windows-1253 | yes | Exact. |
| cp869 | Greek, Modern (DOS-869) | IBM869 | yes | 0x1A 0x1C 0x7F undefined on the Mac, as in its other DOS tables. |
| cp862 | Hebrew (DOS-862) | IBM862 | yes | As DOS-863: 0x1A 0x1C 0x7F undefined; μ at 0xE6. **Known difference**: the Mac reads 0xE6; the port refuses it. |
| cp28598 | Hebrew (ISO-8859-8) | ISO-8859-8 | yes | The Mac lacks LRM and RLM at 0xFD 0xFE (1999 additions), so they're refused. |
| cp10005 | Hebrew (Mac) | none | **no** | As Mac Arabic: bidi overrides. |
| cp1255 | Hebrew (Windows-1255) | windows-1255 | yes | Exact. |
| cp37 | IBM EBCDIC (US-Canada) | IBM037 | **no** | Required: LF is 0x25 and NEL 0x15. Java's IBM037 has them the other way round, so every line break would be written differently. ICU's ibm-37 may pass. |
| cp861 | Icelandic (DOS-861) | none | **no** | The Mac refuses bytes that the fixtures can't pin down, so no charset can be shown to match. |
| cp10079 | Icelandic (Mac) | x-MacIceland, x-mac-icelandic | yes | As Mac Croatian: € at 0xDB, Ω U+03A9 at 0xBD. **Known difference**: the same. |
| cp10001 | Japanese (Mac) | none | **no** | Apple's Shift_JIS has its own additions in places Java's tables use differently. |
| cp932 | Japanese (Shift-JIS) | windows-31j, MS932 | yes | The Mac has no IBM extensions in rows FA40–FC4B; the characters Java writes there are refused (373 kanji and symbols). |
| cp10003 | Korean (Mac) | none | **no** | Apple's EUC-KR has its own additions and differs from Java's. |
| cp949 | Korean (Windows-949) | x-windows-949, windows-949 | yes | The Mac has no € at A2E6 or ® at A2E7 (1998 additions); both refused. |
| cp28593 | Latin 3 (ISO-8859-3) | ISO-8859-3 | yes | Exact. |
| cp28605 | Latin 9 (ISO-8859-15) | ISO-8859-15 | yes | Exact. |
| cp865 | Nordic (DOS-865) | IBM865 | yes | 0x1A 0x1C 0x7F undefined on the Mac. |
| cp437 | OEM United States (DOS-437) | IBM437 | yes | Exact. |
| cp860 | Portuguese (DOS-860) | IBM860 | yes | 0x1A 0x1C 0x7F undefined on the Mac (as its other DOS tables; the fixtures agree). |
| cp10010 | Romanian (Mac) | x-MacRomania, x-mac-romanian | yes | As Mac Croatian, and Ș ș Ț ț (comma below) at 0xAF 0xBF 0xDE 0xDF, where Java has Ş ş Ţ ţ (cedilla, refused). **Known difference**: the Mac reads those bytes and writes €; the port refuses them. |
| cp10021 | Thai (Mac) | x-MacThai, x-mac-thai | yes | No Private Use Area: Java maps some bytes there; the Mac refuses them. |
| cp874 | Thai (Windows-874) | x-windows-874, windows-874 | yes | Exact. |
| cp857 | Turkish (DOS-857) | IBM857 | yes | Exact. |
| cp28599 | Turkish (ISO-8859-9) | ISO-8859-9 | yes | Exact. |
| cp10081 | Turkish (Mac) | x-MacTurkish, x-mac-turkish | yes | The Mac has Ω U+03A9 at 0xBD (Java's U+2126 refused) and U+F8A0 at 0xF5, which Java lacks. **Known difference**: the Mac reads 0xBD and 0xF5; the port refuses them. |
| cp1254 | Turkish (Windows-1254) | windows-1254 | yes | Exact. |
| cp10017 | Ukrainian (Mac) | x-MacUkraine, x-mac-ukrainian | yes | The Mac has € at 0xFF; Java has ¤ (refused). **Known difference**: the Mac reads 0xFF and writes €; the port refuses them. |
| cp1258 | Vietnamese (Windows-1258) | windows-1258 | yes | Exact. |
| cp850 | Western European (DOS-850) | IBM850 | yes | Exact. |
| latin1 | Western European (ISO-8859-1) | ISO-8859-1 | yes | Exact. |
| macRoman | Western European (Mac) | x-MacRoman, macintosh | yes | Exact. |
| windows1252 | Western European (Windows-1252) | windows-1252 | yes | Exact. |

On the desktop JVM: 6 Unicode encodings and 50 code pages are offered; 8 code
pages are left out (cp10004, cp10005, cp10008, cp10002, cp37, cp861, cp10001,
cp10003).

"Exact" means every fixture case matches. Per encoding, the fixtures decode a
string of all 256 byte values and 30 random byte strings, and encode 15
sample strings, so "exact" is as good as that sample. Mac facts the fixtures
don't reach are inferred from the same table revision and refused to be safe,
which can only make the port refuse something the Mac accepts, never convert
it differently.

## Names

`TextEncoding.named` follows the Mac: Notepad2's alias lists first, then each
code page's IANA name and its `cpNNN`, `windows-NNNN` and `ibmNNN` forms, then
Java's own aliases for the charset in use (such as `latin2` or `csKOI8R`). The
Mac uses Core Foundation's IANA table for that last step, so a rare alias can
be known on one side only; every name in the fixtures agrees.

## To confirm on Android

Android's charsets come from ICU and differ from the JVM's. Before release,
run the fixture tests on an emulator (as an instrumented test over the same
`fixtures/` files) and fill in an Android column here. In particular:

- which of the names above Android has (the ICU fallbacks are guesses at its
  aliases: `x-mac-cyrillic`, `windows-949`, `MS932` and so on);
- GBK: Android's is likely Microsoft's table with € at 0x80, which fails the
  required conversion and leaves cp936 out; GB18030 should still be there;
- EBCDIC 037: ICU's ibm-37 has LF at 0x25 and may pass, so cp37 could be
  offered on Android only;
- any table difference the facts above don't cover, which the fixture tests
  would show as a mismatch to add to the table.
