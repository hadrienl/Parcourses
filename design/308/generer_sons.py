#!/usr/bin/env python3
"""Synthétise les sonneries candidates du ticket #308, sans dépendance ni échantillon extérieur.

Usage : python3 design/308/generer_sons.py [dossier]   (défaut : design/308/sons)

Chaque fichier est une cellule de 4 s, mono, 44,1 kHz, 16 bits. Les résonances qui dépassent la fin sont repliées au
début : la cellule boucle sans clic. Le hasard est fixé, deux exécutions donnent le même fichier.
"""
import math
import random
import struct
import sys
import wave
from pathlib import Path

RATE = 44100
LENGTH = 4 * RATE
TAU = 2 * math.pi


def strike(out, at, partials, gain=1.0, attack=0.001):
    """Ajoute un choc : partiels (fréquence, amplitude, durée de chute à -60 dB), repliés sur la boucle."""
    start = int(at * RATE)
    for freq, amp, t60 in partials:
        decay = math.exp(-6.908 / (t60 * RATE))
        level = gain * amp
        step = TAU * freq / RATE
        for i in range(min(int(t60 * RATE), LENGTH)):
            rise = min(1.0, i / (attack * RATE))
            out[(start + i) % LENGTH] += level * rise * math.sin(step * i)
            level *= decay


def noise_tap(out, at, gain, t60, seed):
    """Bruit bref du contact (bois, métal), adouci par un filtre passe-bas d'ordre 1."""
    rng = random.Random(seed)
    decay = math.exp(-6.908 / (t60 * RATE))
    last = 0.0
    for i in range(int(t60 * RATE)):
        last += 0.45 * (rng.uniform(-1, 1) - last)
        out[(int(at * RATE) + i) % LENGTH] += gain * last
        gain *= decay


def minuterie():
    """Minuterie mécanique : un marteau frappe vite un petit timbre, deux salves par boucle."""
    out = [0.0] * LENGTH
    bell = [(2150, 1.0, 0.45), (2163, 0.6, 0.45), (3480, 0.55, 0.3), (5230, 0.35, 0.18), (7100, 0.15, 0.1)]
    for burst in (0.0, 2.0):
        for n in range(30):
            strike(out, burst + n / 22, bell, 0.8 + 0.2 * (n % 2))
    return out


def clochette():
    """Clochette du passe : deux coups nets, comme pour annoncer un plat."""
    out = [0.0] * LENGTH
    bell = [(1865, 1.0, 1.9), (1869, 0.7, 1.7), (3950, 0.5, 0.9), (6480, 0.3, 0.45), (9200, 0.12, 0.2)]
    for at, gain in ((0.0, 1.0), (0.32, 0.9), (2.0, 1.0), (2.32, 0.9)):
        strike(out, at, bell, gain)
        noise_tap(out, at, 0.25 * gain, 0.012, 7)
    return out


def triangle():
    """Triangle du dîner : un roulement qui accélère, puis un grand coup qui résonne."""
    out = [0.0] * LENGTH
    steel = [(1480, 0.45, 1.2), (2530, 1.0, 1.4), (2541, 0.6, 1.3), (4120, 0.6, 0.9), (6050, 0.35, 0.6), (8300, 0.2, 0.3)]
    at, gap = 0.0, 0.2
    while at < 2.0:
        strike(out, at, steel, 0.35 + 0.2 * at)
        at += gap
        gap = max(0.075, gap * 0.88)
    strike(out, 2.25, steel, 1.1)
    return out


def bouilloire():
    """Bouilloire : le sifflet monte, tient en tremblant, puis retombe."""
    out = [0.0] * LENGTH
    rng = random.Random(308)
    phase = low = 0.0
    for i in range(LENGTH):
        t = i / RATE
        rise, fall = min(1.0, t / 0.9), min(1.0, max(0.0, 3.5 - t) / 0.45)
        env = (rise * fall) ** 1.5
        freq = 1500 + 950 * (1 - (1 - rise) ** 2) - 500 * (1 - fall) + 22 * math.sin(TAU * 11 * t)
        phase += TAU * freq / RATE
        low += 0.3 * (rng.uniform(-1, 1) - low)
        tremble = 1 + 0.25 * math.sin(TAU * 11 * t + 1)
        tone = math.sin(phase) + 0.35 * math.sin(1.26 * phase) + 0.2 * math.sin(2 * phase)
        out[i] = env * (tremble * tone + 0.5 * low)
    return out


def casserole():
    """Casserole et cuillère en bois : un rythme de tambour, « à table ! »."""
    out = [0.0] * LENGTH
    pan = [(640, 1.0, 0.5), (1015, 0.8, 0.42), (1610, 0.75, 0.32), (2380, 0.5, 0.22), (3340, 0.3, 0.14)]
    lid = [(p * 1.42, a, t * 0.8) for p, a, t in pan]
    beat = 0.25
    pattern = ((0, pan, 1), (1, pan, 0.6), (1.5, pan, 0.6), (2, lid, 1), (3, pan, 0.7), (4, pan, 1), (5, lid, 0.8), (6, lid, 1))
    for bar in (0.0, 8 * beat):
        for n, (step, body, gain) in enumerate(pattern):
            strike(out, bar + step * beat, body, gain)
            noise_tap(out, bar + step * beat, 0.7 * gain, 0.03, n)
    return out


def verres():
    """Verres accordés : une petite mélodie claire, la plus douce de la sélection."""
    out = [0.0] * LENGTH
    notes = {"mi": 1318.5, "sol": 1568.0, "la": 1760.0, "do": 2093.0}
    melody = ((0, "sol"), (0.25, "la"), (0.5, "do"), (1.0, "la"), (1.25, "do"), (2, "sol"), (2.25, "la"), (2.5, "do"), (3, "mi"), (3.25, "sol"))
    for at, name in melody:
        f = notes[name]
        strike(out, at, [(f, 1.0, 1.1), (f * 1.003, 0.4, 1.0), (f * 2.32, 0.35, 0.5), (f * 4.25, 0.15, 0.2)], 1.0, 0.002)
    return out


def write(path, samples, drive, peak):
    """Écrête en douceur pour remonter le niveau moyen, puis cale la crête à `peak` dBFS (marge pour les codecs)."""
    top = max(map(abs, samples))
    samples = [math.tanh(drive * s / top) for s in samples]
    scale = 10 ** (peak / 20) * 32767 / max(map(abs, samples))
    with wave.open(str(path), "wb") as file:
        file.setnchannels(1)
        file.setsampwidth(2)
        file.setframerate(RATE)
        file.writeframes(struct.pack(f"<{LENGTH}h", *(round(s * scale) for s in samples)))


# Gain avant écrêtage et crête, réglés pour des niveaux perçus voisins (mesure `ebur128` de FFmpeg).
SOUNDS = {
    minuterie: (1.8, -2.5),
    clochette: (2.3, -3),
    triangle: (1.8, -2.5),
    bouilloire: (0.8, -5),
    casserole: (6.5, -2),
    verres: (2.2, -2),
}

if __name__ == "__main__":
    folder = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).parent / "sons"
    folder.mkdir(parents=True, exist_ok=True)
    for sound, (drive, peak) in SOUNDS.items():
        write(folder / f"{sound.__name__}.wav", sound(), drive, peak)
        print(sound.__name__)
