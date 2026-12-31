"""Self-contained synthetic EPUB fixture for the offline browser harness.

The prose, titles and artwork are invented for layout tests only. This module
does not contain or contact a real account, server, book or user resource.
"""

from __future__ import annotations

import io
import struct
import zipfile
import zlib


CHAPTERS = ("风从海上来", "駅の向こう", "冬夜的信")
TEXTS = (
    "天色将明，潮水缓慢地退了下去。我沿着石阶走向码头，听见远处传来第一班渡船的汽笛声。",
    "小镇还没有醒来。面包铺门前的长椅上，落着几片带露的银杏叶。",
    "“今天也要出海吗？”她把一封信放到窗台上，抬头看了看云。",
    "风的方向变了。白色的鸟群掠过屋顶，消失在山与海的交界处。",
)


def _png_chunk(tag: bytes, data: bytes) -> bytes:
    return (
        struct.pack(">I", len(data))
        + tag
        + data
        + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
    )


def _synthetic_art(width: int = 360, height: int = 510) -> bytes:
    """A small synthetic gradient image; no fonts or external artwork."""
    rows = bytearray()
    for y in range(height):
        rows.append(0)
        for x in range(width):
            rows.extend((
                40 + (y * 70) // height,
                70 + (x * 55) // width,
                80 + ((x + y) * 35) // (width + height),
            ))
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", header)
        + _png_chunk(b"IDAT", zlib.compress(bytes(rows), 9))
        + _png_chunk(b"IEND", b"")
    )


def epub() -> bytes:
    """Build the synthetic three-chapter EPUB used by the browser tests."""
    buf = io.BytesIO()
    art = _synthetic_art()
    with zipfile.ZipFile(buf, "w") as archive:
        archive.writestr("mimetype", "application/epub+zip")
        archive.writestr(
            "META-INF/container.xml",
            '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container" '
            'version="1.0"><rootfiles><rootfile full-path="content.opf" '
            'media-type="application/oebps-package+xml"/></rootfiles></container>',
        )
        archive.writestr("art.png", art)
        manifest = ""
        spine = ""
        toc = ""
        for i, title in enumerate(CHAPTERS):
            manifest += f'<item id="c{i}" href="c{i}.xhtml" media-type="application/xhtml+xml"/>'
            spine += f'<itemref idref="c{i}"/>'
            toc += f'<li><a href="c{i}.xhtml">{title}</a></li>'
            style = "html,body {writing-mode:vertical-rl}" if i == 1 else ""
            body = "".join(
                f"<p>{n + 1}　{TEXTS[n % 4]}</p>" for n in range(48)
            )
            archive.writestr(
                f"c{i}.xhtml",
                f'<html xmlns="http://www.w3.org/1999/xhtml" '
                f'xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh">'
                f'<head><title>{title}</title><style>{style} '
                'h1{font-size:1.32em}p{text-align:justify}'
                'img{width:22%;float:right;margin:0 0 8px 10px}'
                '</style></head><body>'
                f'<h1>{title}</h1><img src="art.png" alt="合成插图"/>'
                '<p><ruby>海辺<rt>うみべ</rt></ruby>の朝。'
                '<ruby>潮汐<rt>cháo xī</rt></ruby>将至。'
                '<a epub:type="noteref" href="#note">[注]</a></p>'
                f'{body}<aside id="note" epub:type="footnote">'
                '合成脚注：本书仅用于排版测试。</aside></body></html>',
            )
        archive.writestr(
            "nav.xhtml",
            '<html xmlns="http://www.w3.org/1999/xhtml" '
            'xmlns:epub="http://www.idpf.org/2007/ops"><head><title>目录</title></head>'
            f'<body><nav epub:type="toc"><ol>{toc}</ol></nav></body></html>',
        )
        archive.writestr(
            "content.opf",
            '<package xmlns="http://www.idpf.org/2007/opf" version="3.0" '
            'unique-identifier="uid"><metadata '
            'xmlns:dc="http://purl.org/dc/elements/1.1/">'
            '<dc:identifier id="uid">urn:uuid:5fba17a5-5bdb-4ab8-a92e-3f16c5e08fa4</dc:identifier>'
            '<dc:title>合成测试</dc:title><dc:language>zh</dc:language>'
            '<meta property="dcterms:modified">2025-01-01T00:00:00Z</meta></metadata>'
            '<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" '
            'properties="nav"/><item id="art" href="art.png" media-type="image/png"/>'
            f'{manifest}</manifest><spine>{spine}</spine></package>',
        )
    return buf.getvalue()


data = epub()
