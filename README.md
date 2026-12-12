# SKU Finder

Android app that finds cartons by SKU using the phone camera. No barcodes needed: it reads the printed text on the box (on-device ML Kit OCR, works offline) and alerts when a SKU you typed is in view.

## Use
1. Type one or more SKUs (separate with commas). Dashes, spaces and case don't matter.
2. Tap **Scan** and sweep the camera across the cartons.
3. On a match (exact or partial) the phone vibrates and beeps, the code is boxed in green and a snapshot pops up with the quantity read from the same label (e.g. `INK-30-BU, Qty 20 DOZ`).
4. Found SKUs are ticked and listed with time and snapshot. Tap a ticked SKU to look for it again.

Amber dashed boxes mean "one character off": not counted as found, move closer. The **Aa** button shows all text the camera is reading.

## Matching rules
- Both sides are reduced to letters and digits; look-alikes are treated as equal (O/Q/0, I/L/1, S/5, B/8, Z/2).
- All text on the label is searched, not just an "ITEM NO" line.
- **Exact match** (green): the whole printed code equals what you typed.
- **Partial match** (blue): what you typed is a piece of a longer code. For `INK-30-BU`, typing `INK`, `INK30`, `30BU` or `30-BU` finds it. The alert and the found list say "Partial match" and show the full code that was read, so you can check it is the right item.
- A partial piece must start and end where the printed code naturally breaks: at a dash, space or dot, or where letters switch to digits. So `NK30` does not match `INK-30-BU`, and `INK` does not fire on the word `PINK`.
- If both are possible, an exact match wins.
- SKUs need at least 3 letters/digits. Short pieces like `INK` can match many different cartons, so type more of the code when you can.
- A match must appear in 2 of 3 consecutive frames before it alerts.

## Build
Requires JDK 17+ and the Android SDK (platform 35). `./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`. `./gradlew testDebugUnitTest` runs the matcher tests.
