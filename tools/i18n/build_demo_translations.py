#!/usr/bin/env python3
"""Build en/ja translations for the AI demo catalogue from its fixed Chinese template.

Input : catalog source export (tools/catalog_i18n.py export) + demo-catalog-glossary.json
Output: figura-catalog-i18n/1 file for `catalog_i18n.py import`.

Facts are never paraphrased by a model: the height and names are taken from the Chinese
source and the glossary, and the sentence is a fixed, reviewed template per language.
A product whose description does not match the template exactly is left out (reported),
so a later manual edit in Chinese is never overwritten by a stale template translation.
"""
import argparse, json, pathlib, re, sys
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1]))
from catalog_i18n import source_sha, utf16_len, LIMITS  # noqa: E402

ZH = re.compile(r'^AI 生成概念圖｜展示商品\n\n「(?P<title>[^」]+)」收錄於《(?P<work>[^》]+)》，由 (?P<brand>.+?) 推出的(?P<category>.+?)概念款。'
                r'展示設定約高 (?P<h>\d+(?:\.\d+)?) 公分，附展示底座。\n\n角色、系列、品牌與商品圖為 AI 生成的展示內容。價格、規格與供應狀態供功能演示。$')
EN = ('AI-generated concept image | Demo product\n\n'
      '"{title}" is a {category} concept piece from the {work} series by {brand}. '
      'Displayed at approx. {h} cm tall, with a display base.\n\n'
      'The character, series, brand and product images are AI-generated demo content. '
      'Prices, specifications and availability are for feature demonstration only.')
JA = ('AI生成のコンセプト画像｜展示用商品\n\n'
      '「{title}」は『{work}』に収録された、{brand}の{category}コンセプトモデルです。'
      '展示設定は高さ約{h}cm、展示用台座付き。\n\n'
      'キャラクター・シリーズ・ブランド・商品画像はAIで生成した展示用コンテンツです。'
      '価格・仕様・在庫状況は機能デモ用です。')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--source', required=True); ap.add_argument('--glossary', required=True); ap.add_argument('--out', required=True)
    a = ap.parse_args()
    src = json.load(open(a.source, encoding='utf-8')); g = json.load(open(a.glossary, encoding='utf-8'))
    names = g['products']; masters = g['masters']
    out = {'schema': 'figura-catalog-i18n/1', 'note': 'AI demo catalogue. Template + glossary; facts (height, names) copied from the Chinese source. Review status CLAUDE_DRAFT until the author accepts.',
           'products': [], 'masters': []}
    skipped = []
    for p in src['products']:
        m = ZH.match(p['description'] or '')
        if not m or m['title'] != p['title'] or m['work'] != p['work'] or m['brand'] != p['brand'] or m['category'] != p['category'] or p.get('specNote'):
            skipped.append((p['title'], 'description does not match the demo template')); continue
        try:
            t = names[p['title']]; w = masters['WORK'][p['work']]; b = masters['BRAND'][p['brand']]; c = masters['CATEGORY'][p['category']]
        except KeyError as e:
            skipped.append((p['title'], f'no glossary entry for {e}')); continue
        entry = {'sourceSha': source_sha(p['title'], p['description'], None), 'sourceTitle': p['title'], 'review': 'CLAUDE_DRAFT'}
        for loc, tmpl in (('en', EN), ('ja', JA)):
            desc = tmpl.format(title=t[loc], work=w[loc], brand=b[loc], category=c[loc], h=m['h'])
            assert m['h'] in desc and 'AI' in desc
            for k, v in (('title', t[loc]), ('description', desc)):
                assert utf16_len(v) <= LIMITS[k], (p['title'], k)
            entry[loc] = {'title': t[loc], 'description': desc, 'specNote': None}
        out['products'].append(entry)
    # Only masters present in the source export; glossary gaps and leftovers are reported, not hidden.
    wanted = {(m['kind'], m['name']) for m in src.get('masters', [])}
    for kind, name in sorted(wanted):
        tr = masters.get(kind, {}).get(name)
        if not tr:
            skipped.append((f'{kind}:{name}', 'no glossary entry for master')); continue
        out['masters'].append({'kind': kind, 'sourceName': name, 'en': {'name': tr['en']}, 'ja': {'name': tr['ja']}, 'review': 'CLAUDE_DRAFT'})
    extra = sorted((k, n) for k, items in masters.items() for n in items if (k, n) not in wanted)
    for k, n in extra: print('  glossary master not in source (ignored):', k, n)
    json.dump(out, open(a.out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(f"products {len(out['products'])}, masters {len(out['masters'])}, skipped {len(skipped)}")
    for s in skipped: print('  skip', *s)
    return 1 if skipped else 0


if __name__ == '__main__':
    sys.exit(main())
