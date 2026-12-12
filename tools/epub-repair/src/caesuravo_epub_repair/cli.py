"""File selection, batch processing and no-clobber publication."""

import argparse
import os
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory
from zipfile import BadZipFile, ZipFile

from lxml.etree import XMLSyntaxError

from . import checker
from .book import rebuild


def select_books():
    try:
        from tkinter import TclError, Tk, filedialog
    except ImportError as error:
        raise ValueError("File picker unavailable. Drop EPUBs onto Repair.cmd instead.") from error
    try:
        root = Tk()
    except TclError as error:
        raise ValueError(
            "No graphical file picker. Supply EPUB paths on the command line."
        ) from error
    root.withdraw()
    try:
        return [
            Path(p)
            for p in filedialog.askopenfilenames(
                parent=root,
                title="Caesuravo EPUB Repair — select Abogen books",
                filetypes=[("Abogen EPUB books", "*.epub")],
            )
        ]
    finally:
        root.destroy()


def repair(book, *, audio=None, destination=None, jar=None):
    if book.suffix.lower() != ".epub" or not book.is_file():
        raise ValueError(f"Select an existing .epub file: {book}")
    directory = destination or book.parent
    directory.mkdir(parents=True, exist_ok=True)
    result = directory / (book.stem + "-repaired.epub")
    if result.exists():
        raise FileExistsError(f"Already exists: {result}. Choose another output folder.")
    with TemporaryDirectory(prefix=".caesuravo-", dir=directory) as temp:
        work = Path(temp)
        stage = work / "repaired.epub"
        with ZipFile(book) as original:
            rebuild(original, stage, work, book, audio)
        checker.validate(stage, jar)
        # Publish only after validation. Both operations fail if another job got there first.
        if os.name == "nt":
            stage.rename(result)
        else:
            os.link(stage, result)
    return result


def main(argv=None):
    parser = argparse.ArgumentParser(
        prog="epub-repair", description="Caesuravo EPUB Repair for Abogen"
    )
    parser.add_argument(
        "books", type=Path, nargs="*", help="one or more original Abogen EPUB files"
    )
    parser.add_argument("--audio", type=Path, help="explicit .opus, .ogg or .mp3 for one book")
    parser.add_argument("--output-dir", type=Path, help="default is beside each input")
    parser.add_argument(
        "--epubcheck", type=Path, help="use an existing EPUBCheck JAR instead of downloading"
    )
    parser.add_argument("--version", action="version", version="%(prog)s 0.1.0")
    args = parser.parse_args(argv)
    books = args.books
    if not books:
        try:
            books = select_books()
        except ValueError as error:
            parser.error(str(error))
        if not books:
            return 0
    # Explorer may deliver a dragged pair in either order.
    if len(books) == 2 and not args.audio:
        pair = [p for p in books if p.suffix.lower() in {".opus", ".ogg", ".mp3"}]
        if len(pair) == 1:
            args.audio = pair[0]
            books.remove(args.audio)
    if args.audio and len(books) != 1:
        parser.error("--audio requires a single book.")
    failures = 0
    for index, book in enumerate(books, 1):
        print(f"[{index}/{len(books)}] {book}", flush=True)
        try:
            output = repair(
                book.absolute(), audio=args.audio, destination=args.output_dir, jar=args.epubcheck
            )
        except (
            OSError,
            ValueError,
            RuntimeError,
            BadZipFile,
            KeyError,
            XMLSyntaxError,
            subprocess.CalledProcessError,
        ) as error:
            print(f"  FAILED — {error}", file=sys.stderr, flush=True)
            failures += 1
        else:
            print(f"  Saved {output} ({output.stat().st_size / 1e6:.2f} MB)", flush=True)
    print(f"{len(books) - failures} repaired, {failures} failed.")
    return int(bool(failures))
