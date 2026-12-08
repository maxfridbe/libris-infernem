# Libris Infernem

<p align="center">
  <img src="docs/logo.svg" width="140" alt="Libris Infernem logo">
</p>

An Android ebook and comic reader (`com.techhurts.librisinfernem`) that reads your
library straight out of public Google Drive folders — no sign-in, no API key,
and without downloading books just to find out what they are — as well as local
files opened or shared from any other app.

Reads **EPUB, PDF, MOBI, HTML, CBZ, and CBR**.

## Screenshots

| Library | Reader | Book detail |
|:---:|:---:|:---:|
| ![Library](docs/screenshots/library.png) | ![Reader](docs/screenshots/reader.png) | ![Book detail](docs/screenshots/book-detail.png) |

| Reading styles | Touch guard | Themes |
|:---:|:---:|:---:|
| ![Reading styles](docs/screenshots/reading-settings.png) | ![Touch guard](docs/screenshots/touch-guard.png) | ![Theme picker](docs/screenshots/theme-picker.png) |

| Settings | Drive folders | Storage & downloads |
|:---:|:---:|:---:|
| ![Settings](docs/screenshots/settings.png) | ![Drive folders](docs/screenshots/drive-folders.png) | ![Storage & downloads](docs/screenshots/storage.png) |

| Downloads | Backup & restore | Bug report |
|:---:|:---:|:---:|
| ![Downloads](docs/screenshots/downloads.png) | ![Backup & restore](docs/screenshots/backup.png) | ![Bug report](docs/screenshots/bug-report-dialog.png) |

| Reader error banner |
|:---:|
| <img src="docs/screenshots/reader-error-banner.png" width="280" alt="Reader error banner"> |

## Quick start

### Install from Releases

Download the latest signed APK from **GitHub Releases**:
- Every push to `main` publishes a rolling `latest` release.
- Tagged `v*` commits publish permanent releases.
- Debug and release builds are signed consistently so upgrades install cleanly in place.

### Build from source

Every APK is compiled inside a Docker/Podman image (`docker/Dockerfile` provides
JDK 17, Gradle 8.7, and Android SDK 34), so the host needs only `podman` or `docker`:

```sh
./build.sh libris-infernem                                # debug APK in output/libris-infernem/
BUILD_TASK=assembleRelease ./build.sh libris-infernem     # release APK
BUILD_TASK=testDebugUnitTest ./build.sh libris-infernem   # 400 JVM unit tests
./watch.sh libris-infernem                                # re-run tests on every change
```

## Features

### Drive libraries without downloading everything

Paste one or more public Google Drive folder links into **Settings → Drive folders**.
Libris Infernem lists each folder immediately, shows the books right away, and
fills in covers, titles, authors, tables of contents, and page counts in the
background while you browse.

**Metadata is probed with ranged reads.** An EPUB or CBZ is a ZIP with a central
directory at the end, a PDF is addressed from its trailer, and a MOBI carries its
header up front — so the scanner reads kilobytes rather than downloading whole
books (e.g. a 356 KB EPUB yields its title, author, and cover in ~5.8 KB, and
across the 34-file `py-pdf` sample corpus the PDF probe reads 11% of 13 MB to
recover 32 of 34 page counts).

**No API key required.** Drive's web client calls `clients6.google.com/drive/v2beta/files`
with a key embedded in the folder page itself. Libris Infernem extracts that key
at runtime for full pagination and per-file MD5 hashes, falls back to HTML
parsing (reporting clearly if truncated), and lets you supply your own API key in
Settings if ever needed.

**Polite Drive traffic.** Every Drive request goes through one shared `OkHttpClient`
and throttle:
- minimum request spacing with jitter and a concurrency cap;
- exponential backoff with full jitter on pushback, honouring `Retry-After`;
- a circuit breaker with a growing cooldown after repeated rejections;
- **reading priority**, so active book fetches are never stalled behind a background library scan.

Live counters (requests, retries, rejections, cooldown) are visible in **Settings**.

### Open from anywhere, share anywhere

- **Open with (`ACTION_VIEW`)** — tap an EPUB, PDF, MOBI, HTML, CBZ, or CBR in a
  file manager, browser, email client, or cloud app and open it directly in
  Libris Infernem.
- **Share to (`ACTION_SEND`)** — share any supported ebook or comic into Libris
  Infernem to import and start reading immediately. Format is verified from magic
  bytes even when the sender reports `application/octet-stream`.
- **Share out** — share downloaded, cached, or imported books from either the
  reader or the Book Detail screen via Android's `FileProvider`.

### Reading experience

- **Reflowable formats (EPUB, HTML, converted MOBI)** render in a sandboxed
  WebView served from a synthetic local origin (no disk temp extraction, no
  network access). Long chapters are split at block boundaries into fast-to-lay-out
  windows while reading positions stay anchored to spine index + character offset.
- **Configurable page styles** — named presets with a live preview rendered by
  the real stylesheet, light / dark / warm paper themes, font choice, text size,
  line spacing, margins, justification, publisher-style override levels, and
  horizontal / vertical / scrolling page turns.
- **Fixed-layout formats (PDF, CBZ, CBR)** render via `PdfRenderer` and bitmap
  page sources with pinch-zoom and optional dark-mode inversion.
- **DRM-aware MOBI handling** — checks the PalmDOC encryption flag first and
  reports protected files clearly instead of opening blank.
- **Touch guard** — filters accidental brushes, resting thumbs, swipes, and edge
  grips when holding a phone or tablet. All four thresholds are adjustable and
  include an interactive test pad in Reading settings.

### Content-hash identity & resume history

Positions are keyed to a **content hash (MD5)** rather than a URL or filename.
Duplicate copies of the same file across folders — or a file opened locally that
also lives on Drive — resolve to the same book and share one reading position.
Opening a book with saved progress offers **resume**, **start over**, or
**pick from previous positions** (labelled by chapter, source, and device).

### Caching vs. Downloads

- **Reader cache** — opening a Drive book fetches it once with resumable
  progress into a private, auto-evicted cache (30-day / 2 GB cap) so turning
  pages and loading images is instantaneous.
- **Downloads** — books you explicitly download are saved as ordinary files in a
  folder you choose (via a foreground service with progress notification), never
  auto-evicted, and reconciled on launch if you move or delete files yourself.

### Filename parsing & Open Library metadata

Ebook filenames follow no single convention (`Author - Title.epub`, `Title (Author).pdf`,
Anna's Archive naming, etc.). The parser inspects the folder as a whole to settle
ambiguous `Title - Author` vs `Author - Title` ordering and never displays
low-confidence guesses. Online enrichment uses keyless [Open Library](https://openlibrary.org)
lookups by ISBN or strict title/author matching, with a **Fix match** sheet in
Book Detail when you want to override a match manually.

### Library, themes & backup

- **Library** — list or cover grid, search across title/author/series/format,
  status filters, publication-year and alphabetical sorts (with leading-article
  stripping), and an A–Z scrubber rail for large libraries.
- **Themes** — 9 palettes (Midnight, AMOLED, Paper, Nord, Gruvbox, Dracula,
  Solarized, Terminal, and Material You on Android 12+) with independent
  light/dark/system modes, contrast-verified in unit tests, and Nerd Font icons.
- **Backup & restore** — versioned JSON export carrying folder links, reading
  settings (including touch-guard tuning), positions, history, bookmarks,
  scanned metadata, and optional cover art, with configurable merge policies.

## Versioning & CI

- **Date-based versions (`yy.mmdd.##`)** — e.g. `26.1208.01` with integer
  `versionCode` packed as `yymmdd##` (`26120801`). Injected by [build.sh](build.sh)
  from `BUILD_NUMBER`, `GITHUB_RUN_NUMBER`, or a local per-day `.build-number`
  file (override with `VERSION_NAME=... VERSION_CODE=...`).
- **GitHub Actions** — [.github/workflows/build.yml](.github/workflows/build.yml)
  runs unit tests, builds and verifies signed debug and release APKs, and
  publishes them to GitHub Releases on pushes to `main` (rolling `latest`
  release) and `v*` tags (permanent release).
- **Signing** — uses `keystore/` by default, or overrides from `ANDROID_KEYSTORE_B64`
  and `ANDROID_KEYSTORE_PROPERTIES` repository secrets in CI.

## Tests

400 JVM unit tests run inside the build container:

```sh
BUILD_TASK=testDebugUnitTest ./build.sh libris-infernem
```

The suite covers ZIP/EPUB/PDF/MOBI/CBZ container parsing and byte-budget
assertions, document windowing, Drive client & throttle pacing/backoff/circuit-breaker,
content-hash identity, real-world filename parsing, merge policies, touch-guard
truth tables, reader styles, and theme contrast.

To include the optional 34-file `py-pdf/sample-files` corpus in `PdfCorpusTest`:

```sh
git submodule update --init
```

## Known limitations

- **CBR** (`junrar`) compiles and is wired in, but has not been verified on hardware with a RAR comic.
- **PDF and comic rendering** compile and are code-verified, with on-device verification focused primarily on EPUB libraries and reading.
- **Touch guard defaults** are exhaustively unit-tested and tunable via the settings test pad; tablet ergonomics may benefit from per-device tuning.
- **Drive's v2beta listing endpoint** is undocumented; HTML fallback and custom API key support are built in as fallbacks.
