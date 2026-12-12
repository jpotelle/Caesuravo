# Caesuravo EPUB Repair

Repair narrated EPUBs produced by the **Abogen 1.3.1 web interface** with one merged
MP3 or Ogg Opus recording. The result is a new EPUB 3 with synchronized media overlays.
Processing runs locally and needs no GPU, Abogen server or Android build.

## Windows quick start

1. Keep the original EPUB and the completed audio download together, for example
   `Novel.epub` and `Novel.opus`. Wait until conversion and both downloads have finished.
2. Double-click **Repair.cmd** and select one or more EPUBs. You can also drop EPUBs
   onto the launcher, or drop one EPUB together with its audio file in either order.
3. Open **Novel-repaired.epub** in Thorium. Test the beginning, a section change
   and the last sentence. The launcher keeps its status window open until you press a key.

The program keeps the originals and refuses to replace an existing output.
A failed book does not stop the rest of a batch. The summary lists successes and failures.
Keep enough free space in the output directory for two working audio copies and a new EPUB.

## Requirements and file locations

- Install [uv](https://docs.astral.sh/uv/) and have Java available. The launcher uses
  Python 3.12 in a project-local `.venv`. The locked dependencies include FFmpeg
  through imageio-ffmpeg. Abogen's Python environment stays separate.
- Java discovery checks `JAVA_HOME`, the standard Windows Android Studio installation
  under `Program Files\Android\Android Studio\jbr`, then the system PATH.
  Use a current JDK such as 17 or 21.
- The first run needs Internet access for missing runtime dependencies and the official
  [EPUBCheck 5.3.0](https://github.com/w3c/epubcheck/releases/tag/v5.3.0) release.
  The tool verifies the release archive's SHA-256 before extraction and caches it in
  `%LOCALAPPDATA%\Caesuravo\epub-repair\epubcheck-5.3.0`. Use `--epubcheck` to supply
  a local JAR with its accompanying lib directory. Books and audio stay on your computer.
- The file picker uses Tk. If unavailable, use drag-and-drop or the command line.
  The Windows launcher uses uv and Java. It does not require a separate installer.

## PowerShell 7

From the repository root, run one of the following examples.

```powershell
$tool = '.\tools\epub-repair'
uv run --locked --project $tool --python 3.12 epub-repair 'X:\Downloads\Novel.epub'
uv run --locked --project $tool --python 3.12 epub-repair 'X:\Downloads\Book (1).epub' --audio 'X:\Downloads\Book.opus'
uv run --locked --project $tool --python 3.12 epub-repair 'A.epub' 'B.epub' --output-dir '.\Finished'
```

Exit status 0 means success or picker cancellation, 1 means at least one repair failed,
and 2 indicates a command-line or file picker error. In a batch, give each input a
different filename if using a shared output directory.

## How pairing and repair work

- The tool looks beside the book using the EPUB stem, the stem without a browser's
  trailing `(1)` or similar number, and the embedded audio filename. It verifies the
  embedded Opus prefix or complete MP3 audio frames against the candidate. FFmpeg
  can change MP3 tags and the seek header when it closes the final file.
  Supply `--audio` for renamed or ambiguous files. Matching still applies.
- Keep the standalone recording whenever possible. The tool copies matching audio
  without re-encoding. Opus is stored as an Ogg resource with the EPUB 3 codec declaration.
  A missing standalone file is acceptable for complete embedded Opus. Truncated Opus
  requires the original finished recording.
- With only an MP3 EPUB, the tool can discard an incomplete trailing frame and
  rebuild the seek table from complete frames. It cannot recover missing speech.
  If the recording ends before the last mapped clip, repair fails.
- The tool preserves the chapter text, paragraph grouping and original clip times.
  It assigns unmarked lead-in time before the first clip of each section to the
  section heading, including any inter-section pause. Unmapped closing audio remains
  in the recording but does not get its own text highlight.
- The output gets a fresh book identifier and a format label in the title. Repairs
  cover media paths, SMIL version and namespace, text anchors, stylesheet and cover
  references, duplicate authors, duration metadata and highlighting.
- Before publishing, the tool decodes audio for duration, checks clip order,
  reopens the EPUB, checks text, links and the audio checksum, then runs EPUBCheck.
  Validation errors block output. Playback and spoken-word accuracy still need a
  listening test.

This tool targets the original Abogen export layout with a merged track. It does
not convert codecs, infer missing sentence timings, support split recordings, or
repair general EPUB files. The non-audio resource limit is 256 MiB per input.
Use trusted local exports. The only external program downloads are setup dependencies.

## Development

From this directory, run the tests with real validation enabled in PowerShell 7.

```powershell
$env:CHECK_EPUB = '1'
uv run --locked python -m unittest discover -s tests -v
```

Omit the environment variable for the fast tests without Java. The suite generates
small synthetic books and audio locally. Keep personal books, audio and build
outputs out of version control.
