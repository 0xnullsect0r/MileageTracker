#!/usr/bin/env python3
# Usage: python3 scripts/gen-gpx-fixtures.py core/src/test/resources/gpx
# Generates small synthetic GPX fixtures for :core tests. Reference = true path length (metres).
import math, random, sys, datetime, os
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
LAT0, LNG0 = 47.6, -122.3
def to_ll(x, y):
    return LAT0 + y / 111320.0, LNG0 + x / (111320.0 * math.cos(math.radians(LAT0)))
def route(segs):
    """segs: list of (heading_deg, length_m). Returns polyline points every 1 m with cumulative length."""
    pts=[(0.0,0.0)]; x=y=0.0
    for h,l in segs:
        n=int(l)
        for i in range(n):
            x+=math.sin(math.radians(h)); y+=math.cos(math.radians(h)); pts.append((x,y))
    return pts
def write(name, fixes, ref, desc):
    t0=datetime.datetime(2026,12,1,8,0,0,tzinfo=datetime.timezone.utc)
    with open(f"{out}/{name}.gpx","w") as f:
        f.write('<?xml version="1.0"?>\n<gpx version="1.1" creator="logbook-fixture" xmlns="http://www.topografix.com/GPX/1/1">\n')
        f.write(f'<metadata><desc>{desc}</desc><keywords>reference={ref:.1f}</keywords></metadata>\n<trk><trkseg>\n')
        for (t,x,y,acc,spd) in fixes:
            lat,lng=to_ll(x,y)
            ts=(t0+datetime.timedelta(seconds=t)).strftime("%Y-%m-%dT%H:%M:%SZ")
            f.write(f'<trkpt lat="{lat:.7f}" lon="{lng:.7f}"><time>{ts}</time><extensions><acc>{acc:.1f}</acc><speed>{spd:.2f}</speed></extensions></trkpt>\n')
        f.write('</trkseg></trk></gpx>\n')
def drive(pts, speeds, noise, acc, rnd, stops=(), tunnel=None, dt=2):
    """speeds: m/s constant; stops: list of (at_m, seconds); tunnel: (from_m, to_m) no fixes."""
    fixes=[]; t=0; s=0.0; L=len(pts)-1; stops=list(stops)
    while s < L:
        if stops and s>=stops[0][0]:
            at,dur=stops.pop(0)
            for k in range(0,dur,dt):
                x,y=pts[int(s)]; fixes.append((t, x+rnd.gauss(0,noise), y+rnd.gauss(0,noise), acc, abs(rnd.gauss(0,0.2)))); t+=dt
        x,y=pts[int(s)]
        if not (tunnel and tunnel[0]<=s<=tunnel[1]):
            fixes.append((t, x+rnd.gauss(0,noise), y+rnd.gauss(0,noise), acc, speeds+rnd.gauss(0,0.3)))
        t+=dt; s+=speeds*dt
    x,y=pts[L]; fixes.append((t,x,y,acc,0.0))
    return fixes
r=random.Random(7)
hw=route([(80,6000),(95,5000),(110,4000)])
write("highway", drive(hw,30,3,5,r), len(hw)-1, "15 km of highway at 30 m/s, 2 s fixes, 3 m noise")
urb=[]
for i in range(10): urb.append((0 if i%2==0 else 90, 500))
up=route(urb)
write("urban_drift", drive(up,11,4,8,r,stops=[(500*k+250,90) for k in range(1,9)]), len(up)-1, "5 km grid with eight 90 s stops: drift at lights")
tn=route([(0,12000),(20,13000)])
write("tunnel_gap", drive(tn,18,3,6,r,tunnel=(11000,12500)), len(tn)-1, "25 km with a 1.5 km tunnel (83 s without fixes)")
jp=route([(45,10000)])
f=drive(jp,28,3,5,r)
bad=[]
for k,i in enumerate((30,80,130)):
    t,x,y,a,s=f[i]; f.insert(i+1,(t+1,x+2000*(k+1),y-1500,6,28))
t,x,y,a,s=f[150]; f.insert(151,(t+1,x+300,y+300,80,28))
write("jump_outlier", f, len(jp)-1, "10 km with three km-scale jumps and one 80 m-accuracy fix")
