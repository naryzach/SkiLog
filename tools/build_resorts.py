"""Turns the Wikidata ski-resort dump into the compact resorts.tsv the app bundles.

The dump comes from the public Wikidata SPARQL endpoint (CC0 data): every item that is an instance of
"ski resort" (Q130003) or a subclass, with its coordinates, country, administrative area and label.

usage: python -I build_resorts.py <all.json> <out.tsv>
Columns: qid <TAB> name <TAB> lat <TAB> lon <TAB> country <TAB> region
"""
import json
import re
import sys
from collections import OrderedDict

src, out = sys.argv[1], sys.argv[2]
data = json.load(open(src, encoding="utf-8"))["results"]["bindings"]

# Corrections to the dump, because these gave a day the wrong name.
DROP = {
    "Q1474937",  # Furi, a part of Zermatt
    "Q7640544",  # Sunnegga Paradise, a part of Zermatt, and in the wrong place
    "Q137049480",  # Powder Haven, a private part of Powder Mountain in Utah, placed near Whistler
}
ADD = [
    # The town's id. The place is the middle of the ski area, so that every lift on the Swiss side is closest to it.
    ["Q27494", "Zermatt", 45.99, 7.75, "Switzerland", "Canton of Valais"],
]

SUFFIXES = (" ski area", " ski resort", " ski & snowboard area", " resort")


def clean(name):
    """Drops generic trailing words ("Stevens Pass Ski Area" -> "Stevens Pass") but never leaves a stub."""
    low = name.lower()
    for suf in SUFFIXES:
        if low.endswith(suf) and len(name) - len(suf) >= 4:
            return name[: -len(suf)].strip()
    return name


rows = OrderedDict()
for b in data:
    qid = b["item"]["value"].rsplit("/", 1)[1]
    name = b.get("itemLabel", {}).get("value", "").strip()
    if not name or re.fullmatch(r"Q\d+", name):
        continue  # no real label
    m = re.fullmatch(r"Point\((-?[\d.]+) (-?[\d.]+)\)", b["coord"]["value"])
    if not m:
        continue
    lon, lat = float(m.group(1)), float(m.group(2))
    if not (-90 <= lat <= 90 and -180 <= lon <= 180) or (lat == 0 and lon == 0):
        continue
    country = b.get("countryLabel", {}).get("value", "").strip()
    adm = b.get("admLabel", {}).get("value", "").strip()
    if re.fullmatch(r"Q\d+", country):
        country = ""
    if re.fullmatch(r"Q\d+", adm):
        adm = ""
    name = clean(name)
    cur = rows.get(qid)
    if cur is None:
        rows[qid] = [qid, name, lat, lon, country, adm]
    else:
        if not cur[4] and country:
            cur[4] = country
        if not cur[5] and adm:
            cur[5] = adm

# collapse duplicates (same name within ~2 km)
kept = []
for qid, name, lat, lon, country, adm in [r for r in rows.values() if r[0] not in DROP] + ADD:
    dup = False
    for k in kept:
        if k[1].lower() == name.lower() and abs(k[2] - lat) < 0.02 and abs(k[3] - lon) < 0.03:
            dup = True
            break
    if not dup:
        kept.append([qid, name, lat, lon, country, adm])

kept.sort(key=lambda r: (r[4], r[1]))
with open(out, "w", encoding="utf-8", newline="\n") as f:
    for qid, name, lat, lon, country, adm in kept:
        f.write("%s\t%s\t%.5f\t%.5f\t%s\t%s\n" % (qid, name.replace("\t", " "), lat, lon, country.replace("\t", " "), adm.replace("\t", " ")))
print("wrote", len(kept), "resorts")
