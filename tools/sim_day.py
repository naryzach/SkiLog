"""Generates believable ski days as GPX files (and a fix list for live emulator feeds).

usage: python -I sim_day.py <outdir>
"""
import math
import random
import sys
import os
from datetime import datetime, timedelta, timezone

M_PER_DEG_LAT = 111194.9


class Day:
    def __init__(self, seed, lat0, lon0, start, z0=1300.0, pos_noise=2.0, alt_noise=0.8, speed=True, heading=0.5):
        self.r = random.Random(seed)
        self.lat0, self.lon0 = lat0, lon0
        self.t = start
        self.x = self.y = 0.0
        self.z = z0
        self.pos_noise, self.alt_noise, self.with_speed = pos_noise, alt_noise, speed
        self.heading = heading
        self.fixes = []  # (time, lat, lon, ele, speed or None)

    def emit(self, spd):
        g = self.r.gauss
        lat = self.lat0 + (self.y + g(0, self.pos_noise)) / M_PER_DEG_LAT
        lon = self.lon0 + (self.x + g(0, self.pos_noise)) / (M_PER_DEG_LAT * math.cos(math.radians(self.lat0)))
        ele = self.z + g(0, self.alt_noise)
        s = max(0.0, spd + g(0, 0.12)) if self.with_speed else None
        self.fixes.append((self.t, lat, lon, ele, s))
        self.t += timedelta(seconds=1)

    def rest(self, n):
        for _ in range(n):
            self.emit(0.0)

    def queue(self, n):
        for i in range(n):
            moving = (i // 6) % 2 == 0
            if moving:
                self.x += math.cos(self.heading) * 0.8
                self.y += math.sin(self.heading) * 0.8
            self.emit(0.9 if moving else 0.0)

    def lift(self, rise, speed=3.0, pitch=0.38):
        horizontal = rise / pitch
        steps = max(1, int(math.hypot(horizontal, rise) / speed))
        dxy, dz = horizontal / steps, rise / steps
        for _ in range(steps):
            self.x += math.cos(self.heading) * dxy
            self.y += math.sin(self.heading) * dxy
            self.z += dz
            self.emit(dxy)

    def run(self, drop, avg=9.0, slope_deg=15.0, weave=25.0):
        slope = math.tan(math.radians(slope_deg))
        total = drop / slope
        travelled = 0.0
        phase = 0.0
        h0 = self.heading + math.pi
        sx, sy, sz = self.x, self.y, self.z
        speed = 2.0
        while travelled < total:
            target = avg * (1.0 + 0.45 * math.sin(phase / 3.0))
            speed += max(-2.5, min(2.5, target - speed))
            step = max(1.0, speed)
            travelled = min(total, travelled + step)
            lateral = weave * math.sin(travelled / 40.0)
            self.x = sx + math.cos(h0) * travelled - math.sin(h0) * lateral
            self.y = sy + math.sin(h0) * travelled + math.cos(h0) * lateral
            self.z = sz - travelled * slope
            phase += 1.0
            self.emit(step)

    def flat(self, n, speed=3.0):
        for _ in range(n):
            self.x += math.cos(self.heading) * speed
            self.y += math.sin(self.heading) * speed
            self.emit(speed)

    def lap(self, rise=300.0, run_speed=9.0, slope=15.0, lift_speed=3.0):
        self.queue(self.r.randint(20, 120))
        self.lift(rise, speed=lift_speed)
        self.rest(self.r.randint(10, 60))
        self.run(rise, avg=run_speed, slope_deg=slope)
        self.rest(self.r.randint(5, 30))

    def write_gpx(self, path, name):
        with open(path, 'w', encoding='utf-8', newline='\n') as f:
            f.write('<?xml version="1.0" encoding="UTF-8"?>\n')
            f.write('<gpx version="1.1" creator="sim_day.py" xmlns="http://www.topografix.com/GPX/1/1">\n')
            f.write('  <trk>\n    <name>%s</name>\n    <trkseg>\n' % name)
            for t, lat, lon, ele, s in self.fixes:
                ext = '<extensions><speed>%.2f</speed></extensions>' % s if s is not None else ''
                f.write('      <trkpt lat="%.7f" lon="%.7f"><ele>%.2f</ele><time>%s</time>%s</trkpt>\n' % (lat, lon, ele, t.strftime('%Y-%m-%dT%H:%M:%SZ'), ext))
            f.write('    </trkseg>\n  </trk>\n</gpx>\n')


def full_day(seed, lat0, lon0, date, laps, lunch_after, **kw):
    start = datetime(date[0], date[1], date[2], 16, 5, 0, tzinfo=timezone.utc)
    d = Day(seed, lat0, lon0, start, **kw)
    d.rest(120)
    for i in range(laps):
        d.lap(rise=d.r.choice([250, 300, 350, 420, 500]), run_speed=d.r.uniform(6, 12), slope=d.r.uniform(11, 22), lift_speed=d.r.choice([2.2, 3.0, 4.5]))
        if i == lunch_after:
            d.rest(2400)  # lunch
    d.rest(300)
    return d


if __name__ == '__main__':
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    # Crystal Mountain, WA - a long day with lunch
    full_day(11, 46.9278, -121.4820, (2026, 1, 17), 13, 6).write_gpx(os.path.join(out, 'crystal-2026-01-17.gpx'), 'Morning Ski')
    # a second, shorter day at Crystal
    full_day(12, 46.9278, -121.4820, (2026, 2, 7), 9, 4, alt_noise=0.8).write_gpx(os.path.join(out, 'crystal-2026-02-07.gpx'), 'Ski')
    # Stevens Pass, GPS-only altitude noise, no speed column (like an export from another app)
    full_day(21, 47.7447, -121.0890, (2026, 2, 21), 10, 5, alt_noise=3.5, pos_noise=2.5, speed=False).write_gpx(os.path.join(out, 'stevens-2026-02-21.gpx'), 'Stevens Pass')
    # Snoqualmie (Summit) on a different day
    full_day(31, 47.4240, -121.4160, (2025, 12, 28), 8, 3).write_gpx(os.path.join(out, 'summit-2025-12-28.gpx'), 'Summit')
    # some hill nobody has heard of (north of Spokane-ish, nothing in the catalogue)
    full_day(41, 48.2500, -117.0500, (2026, 3, 8), 5, 99, z0=900.0).write_gpx(os.path.join(out, 'unknown-hill-2026-03-08.gpx'), 'Local hill')
    # a short live-feed test: queue, a lift, a rest, a run
    live = Day(5, 46.9278, -121.4820, datetime(2026, 3, 20, 17, 0, 0, tzinfo=timezone.utc), z0=1250.0, speed=False, alt_noise=0.5, pos_noise=1.0)
    live.queue(15)
    live.lift(150.0, speed=3.5)
    live.rest(8)
    live.run(150.0, avg=9.0, slope_deg=14.0)
    live.rest(8)
    with open(os.path.join(out, 'live-feed.csv'), 'w', newline='\n') as f:
        for t, lat, lon, ele, s in live.fixes:
            f.write('%.7f,%.7f,%.1f\n' % (lon, lat, ele))
    print('done', len(live.fixes), 'live fixes')
