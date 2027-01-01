"""Rebuild the optional fast faces with CPython 3.12, fonttools==4.61.1.
No network, corpus, user content or build-time Python dependency.
"""
from pathlib import Path
import hashlib
from fontTools import subset
from fontTools.ttLib import TTFont

root = Path(__file__).resolve().parents[1]/'app/src/main/assets/typefaces'
# GB 2312 and JIS X 0208 cover common prose. Keep punctuation, phonetics,
# basic Latin, kana, compatibility forms and every available layout feature.
points = set(range(0x400)) | set(range(0x2000,0x2100)) | set(range(0x3000,0x3200))
points.update(range(0xFE10,0x10000))
for codec in ('gb2312','euc_jp'):
    for i in range(0xA1,0xFF):
        for j in range(0xA1,0xFF):
            points.update(map(ord, bytes([i,j]).decode(codec,'ignore')))

for style in ('Serif','Sans'):
    source = root/f'Noto{style}CJKsc-Regular.otf'
    family = 'QuillLeaf Text '+style
    ps = 'QuillLeafText'+style+'-Regular'
    font = TTFont(source, recalcTimestamp=False)
    opts = subset.Options()
    opts.layout_features = ['*']
    opts.name_IDs = ['*']
    opts.name_languages = ['*']
    opts.notdef_outline = True
    sub = subset.Subsetter(options=opts)
    sub.populate(unicodes=points)
    sub.subset(font)
    names = {1:family, 3:ps, 4:family+' Regular', 6:ps, 16:family, 18:family, 21:family}
    for n in font['name'].names:
        if n.nameID in names:
            n.string = names[n.nameID].encode(n.getEncoding())
    cff = font['CFF '].cff
    cff.fontNames[0] = ps
    top = cff.topDictIndex[0]
    top.FamilyName = family
    top.FullName = family+' Regular'
    for i,fd in enumerate(top.FDArray):
        fd.FontName = ps+'-'+str(i)
    out = root/(ps+'.otf')
    font.save(out)
    small = TTFont(out)
    full = TTFont(source)
    cmap = small.getBestCmap()
    orig = full.getBestCmap()
    # Shaping closure can retain additional aliases to the same glyph.
    assert points.intersection(orig) <= set(cmap) <= set(orig)
    for table in ('hmtx','vmtx'):
        assert all(small[table][name] == full[table][orig[cp]] for cp,name in cmap.items())
    assert set('vert vrt2'.split()) <= {f.FeatureTag for f in small['GSUB'].table.FeatureList.FeatureRecord}
    print(out.name,len(cmap),out.stat().st_size,hashlib.sha256(out.read_bytes()).hexdigest(),flush=True)
