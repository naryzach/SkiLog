import sqlite3, sys, zlib, shutil, os
db = sys.argv[1]
con = sqlite3.connect(db)
rows = con.execute("select id, startTime, endTime, runCount, liftCount, pointCount from sessions order by startTime desc").fetchall()
print("sessions", [(r[0][:8],) + r[1:] for r in rows][:3])
sid = rows[0][0]
blob = con.execute("select data from track_blobs where sessionId=?", (sid,)).fetchone()[0]
raw = zlib.decompress(blob[4:])
pos = 0
def varint():
    global pos
    r = 0; sh = 0
    while True:
        b = raw[pos]; pos += 1
        r |= (b & 0x7F) << sh
        if not b & 0x80: return r
        sh += 7
def zz():
    v = varint()
    return (v >> 1) ^ -(v & 1)
n = varint()
t = []; p = 0
for _ in range(n): p += zz(); t.append(p)
lat = []; p = 0
for _ in range(n): p += zz(); lat.append(p / 1e7)
lon = []; p = 0
for _ in range(n): p += zz(); lon.append(p / 1e7)
alt = []; p = 0
for _ in range(n):
    p += zz(); alt.append(None if p < -10**17 else p / 100.0)
spd = [varint() for _ in range(n)]
acc = [varint() for _ in range(n)]
print("points", n)
for i in list(range(0, n, max(1, n // 40))):
    print(i, (t[i] - t[0]) // 1000, "s", round(lat[i], 5), round(lon[i], 5), alt[i], (spd[i] - 1) / 100.0 if spd[i] else None, (acc[i] - 1) / 10.0 if acc[i] else None)
