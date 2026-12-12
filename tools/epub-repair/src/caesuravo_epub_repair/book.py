"""Rebuild Abogen 1.3.1 EPUB media overlays for a single merged recording."""

import hashlib
import posixpath
import re
import shutil
from datetime import UTC, datetime
from pathlib import PurePosixPath
from uuid import uuid4
from zipfile import ZIP_DEFLATED, ZIP_STORED, ZipFile

from lxml import etree as ET

from .audio import prepare

OPF = "OEBPS/content.opf"
PACKAGE = "{http://www.idpf.org/2007/opf}"
SMIL = "http://www.w3.org/ns/SMIL"
OPS = "http://www.idpf.org/2007/ops"
XHTML = "{http://www.w3.org/1999/xhtml}"
AUDIO_TYPE = {"ogg": "audio/ogg; codecs=opus", "mp3": "audio/mpeg"}


def parse(data):
    root = ET.fromstring(data, ET.XMLParser(resolve_entities=False, no_network=True))
    if root.getroottree().docinfo.doctype:
        raise ValueError("Unexpected DOCTYPE in Abogen input.")
    return root


def xml(root):
    return ET.tostring(root, encoding="utf-8", xml_declaration=True)


def milliseconds(value):
    match = re.fullmatch(r"(\d+):([0-5]\d):([0-5]\d)(?:\.(\d{1,3}))?", value)
    if not match:
        raise ValueError(f"Invalid Abogen time {value!r}.")
    h, m, s, fraction = match.groups()
    return ((int(h) * 60 + int(m)) * 60 + int(s)) * 1000 + int((fraction or "").ljust(3, "0"))


def clock(t):
    return f"{t // 3600000:02}:{t // 60000 % 60:02}:{t // 1000 % 60:02}.{t % 1000:03}"


def one(root, pattern):
    results = root.findall(pattern)
    if len(results) != 1:
        raise ValueError(f"Expected exactly one {pattern}. Check the Abogen export.")
    return results[0]


def inventory(src):
    names = src.namelist()
    if OPF not in names or len(names) != len(set(names)):
        raise ValueError("Expected an Abogen EPUB with a single OEBPS/content.opf.")
    for name in names:
        if (
            name.startswith("/")
            or "\\" in name
            or ":" in name
            or ".." in PurePosixPath(name).parts
            or "//" in name
            or "/./" in name
        ):
            raise ValueError("Unsafe EPUB entry name.")
    package = parse(src.read(OPF))
    if package.findall('.//{*}meta[@property="media:duration"][@refines]'):
        raise ValueError(
            "Already repaired or already contains per-chapter timings. Select the original Abogen EPUB."
        )
    manifest = one(package, PACKAGE + "manifest")
    audio = one(manifest, '{*}item[@id="primary-audio"]')
    media = audio.get("href", "")
    if (
        not media.startswith("audio/")
        or "OEBPS/" + media not in names
        or len([it for it in manifest if it.get("media-type", "").startswith("audio/")]) != 1
    ):
        raise ValueError("Expected exactly one merged audio file in the EPUB.")
    if not package.findall('.//{*}meta[@property="abogen:speakerMode"]'):
        raise ValueError("Missing Abogen metadata. Only repair original Abogen exports.")
    if sum(i.file_size for i in src.infolist() if i.filename != "OEBPS/" + media) > 256 * 1024**2:
        raise ValueError("Non-audio resources exceed the 256 MiB safety limit.")
    return package, manifest, audio, media


def chapter(files, text, overlay, old_audio, new_audio, previous, limit):
    doc = parse(files["OEBPS/" + text])
    old = parse(files["OEBPS/" + overlay])
    if old.tag != "{http://www.w3.org/2001/SMIL20/Language}smil":
        raise ValueError("Expected the original Abogen SMIL 2 export. Already repaired?")
    one(doc, './/{*}link[@rel="stylesheet"]').set("href", "../styles/style.css")
    spans = doc.findall('.//{*}span[@class="chunk"]')
    pairs = old.findall(".//{*}par")
    if not pairs or len(spans) != len(pairs):
        raise ValueError(f"{text} has unmatched text and narration clips.")
    clips = []
    for span, pair in zip(spans, pairs, strict=True):
        anchor = span.get("id")
        item = one(pair, "{*}audio")
        if (
            not anchor
            or one(pair, "{*}text").get("src") != f"{text}#{anchor}"
            or item.get("src") != old_audio
        ):
            raise ValueError(f"Unexpected overlay target in {overlay}.")
        begin = milliseconds(item.get("clipBegin", ""))
        end = milliseconds(item.get("clipEnd", ""))
        if not previous <= begin < end <= limit:
            raise ValueError(f"Invalid timing or missing audio at {clock(end)} in {overlay}.")
        if not clips and begin > previous:
            # Abogen places spoken headings / lead-in pauses outside its chunk markers.
            one(doc, ".//{*}h1").set("id", "heading")
            clips.append(("heading", previous, begin))
        span.set("id", "s" + anchor)
        clips.append(("s" + anchor, begin, end))
        previous = end

    root = ET.Element(f"{{{SMIL}}}smil", nsmap={None: SMIL, "epub": OPS}, version="3.0")
    body = ET.SubElement(root, f"{{{SMIL}}}body")
    seq = ET.SubElement(body, f"{{{SMIL}}}seq", {f"{{{OPS}}}textref": "../" + text})
    duration = 0
    for anchor, begin, end in clips:
        par = ET.SubElement(seq, f"{{{SMIL}}}par", id="p-" + anchor)
        ET.SubElement(par, f"{{{SMIL}}}text", src=f"../{text}#{anchor}")
        ET.SubElement(
            par,
            f"{{{SMIL}}}audio",
            src="../" + new_audio,
            clipBegin=clock(begin),
            clipEnd=clock(end),
        )
        duration += end - begin
    files["OEBPS/" + text] = xml(doc)
    files["OEBPS/" + overlay] = xml(root)
    return previous, duration, len(pairs)


def rebuild(src, stage, work, book, explicit):
    package, manifest, audio, original = inventory(src)
    embedded = work / "embedded.bin"
    with src.open("OEBPS/" + original) as stream, embedded.open("wb") as output:
        shutil.copyfileobj(stream, output)
    rec = prepare(book, embedded, original, explicit)
    print(f"  {rec.source}, decoded {clock(rec.milliseconds)}", flush=True)
    files = {
        n: src.read(n) for n in src.namelist() if n != "OEBPS/" + original and not n.endswith("/")
    }
    ext = "ogg" if rec.opus else "mp3"
    new_audio = "audio/narration." + ext
    audio.set("href", new_audio)
    audio.set("media-type", AUDIO_TYPE[ext])
    cover = manifest.find('{*}item[@id="cover-image"]')
    if cover is not None:
        name = cover.get("href")
        safe = "images/cover" + PurePosixPath(name).suffix
        files["OEBPS/" + safe] = files.pop("OEBPS/" + name)
        cover.set("href", safe)

    md = one(package, PACKAGE + "metadata")
    one(md, "{*}identifier").text = "urn:uuid:" + str(uuid4())
    title = one(md, "{*}title")
    if not title.text:
        raise ValueError("Missing book title.")
    title.text += " (Opus repair)" if rec.opus else " (MP3 repair)"
    authors = set()
    for author in md.findall("{*}creator"):
        if author.text in authors:
            md.remove(author)
        authors.add(author.text)
    package.set("prefix", "abogen: https://abogen.app/ns#")
    modified = one(md, '{*}meta[@property="dcterms:modified"]')
    modified.text = datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")
    items = {it.get("id"): it for it in manifest}
    spine = one(package, PACKAGE + "spine").findall(PACKAGE + "itemref")
    if not spine:
        raise ValueError("No chapters in reading order.")
    overall = one(md, '{*}meta[@property="media:duration"]')
    total = previous = count = 0
    for ref in spine:
        item = items[ref.get("idref")]
        overlay = item.get("media-overlay")
        previous, duration, n = chapter(
            files,
            item.attrib["href"],
            items[overlay].attrib["href"],
            original,
            new_audio,
            previous,
            rec.milliseconds,
        )
        count += n
        total += duration
        ET.SubElement(
            md, PACKAGE + "meta", property="media:duration", refines="#" + overlay
        ).text = clock(duration)
    overall.text = clock(total)
    ET.SubElement(md, PACKAGE + "meta", property="media:active-class").text = "playing"
    files["OEBPS/styles/style.css"] += b"\n.playing { background:#ffe5a6; color:#191408; }\n"
    files[OPF] = xml(package)
    with ZipFile(stage, "w", compression=ZIP_DEFLATED) as out:
        out.writestr("mimetype", files.pop("mimetype"), compress_type=ZIP_STORED)
        for name, data in files.items():
            out.writestr(name, data)
        out.write(rec.path, "OEBPS/" + new_audio, compress_type=ZIP_STORED)
    verify(stage, src, "OEBPS/" + new_audio, rec.path)
    print(
        f"  Checked {len(spine)} sections and {count} original clips. Last clip ends at {clock(previous)}."
    )
    return rec


def verify(stage, original, audio_name, recording):
    """Re-open the result and verify content, local resources and all fragment links."""
    with ZipFile(stage) as z, z.open(audio_name) as embedded, recording.open("rb") as audio:
        if (
            hashlib.file_digest(embedded, "sha256").digest()
            != hashlib.file_digest(audio, "sha256").digest()
        ):
            raise ValueError("Packaged audio differs from the checked recording.")
        names = set(z.namelist())
        ids = {}
        links = []
        for name in names:
            if not name.endswith((".smil", ".opf", ".xhtml")):
                continue
            doc = parse(z.read(name))
            if doc.tag == XHTML + "html" and list(doc.itertext()) != list(
                parse(original.read(name)).itertext()
            ):
                raise ValueError(f"Changed reading text in {name}.")
            ids[name] = set(doc.xpath("//@id"))
            for node in doc.iter():
                for attr in ("src", "href", f"{{{OPS}}}textref"):
                    if attr in node.attrib:
                        links.append((name, node.get(attr)))
        for name, link in links:
            rel, _, anchor = link.partition("#")
            dest = posixpath.normpath(posixpath.join(posixpath.dirname(name), rel)) if rel else name
            if dest not in names or (anchor and anchor not in ids.get(dest, set())):
                raise ValueError(f"Broken link in {name}: {link}")
