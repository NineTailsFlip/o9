# O9 — Obsidian on 9 keys

A reader for Obsidian vaults on Android phones with a keypad and no touchscreen.

[![Build](https://github.com/NineTailsFlip/o9/actions/workflows/build.yml/badge.svg)](https://github.com/NineTailsFlip/o9/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/NineTailsFlip/o9)](https://github.com/NineTailsFlip/o9/releases/latest)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)

O9 uses the look and the keys of the [Nine suite](https://git.sr.ht/~timofurrer/nine) (L9, C9,
P9, M9): one column on black, a numbered `*` menu and a hint bar. It is part of
[NineTailsFlip](https://github.com/NineTailsFlip), next to [TG9](https://github.com/NineTailsFlip/tg9)
and [G9](https://github.com/NineTailsFlip/g9).

It only reads and navigates. There is no editor and no graph view, and nothing in the vault is
ever changed. O9 is not made by or affiliated with Obsidian.

## Features

- Any folder of Markdown notes, chosen once with Android's folder picker. Sync it to the phone
  however you like (Syncthing, a cable, Obsidian Sync on another device).
- The vault's folders and notes, folders first. Hidden folders (`.obsidian`, `.trash`) are skipped.
- T9 search by note name and alias, and by text from three letters.
- Notes render as in Obsidian's reading view: headings, bold, italic, strikethrough, highlight,
  inline code and code blocks, quotes, callouts (`> [!note]`, all types), bullet, numbered and
  task lists, tables (a grid when it fits, one record per row when it doesn't), rules,
  `%%comments%%` hidden, frontmatter shown compactly or hidden.
- Foldable callouts (`> [!question]-`) stay folded until OK opens them, as in Obsidian, so a
  "check yourself" answer stays hidden until you ask for it. The `*` menu opens or folds them all.
- Links as Obsidian resolves them: `[[Note]]`, `[[Note|alias]]`, `[[Note#Heading]]`,
  `[[Note#^block]]`, `[[#Heading]]`, Markdown links to notes, `obsidian://open` links, and web
  links, which open in the browser. Names match case-insensitively in any folder; when several
  notes share a name, the one in the same folder and then the shortest path wins. Aliases
  count too. Missing notes show dimmer.
- `![[picture.png]]` shows the picture; `![[Note]]` and `![[Note#Heading]]` show that note
  inline.
- `#tags` (and the frontmatter's) list the notes carrying them, nested tags included.
- Backlinks: "Linked from" lists every note linking to the one you read.
- A history: Back returns through every note and heading you followed, scrolled where you were.
- Updates from GitHub Releases, through the phone's Settings → Updates.

## Installation

Download the APK from [Releases](https://github.com/NineTailsFlip/o9/releases/latest) and
install it. O9 doesn't check for updates itself: the phone's Settings → Updates lists new
releases of every Nine app and installs them.

## Usage

| Key | Vault | Note |
|---|---|---|
| Up / Down | Move | Scroll |
| Left / Right | Page up / down | Previous / next link, tag or picture on screen |
| OK | Open | Follow the selected link; open or fold a callout |
| 2–9 | Search (T9) | `2`/`8` page, `1`/`7` top/end |
| `#` | All tags | Contents (headings) |
| `0` | — | The note's folder |
| `*` | Menu: tags, reload, settings | Menu: linked from, tags, contents, reload |
| Hold `*` | Settings | Settings |
| Back | Clear search, up a folder | Previous note or place |

The full key map is in the app: Settings → About → Key mapping.

## Building

Requirements: JDK 17+, Android SDK (platform 34, build-tools 34).

```bash
git clone --recursive https://github.com/NineTailsFlip/o9.git
cd o9
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties
./gradlew :app:assembleDebug
```

The APK (under 1 MB) is `app/build/outputs/apk/debug/app-debug.apk`. Tests:
`./gradlew testDebugUnitTest`.

Releases are built by GitHub Actions from a `v<versionName>` tag — see
[RELEASING.md](https://github.com/NineTailsFlip/.github/blob/main/RELEASING.md).

## Project structure

| Path | What's there |
|---|---|
| `app/src/main/java/dev/o9/md` | The Markdown parser: blocks, inline syntax, frontmatter, sections (plain Kotlin, unit-tested) |
| `app/src/main/java/dev/o9/vault` | The vault: reading it through the Storage Access Framework, the index and its cache, link resolution, tags, backlinks, search |
| `app/src/main/java/dev/o9/read` | The reading view: rendering a note to views, links and their selection, the reader screen |
| `app/src/main/java/dev/o9/browse` | The vault browser, search and the lists (contents, backlinks, tags) |
| `nine-core/` | Git submodule: [nine-core](https://github.com/NineTailsFlip/nine-core) — the Nine suite's `core/` and `update/` (the look chosen in the phone's first-time setup). After a change there: `git -C nine-core pull` and commit the pointer |

## Requirements and limitations

- Android 14+ (minSdk 34), as the Nine suite.
- Read-only by design: no editing, no graph, no canvas files, no Dataview queries (their code
  blocks are shown as code), no math typesetting (shown as code).
- Pictures from the web aren't loaded; their links open in the browser.

## Contributing

Issues and pull requests are welcome; see
[CONTRIBUTING](https://github.com/NineTailsFlip/.github/blob/main/CONTRIBUTING.md).

## License

GPL-3.0-or-later — see [LICENSE](LICENSE). It includes the Nine suite's `core/`, which is
GPL-3.0.
