<p align="center">
  <img src="app/src/main/res/drawable/ic_launcher_art.webp" alt="D0C View app icon" width="160">
</p>

<h1 align="center">D0C View</h1>

<p align="center"><strong>Developer:</strong> Vilson Sonkar · <strong>App language:</strong> Kotlin</p>

<p align="center"><em>An offline document viewer for finding and reading documents stored on your Android device. No internet connection or data collection.</em></p>

<p align="center">
  <a href="https://github.com/Vilson1999/D0C-View/releases/latest"><img src="https://img.shields.io/badge/Release%20APK-Download-2E7D32?style=for-the-badge&logo=android&logoColor=white" alt="Download Release APK"></a>
  &nbsp;
  <a href="https://github.com/Vilson1999/D0C-View/releases?q=prerelease%3Atrue"><img src="https://img.shields.io/badge/Beta%20APK-Pre--release-E65100?style=for-the-badge&logo=android&logoColor=white" alt="Download Beta APK"></a>
</p>

## Screenshots

<table>
  <tr>
    <td align="center"><img src="public/assets/aistudio/Screenshot_20261125-203849_843cac38.png" alt="D0C View PDF list" width="220"></td>
    <td align="center"><img src="public/assets/aistudio/Screenshot_20261125-203858_287c2184.png" alt="D0C View DOC list" width="220"></td>
    <td align="center"><img src="public/assets/aistudio/Screenshot_20261125-203942_19ade660.png" alt="D0C View settings" width="220"></td>
  </tr>
</table>

## App details

### Supported document categories

| Category | Supported extensions |
| --- | --- |
| PDF | `.pdf` |
| Word documents (DOC) | `.doc`, `.docx`, `.docm`, `.dotx`, `.dot`, `.rtf` |
| Spreadsheets (EXCEL) | `.xls`, `.xlsx`, `.xlsm`, `.xltx`, `.xlt`, `.xltm` |
| Presentations (PPT) | `.ppt`, `.pptx`, `.pptm`, `.potx`, `.ppsx`, `.pps` |
| Text and data (TEXT) | `.txt`, `.log`, `.md`, `.csv`, `.tsv`, `.json`, `.ini`, `.cfg`, `.conf`, `.yaml`, `.yml`, `.properties` |

### Finding and managing files

- Scans device storage for supported offline documents across internal and external storage.
- Optionally includes hidden dot-folders and files, with badge indicators.
- Supports user-selected folders via SAF and importing individual files.
- Browse by category; search, sort, multi-select, share, print, rename, and delete files.
- Opens supported documents directly from external file managers and other apps.

### Reading & format-specific settings

- View PDFs, legacy & OOXML Word documents (`.doc`/`.docx`/`.rtf`), Excel workbooks (`.xls`/`.xlsx`), PowerPoint decks (`.ppt`/`.pptx`), and plain-text/data files completely offline.
- Switch Office and Text documents between **PDF View** and **Original Format**, plus **Single Page** and **Continuous** scrolling modes.
- Dedicated Settings folders for each document format:
  - **PDF**: Render quality (`Eco`, `Standard`, `Ultra HD`), remember last page, double-tap zoom, dark-mode color inversion, and keep screen on.
  - **DOC / DOCX**: Render format, original zoom scale, font size, line spacing, text justification, and dark-mode dark paper.
  - **XLS / XLSX**: Render format, original zoom scale, gridlines, font size, cell wrapping, header row highlight, and alternate row shading.
  - **PPT / PPTX**: Render format, original zoom scale, speaker notes, slide numbers, font size, and keep screen on.
  - **TEXT**: Render format, original zoom scale, word wrap, monospace font, line numbers, font size, tab width, line spacing, and lines per page.
- Automatic local lossless/compressed preview caching and page state persistence.

### Personalization, lifecycle, and privacy

- Material 3 with Android 12+ Dynamic Color, System/Light/Dark themes, Material UI/Icons toggles, rounded square top-bar pills, colorful headers, and motion settings.
- Strictly offline: internet and network-state permissions are removed in the manifest, with zero telemetry or background trackers.
- Minimal on-demand background handling that stops automatically when idle and closes cleanly when removed from Recents.
- Compressed release APKs built separately for **ARMv8 (arm64-v8a)**, **ARMv7 (armeabi-v7a)**, and **Universal**.

## Platform and technology

| Detail | Value |
| --- | --- |
| Platform | Android |
| Minimum Android version | Android 9 (API 28) |
| App language | Kotlin |
| UI | Jetpack Compose and Material 3 |
| Current project version | 1.2 |
| Application ID | `com.docview.vilson` |
| License | GNU General Public License v3.0 (GPL-3.0) |

## Build from source

**Requirements:** JDK 21 and Android SDK (the project compiles against Android API 36).

```bash
git clone https://github.com/Vilson1999/D0C-View.git
cd D0C-View
./gradlew assembleDebug
```

The debug APK is generated under `app/build/outputs/apk/`.

## Developer

**Vilson Sonkar**

## License

This project is licensed under the [GNU General Public License v3.0](LICENSE).
