"""Synthesises the powers' own sounds (original, no samples): mono 44.1 kHz, encoded to Ogg Vorbis with ffmpeg.

Each is the recognition sound or the tail its power asks for in the power identity pass:

  tk_tension           a string taking load (telekinesis grips)
  tk_snap              the lines snapping straight (a release, a thrown body's contact)
  singularity_whistle  a narrowing, rising whistle that cuts off dead
  singularity_click    one dry click after it
  black_sun_choir      a deep choral tone that loses its higher notes as the disk closes (5.5 s)
  stasis_escapement    an escapement ticking, slowing, stopping
  stasis_restart       the single tick as time restarts, with a breath of air
  cleave_wire          a high wire travelling outward
  zenith_chord         a held chord swelling while the sun grows (8.5 s)
  starfall_howl        a falling rock's howl, cut by the impact (1.25 s)
  rewind_hand          a ratchet turning backward
  rewind_tick          one clean forward tick and a small bell

Usage: python art/powers/make_sounds.py   (needs numpy and ffmpeg on the PATH)
"""
import math
import pathlib
import subprocess
import tempfile
import wave

import numpy as np

OUT = pathlib.Path(__file__).resolve().parents[2] / "src/main/resources/assets/axthers_heros/sounds/core/power"
SR = 44100
RNG = np.random.default_rng(20261205)


def t_axis(seconds):
    return np.arange(int(seconds * SR)) / SR


def env(n, attack, release, curve=1.0):
    e = np.ones(n)
    a = max(1, int(attack * SR))
    r = max(1, int(release * SR))
    e[:a] = np.linspace(0, 1, a) ** curve
    e[-r:] *= np.linspace(1, 0, r) ** curve
    return e


def decay(n, tau):
    return np.exp(-np.arange(n) / SR / tau)


def sweep(f0, f1, seconds, exp=True):
    t = t_axis(seconds)
    if exp:
        f = f0 * (f1 / f0) ** (t / seconds)
    else:
        f = f0 + (f1 - f0) * t / seconds
    phase = 2 * np.pi * np.cumsum(f) / SR
    return np.sin(phase), f


def bandpass(x, centers, q):
    """A biquad band-pass whose centre may move sample by sample (an array of centres)."""
    y = np.zeros_like(x)
    x1 = x2 = y1 = y2 = 0.0
    centers = np.broadcast_to(centers, x.shape)
    for i in range(len(x)):
        w0 = 2 * math.pi * min(centers[i], SR * 0.45) / SR
        alpha = math.sin(w0) / (2 * q)
        b0, b2 = alpha, -alpha
        a0, a1, a2 = 1 + alpha, -2 * math.cos(w0), 1 - alpha
        yi = (b0 * x[i] + b2 * x2 - a1 * y1 - a2 * y2) / a0
        x2, x1 = x1, x[i]
        y2, y1 = y1, yi
        y[i] = yi
    return y


def click(n, at, width=0.0015, gain=1.0, tone=0.0, ring=0.0):
    out = np.zeros(n)
    i = int(at * SR)
    w = max(2, int(width * SR))
    if i >= n:
        return out
    burst = RNG.standard_normal(min(w, n - i)) * np.linspace(1, 0, min(w, n - i)) ** 2
    out[i:i + len(burst)] += burst * gain
    if tone > 0:
        m = min(int(ring * SR) if ring > 0 else w * 8, n - i)
        tt = np.arange(m) / SR
        out[i:i + m] += np.sin(2 * np.pi * tone * tt) * np.exp(-tt / max(ring, 0.004)) * gain * 0.6
    return out


def normalize(x, peak=0.89):
    m = np.max(np.abs(x))
    return x if m == 0 else x / m * peak


def write(name, x):
    OUT.mkdir(parents=True, exist_ok=True)
    x = normalize(x)
    # a few milliseconds of fade at the very ends, so nothing starts or stops with a click
    f = min(len(x) // 4, int(0.004 * SR))
    x[:f] *= np.linspace(0, 1, f)
    x[-f:] *= np.linspace(1, 0, f)
    pcm = (x * 32767).astype(np.int16)
    with tempfile.TemporaryDirectory() as tmp:
        wav = pathlib.Path(tmp) / (name + ".wav")
        with wave.open(str(wav), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(SR)
            w.writeframes(pcm.tobytes())
        subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(wav), "-c:a", "libvorbis", "-q:a", "5", str(OUT / (name + ".ogg"))], check=True)


# ---------------------------------------------------------------- the sounds

def tk_tension():
    s = 1.1
    t = t_axis(s)
    n = len(t)
    # a stretched string: inharmonic partials, pulled slowly sharp as it takes the load
    bend = 1 + 0.06 * (t / s)
    x = sum(a * np.sin(2 * np.pi * f * bend * t + p) for f, a, p in ((196, 1.0, 0), (402, 0.55, 1.1), (611, 0.3, 2.3), (836, 0.18, 0.4)))
    x *= 0.6 + 0.4 * np.sin(2 * np.pi * 7 * t) ** 2
    # the creak: friction catching faster and faster
    creak = np.zeros(n)
    at = 0.05
    while at < s - 0.05:
        creak += click(n, at, 0.002, 0.5, tone=1400, ring=0.01)
        at += 0.06 * (1 - 0.6 * at / s)
    x = x * env(n, 0.04, 0.25) + creak * env(n, 0.01, 0.3)
    write("tk_tension", x)


def tk_snap():
    s = 0.35
    n = int(s * SR)
    x = click(n, 0.006, 0.0015, 1.0)
    thwip, _ = sweep(2200, 520, 0.07)
    o = int(0.006 * SR)
    x[o:o + len(thwip)] += thwip * np.exp(-np.arange(len(thwip)) / SR / 0.025) * 0.7
    t = t_axis(s)
    x += np.sin(2 * np.pi * 92 * t) * np.exp(-t / 0.06) * 0.6
    write("tk_snap", x)


def singularity_whistle():
    s = 4.3
    t = t_axis(s)
    n = len(t)
    tone, f = sweep(240, 2600, s)
    # the band narrows as it rises: wide breathy noise at first, a pure whistle at the end
    noise = RNG.standard_normal(n)
    q = np.linspace(1.5, 30, n)
    narrow = np.zeros(n)
    # the filter with a moving centre and a fixed mid Q, blended with the pure tone as it tightens
    band = bandpass(noise, f, 6.0)
    mix = (t / s) ** 1.5
    x = band * (1 - mix) * 0.8 + tone * (0.25 + 0.75 * mix)
    x *= np.linspace(0.15, 1.0, n) ** 1.3
    # cut off dead
    write("singularity_whistle", x)


def singularity_click():
    s = 0.3
    n = int(s * SR)
    x = click(n, 0.005, 0.0012, 1.0, tone=2600, ring=0.006) + click(n, 0.021, 0.001, 0.7, tone=1900, ring=0.005)
    t = t_axis(s)
    x += np.sin(2 * np.pi * 70 * t) * np.exp(-t / 0.02) * 0.4
    write("singularity_click", x)


def black_sun_choir():
    s = 6.5
    t = t_axis(s)
    n = len(t)
    close = 5.5
    x = np.zeros(n)
    # a low "aah" from three voices a fifth and an octave apart, each slightly out of tune with its neighbours
    for root in (55.0, 82.4, 110.0):
        for detune in (-0.004, 0.0, 0.005):
            f0 = root * (1 + detune)
            vib = 1 + 0.004 * np.sin(2 * np.pi * (5.1 + detune * 200) * t)
            for h in range(1, 28):
                fh = f0 * h
                if fh > 6000:
                    break
                # vowel formants near 700 and 1150 Hz
                formant = math.exp(-((fh - 700) / 260) ** 2) + 0.7 * math.exp(-((fh - 1150) / 300) ** 2) + 0.35 / h
                # the higher notes drop out one by one as the disk closes
                gone = np.clip((t - close * (1 - fh / 6000) ** 0.7) / 0.5, 0, 1)
                x += formant * np.sin(2 * np.pi * fh * vib * t + h) * (1 - gone)
    x *= env(n, 0.8, 0.9)
    write("black_sun_choir", x)


def stasis_escapement():
    s = 1.3
    n = int(s * SR)
    x = np.zeros(n)
    at, gap = 0.02, 0.1
    k = 0
    while at < 0.7:
        x += click(n, at, 0.0012, 0.9 if k % 2 == 0 else 0.6, tone=3200 if k % 2 == 0 else 2700, ring=0.03)
        at += gap
        gap *= 1.22
        k += 1
    # the last tick, held: a faint ring left in the air
    x += click(n, at, 0.0015, 1.0, tone=2900, ring=0.35)
    write("stasis_escapement", x)


def stasis_restart():
    s = 0.7
    n = int(s * SR)
    x = click(n, 0.01, 0.0015, 1.0, tone=3000, ring=0.04)
    t = t_axis(s)
    air = bandpass(RNG.standard_normal(n), np.linspace(400, 2400, n), 1.5) * np.clip((t - 0.02) / 0.15, 0, 1) * np.exp(-np.clip(t - 0.15, 0, None) / 0.18)
    x += air * 0.5
    write("stasis_restart", x)


def cleave_wire():
    s = 1.6
    t = t_axis(s)
    n = len(t)
    tone, f = sweep(3900, 2500, s)
    x = tone + 0.35 * np.sin(2 * np.pi * np.cumsum(f * 2.01) / SR) + 0.15 * np.sin(2 * np.pi * np.cumsum(f * 0.5) / SR)
    x *= 0.75 + 0.25 * np.sin(2 * np.pi * 38 * t)
    x *= np.exp(-t / 0.7) * env(n, 0.01, 0.2)
    hiss = bandpass(RNG.standard_normal(n), f * 0.9, 4.0) * np.exp(-t / 0.4) * 0.35
    write("cleave_wire", x + hiss)


def zenith_chord():
    s = 8.5
    t = t_axis(s)
    n = len(t)
    x = np.zeros(n)
    # a major chord, swelling and brightening while the sun grows
    bright = (t / s) ** 1.2
    for f0, a in ((110.0, 1.0), (164.8, 0.8), (277.2, 0.6), (329.6, 0.5), (440.0, 0.3)):
        for h in range(1, 9):
            w = a / h * (0.35 + 0.65 * bright if h > 2 else 1)
            x += w * np.sin(2 * np.pi * f0 * h * (1 + 0.002 * np.sin(2 * np.pi * 0.7 * t)) * t + h * f0)
    shimmer = bandpass(RNG.standard_normal(n), 3500, 3.0) * bright * 0.25
    x = (x + shimmer) * (0.25 + 0.75 * (t / s) ** 1.5) * env(n, 0.5, 0.3)
    write("zenith_chord", x)


def starfall_howl():
    s = 1.4
    t = t_axis(s)
    n = len(t)
    impact = 1.25
    centre = 180 * (800 / 180) ** np.clip(t / impact, 0, 1)
    howl = bandpass(RNG.standard_normal(n), centre, 3.0)
    rumble = np.sin(2 * np.pi * 42 * t) * 0.6 + bandpass(RNG.standard_normal(n), 90, 1.2) * 0.8
    grow = np.clip(t / impact, 0, 1) ** 2
    x = (howl * 1.2 + rumble) * grow
    # cut by the impact, a short tail
    after = t > impact
    x[after] *= np.exp(-(t[after] - impact) / 0.03)
    write("starfall_howl", x)


def rewind_hand():
    s = 1.5
    n = int(s * SR)
    x = np.zeros(n)
    t = t_axis(s)
    # ratchet clicks, each played backward: a swell cut off sharp
    at = 0.05
    while at < s - 0.1:
        m = int(0.045 * SR)
        i = int(at * SR)
        tt = np.arange(m) / SR
        tick = np.sin(2 * np.pi * 2300 * tt) * np.exp(-(0.045 - tt) / 0.012) + RNG.standard_normal(m) * np.exp(-(0.045 - tt) / 0.004) * 0.6
        x[i:i + m] += tick[:max(0, min(m, n - i))]
        at += 0.1
    # a bell heard in reverse under it
    bell = sum(np.sin(2 * np.pi * f * t) / k for k, f in enumerate((660, 1320, 1985, 2650), start=1))
    x += bell * np.exp(-(s - t) / 0.5) * 0.4
    write("rewind_hand", x)


def rewind_tick():
    s = 0.7
    n = int(s * SR)
    t = t_axis(s)
    x = click(n, 0.005, 0.0015, 1.0, tone=2400, ring=0.03)
    x += sum(np.sin(2 * np.pi * f * t) / k for k, f in enumerate((1760, 3520, 5280), start=1)) * np.exp(-t / 0.3) * 0.35
    write("rewind_tick", x)


SOUNDS = [tk_tension, tk_snap, singularity_whistle, singularity_click, black_sun_choir, stasis_escapement, stasis_restart,
          cleave_wire, zenith_chord, starfall_howl, rewind_hand, rewind_tick]

if __name__ == "__main__":
    for make in SOUNDS:
        make()
        print("wrote", make.__name__)
