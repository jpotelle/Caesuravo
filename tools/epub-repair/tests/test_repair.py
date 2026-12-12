"""Synthetic Abogen exports. No books, voice models or sample recordings required."""

import io
import os
import subprocess
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest.mock import patch
from zipfile import ZipFile

from imageio_ffmpeg import get_ffmpeg_exe

from caesuravo_epub_repair import audio, book, checker, cli


def recording(path, frequency=440):
    codec = "libopus" if path.suffix == ".opus" else "libmp3lame"
    subprocess.run(
        [
            get_ffmpeg_exe(),
            "-nostdin",
            "-v",
            "error",
            "-y",
            "-f",
            "lavfi",
            "-i",
            f"sine=frequency={frequency}:duration=3:sample_rate=24000",
            "-c:a",
            codec,
            str(path),
        ],
        check=True,
    )
    return path.read_bytes()


def fixture(path, sound, ext="opus", count=2, invalid=False):
    audio_path = "audio/Novel." + ext
    manifest = f'<item id="primary-audio" href="{audio_path}" media-type="audio/ogg"/>'
    manifest += (
        '<item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/>'
    )
    manifest += '<item id="style" href="styles/style.css" media-type="text/css"/>'
    spine = nav = ""
    with ZipFile(path, "w") as z:
        z.writestr("mimetype", "application/epub+zip")
        z.writestr(
            "META-INF/container.xml",
            """<container version="1.0"
            xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>
            <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
            </rootfiles></container>""",
        )
        z.writestr("OEBPS/" + audio_path, sound)
        z.writestr("OEBPS/styles/style.css", "p {margin: 1em;}")
        for n in range(count):
            text = f"text/part{n}.xhtml"
            smil = f"smil/part{n}.smil"
            manifest += f'''<item id="c{n}" href="{text}" media-overlay="m{n}" media-type="application/xhtml+xml"/>
                <item id="m{n}" href="{smil}" media-type="application/smil+xml"/>'''
            spine += f'<itemref idref="c{n}"/>'
            nav += f'<li><a href="{text}">Part {n}</a></li>'
            z.writestr(
                "OEBPS/" + text,
                f"""<html xmlns="http://www.w3.org/1999/xhtml">
             <head><title>Part {n}</title><link rel="stylesheet" href="styles/style.css"/></head>
             <body><h1>Part {n}</h1><p><span class="chunk" id="000{n}">One &amp; two.</span></p></body></html>""",
            )
            z.writestr(
                "OEBPS/" + smil,
                f'''<smil xmlns="http://www.w3.org/2001/SMIL20/Language">
             <body><seq><par><text src="{text}#000{n}"/><audio src="{audio_path}"
             clipBegin="00:00:0{n}.125" clipEnd="00:00:0{8 if invalid else n}.900"/></par></seq></body></smil>''',
            )
        z.writestr(
            "OEBPS/nav.xhtml",
            f"""<html xmlns="http://www.w3.org/1999/xhtml"
          xmlns:epub="http://www.idpf.org/2007/ops"><head><title>Contents</title></head>
          <body><nav epub:type="toc"><ol>{nav}</ol></nav></body></html>""",
        )
        z.writestr(
            "OEBPS/content.opf",
            f"""<package xmlns="http://www.idpf.org/2007/opf"
          version="3.0" unique-identifier="pub"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
          <dc:identifier id="pub">abc</dc:identifier><dc:title>Novel</dc:title><dc:language>en</dc:language>
          <dc:creator>Author</dc:creator><dc:creator>Author</dc:creator>
          <meta property="abogen:speakerMode">single</meta><meta property="dcterms:modified">2025-01-01T00:00:00Z</meta>
          <meta property="media:duration">PT3S</meta></metadata>
          <manifest>{manifest}</manifest><spine>{spine}</spine></package>""",
        )


class RepairTests(unittest.TestCase):
    def setUp(self):
        folder = TemporaryDirectory(prefix="Reader test ")
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.book = self.root / "Novel(1).epub"
        self.audio = self.root / "Novel.opus"
        self.full = recording(self.audio)
        fixture(self.book, self.full[:-501])
        quiet = redirect_stdout(io.StringIO())
        self.enterContext(quiet)
        self.enterContext(redirect_stderr(io.StringIO()))
        self.validate = self.enterContext(patch.object(checker, "validate"))

    def test_truncated_opus_with_browser_suffix(self):
        before = self.book.read_bytes()
        out = cli.repair(self.book)
        self.validate.assert_called_once()
        self.assertEqual(before, self.book.read_bytes())
        self.assertEqual(self.full, self.audio.read_bytes())
        with ZipFile(out) as z:
            self.assertEqual(self.full, z.read("OEBPS/audio/narration.ogg"))
            self.assertEqual(z.infolist()[0].filename, "mimetype")
            self.assertEqual(z.infolist()[0].compress_type, 0)
            opf = book.parse(z.read(book.OPF))
            self.assertEqual(len(opf.findall(".//{*}creator")), 1)
            self.assertEqual(
                opf.find('.//{*}meta[@property="media:duration"]').text, "00:00:01.900"
            )
            self.assertIn(b"audio/ogg; codecs=opus", z.read(book.OPF))
            seq = book.parse(z.read("OEBPS/smil/part1.smil"))
            self.assertEqual(seq.tag, "{http://www.w3.org/ns/SMIL}smil")
            self.assertEqual(seq.findall(".//{*}audio")[-1].get("clipBegin"), "00:00:01.125")
            self.assertEqual(seq.findall(".//{*}text")[-1].get("src"), "../text/part1.xhtml#s0001")

    def test_complete_embedded_opus_and_single_chapter(self):
        self.audio.unlink()
        fixture(self.book, self.full, count=1)
        self.assertTrue(cli.repair(self.book).exists())

    def test_truncated_opus_requires_original(self):
        self.audio.unlink()
        with self.assertRaisesRegex(ValueError, "Truncated Opus"):
            cli.repair(self.book)

    def test_unrelated_recording(self):
        recording(self.audio, 660)
        with self.assertRaisesRegex(ValueError, "No matching"):
            cli.repair(self.book)

    def test_ambiguous_and_explicit_drop(self):
        explicit = self.book.with_suffix(".opus")
        explicit.write_bytes(self.full)
        with self.assertRaisesRegex(ValueError, "Multiple matching"):
            cli.repair(self.book)
        self.assertEqual(cli.main([str(explicit), str(self.book)]), 0)

    def test_mp3_without_final_audio(self):
        data = recording(self.root / "other.mp3")
        fixture(self.book, data[:-5], "mp3")
        with ZipFile(cli.repair(self.book)) as z:
            repaired = z.read("OEBPS/audio/narration.mp3")
            self.assertTrue(audio._matches(data[:-5], repaired, False))

    def test_mp3_finalized_seek_header(self):
        data = recording(self.root / "Novel.mp3")
        start, _ = audio._mp3_bounds(data)
        xing = max(data.find(b"Xing", 0, start), data.find(b"Info", 0, start))
        self.assertGreater(xing, 0)
        fixture(self.book, data[: xing + 8] + bytes(8) + data[xing + 16 : -501], "mp3")
        with ZipFile(cli.repair(self.book)) as z:
            self.assertEqual(z.read("OEBPS/audio/narration.mp3"), data)

    def test_missing_narration_is_rejected(self):
        fixture(self.book, self.full, invalid=True)
        with self.assertRaisesRegex(ValueError, "Invalid timing"):
            cli.repair(self.book)

    def test_failed_epubcheck_leaves_no_output(self):
        self.validate.side_effect = subprocess.CalledProcessError(1, "epubcheck")
        before = set(self.root.iterdir())
        self.assertEqual(cli.main([str(self.book)]), 1)
        self.assertEqual(before, set(self.root.iterdir()))

    def test_batch_continues_and_never_overwrites(self):
        bad = self.root / "bad.epub"
        bad.write_bytes(b"bad zip")
        out = self.root / "new folder"
        self.assertEqual(cli.main(["--output-dir", str(out), str(bad), str(self.book)]), 1)
        result = next(out.glob("*.epub"))
        original = result.read_bytes()
        with self.assertRaises(FileExistsError):
            cli.repair(self.book, destination=out)
        self.assertEqual(result.read_bytes(), original)
        with self.assertRaisesRegex(ValueError, "Already repaired"):
            cli.repair(result)

    def test_bad_checker_digest_is_rejected(self):
        with (
            patch.dict(os.environ, {"LOCALAPPDATA": str(self.root)}),
            patch.object(checker, "urlopen", return_value=io.BytesIO(b"corrupt archive")),
            self.assertRaisesRegex(ValueError, "checksum"),
        ):
            checker.checker_jar()

    def test_times(self):
        for ms in [0, 1, 999, 12001, 3600000, 360000000]:
            self.assertEqual(book.milliseconds(book.clock(ms)), ms)
        with self.assertRaises(ValueError):
            book.milliseconds("00:67:00.000")

    def test_wrong_mp3_same_length(self):
        first = recording(self.root / "first.mp3")
        recording(self.root / "Novel.mp3", 880)
        fixture(self.book, first, "mp3")
        with self.assertRaisesRegex(ValueError, "No matching"):
            cli.repair(self.book)

    def test_broken_link_blocks_save(self):
        with ZipFile(self.book) as original:
            files = {n: original.read(n) for n in original.namelist()}
        nav = "OEBPS/nav.xhtml"
        files[nav] = files[nav].replace(b"part1.xhtml", b"missing.xhtml")
        with ZipFile(self.book, "w") as modified:
            for name, data in files.items():
                modified.writestr(name, data)
        with self.assertRaisesRegex(ValueError, "Broken link"):
            cli.repair(self.book)
        self.validate.assert_not_called()

    def test_picker_cancel(self):
        with patch.object(cli, "select_books", return_value=[]):
            self.assertEqual(cli.main([]), 0)
        self.validate.assert_not_called()


@unittest.skipUnless(os.environ.get("CHECK_EPUB") == "1", "Real EPUBCheck integration")
class IntegrationTests(unittest.TestCase):
    def test_real_validator(self):
        with TemporaryDirectory(prefix="Book tests ") as root:
            directory = Path(root)
            for ext in ["opus", "mp3"]:
                full = recording(directory / ("Novel." + ext))
                source = directory / (ext + " edition.epub")
                fixture(source, full[:-500], ext=ext)
                with ZipFile(cli.repair(source)) as repaired:
                    name = "narration.ogg" if ext == "opus" else "narration.mp3"
                    self.assertEqual(full, repaired.read("OEBPS/audio/" + name))
