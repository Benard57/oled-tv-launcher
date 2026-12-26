// Synthétiseur audio Cinetic v3 — 28.000 s exact @ 48 kHz stéréo · 120 BPM (0.500 s/beat)
// Contraintes Philips OLED 810 :
//   - 100 % synthèse harmonique additive pure : ZÉRO bruit blanc, ZÉRO souffle
//   - Foley D-pad panoramiqué selon la position horizontale à l'écran (Cinetic stereo follow)
//   - Silence numérique exact (0.0) sur la dernière seconde (27.00 s -> 28.00 s)

import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const OUT_DIR = path.resolve(__dirname, "../work");
const OUT_WAV = path.join(OUT_DIR, "soundtrack.wav");

const SAMPLE_RATE = 48000;
const DURATION_SEC = 28.0;
const TOTAL_SAMPLES = Math.round(SAMPLE_RATE * DURATION_SEC);

const left = new Float32Array(TOTAL_SAMPLES);
const right = new Float32Array(TOTAL_SAMPLES);

const TWO_PI = Math.PI * 2;
const clamp = (x, lo = 0, hi = 1) => Math.max(lo, Math.min(hi, x));
const smoothstep = (a, b, x) => {
    const u = clamp((x - a) / (b - a));
    return u * u * (3 - 2 * u);
};
const midiToHz = (m) => 440 * Math.pow(2, (m - 69) / 12);

function addStereo(idx, sample, pan = 0, gain = 1) {
    if (idx < 0 || idx >= TOTAL_SAMPLES) return;
    const angle = (clamp(pan, -1, 1) + 1) * Math.PI * 0.25;
    left[idx] += sample * gain * Math.cos(angle);
    right[idx] += sample * gain * Math.sin(angle);
}

// 1. Nappe harmonique OLED épurée (zéro bruit, respiration propre, ducking pendant la recherche)
function renderHarmonicPad() {
    const chords = [
        { start: 0.00,  end: 4.65,  notes: [50, 57, 62, 66, 69], gain: 0.20 }, // Dmaj9 ouverture
        { start: 4.45,  end: 11.65, notes: [47, 54, 59, 62, 66], gain: 0.22 }, // Bm9 accueil & D-pad
        { start: 11.50, end: 17.55, notes: [43, 50, 55, 59, 66], gain: 0.14 }, // Gmaj9 break feutré recherche
        { start: 17.45, end: 23.60, notes: [45, 52, 57, 61, 66], gain: 0.22 }, // A6/9 Santé TV & piliers
        { start: 23.45, end: 26.85, notes: [50, 57, 62, 66, 74], gain: 0.23 }, // Dmaj9 cadence finale
    ];

    for (const c of chords) {
        c.notes.forEach((midi, idx) => {
            const hz = midiToHz(midi);
            const detune = (idx % 2 === 0 ? 1 : -1) * (0.0014 + idx * 0.0002);
            const hzL = hz * (1 + detune);
            const hzR = hz * (1 - detune);
            const weight = idx === 0 ? 0.52 : idx < 3 ? 0.40 : 0.26;
            const pan = ((idx / (c.notes.length - 1)) * 2 - 1) * 0.42;
            const ph0 = idx * 1.41;

            const s0 = Math.max(0, Math.floor(c.start * SAMPLE_RATE));
            const s1 = Math.min(TOTAL_SAMPLES, Math.ceil(c.end * SAMPLE_RATE));
            const fadeIn = Math.min(0.65, (c.end - c.start) * 0.25);
            const fadeOut = Math.min(1.10, (c.end - c.start) * 0.35);

            for (let i = s0; i < s1; i++) {
                const t = i / SAMPLE_RATE;
                const envIn = smoothstep(c.start, c.start + fadeIn, t);
                const envOut = 1 - smoothstep(c.end - fadeOut, c.end, t);
                const breath = 0.90 + 0.10 * Math.sin(t * 1.05 + ph0);
                // Légère respiration avant le clic loupe (11.50 s) et l'impact -58% (20.22 s)
                const duckSearch = 1 - 0.30 * Math.exp(-Math.pow((t - 11.52) / 0.22, 2));
                const duckRam = 1 - 0.18 * Math.exp(-Math.pow((t - 20.22) / 0.18, 2));
                const env = envIn * envOut * breath * duckSearch * duckRam * c.gain * weight;

                const phL = TWO_PI * hzL * t + ph0;
                const phR = TWO_PI * hzR * t + ph0 + 0.35;
                const sigL = Math.sin(phL) + 0.18 * Math.sin(phL * 2.0) + 0.06 * Math.sin(phL * 3.0);
                const sigR = Math.sin(phR) + 0.18 * Math.sin(phR * 2.0) + 0.06 * Math.sin(phR * 3.0);

                const angle = (pan + 1) * Math.PI * 0.25;
                left[i] += sigL * env * Math.cos(angle);
                right[i] += sigR * env * Math.sin(angle);
            }
        });
    }
}

// 2. Pulse sub-basse veloutée 120 BPM (uniquement sur les passages d'action : Actes 2 et 4)
function addSubPulse(timeSec, midi = 38, gain = 0.22, dur = 0.34) {
    const hz = midiToHz(midi);
    const s0 = Math.floor(timeSec * SAMPLE_RATE);
    const s1 = Math.min(TOTAL_SAMPLES, Math.ceil((timeSec + dur) * SAMPLE_RATE));
    for (let i = s0; i < s1; i++) {
        const dt = i / SAMPLE_RATE - timeSec;
        if (dt < 0) continue;
        const atk = smoothstep(0, 0.006, dt);
        const env = atk * Math.exp(-dt / 0.095);
        // Légère chute de pitch au transitoire (kick/sub propre style Apple keynote)
        const pitch = hz * (1 + 0.38 * Math.exp(-dt / 0.014));
        const sig = Math.sin(TWO_PI * pitch * dt) + 0.16 * Math.sin(TWO_PI * pitch * 2.0 * dt) * Math.exp(-dt / 0.04);
        addStereo(i, sig * env, 0, gain);
    }
}

// 3. Arpège marimba/verre discret (donne le tempo 120 BPM sans surcharge)
function addGlassPluck(timeSec, midi, gain = 0.09, decay = 0.42, pan = 0) {
    const hz = midiToHz(midi);
    const s0 = Math.floor(timeSec * SAMPLE_RATE);
    const s1 = Math.min(TOTAL_SAMPLES, Math.ceil((timeSec + decay * 3.5) * SAMPLE_RATE));
    for (let i = s0; i < s1; i++) {
        const dt = i / SAMPLE_RATE - timeSec;
        if (dt < 0) continue;
        const atk = smoothstep(0, 0.0035, dt);
        const env = atk * Math.exp(-dt / decay);
        const sig = Math.sin(TWO_PI * hz * dt)
            + 0.24 * Math.sin(TWO_PI * hz * 2.0 * dt) * Math.exp(-dt / (decay * 0.42))
            + 0.08 * Math.sin(TWO_PI * hz * 3.0 * dt) * Math.exp(-dt / (decay * 0.22));
        addStereo(i, sig * env, pan, gain);
    }
}

// 4. Accord cristallin (articulations majeures et cadence finale)
function addChordChime(timeSec, midiNotes, gain = 0.14, decay = 1.6, pan = 0) {
    midiNotes.forEach((midi, idx) => {
        const onset = timeSec + idx * 0.032;
        const p = clamp(pan + (idx - (midiNotes.length - 1) * 0.5) * 0.18, -0.65, 0.65);
        addGlassPluck(onset, midi, gain / Math.sqrt(midiNotes.length), decay, p);
    });
}

// 5. Micro-clic D-pad (tactile, court, zéro bruit blanc, suit le panoramique X de la tuile)
function addDpadStep(timeSec, pitchHz = 640, pan = 0, gain = 0.11) {
    const dur = 0.075;
    const s0 = Math.floor(timeSec * SAMPLE_RATE);
    const s1 = Math.min(TOTAL_SAMPLES, Math.ceil((timeSec + dur) * SAMPLE_RATE));
    for (let i = s0; i < s1; i++) {
        const dt = i / SAMPLE_RATE - timeSec;
        if (dt < 0) continue;
        const atk = smoothstep(0, 0.0018, dt);
        const env = atk * Math.exp(-dt / 0.015);
        const f = pitchHz * (1 - 0.14 * clamp(dt / 0.024));
        const sig = Math.sin(TWO_PI * f * dt)
            + 0.28 * Math.sin(TWO_PI * f * 2.0 * dt) * Math.exp(-dt / 0.009);
        addStereo(i, sig * env, pan, gain);
    }
}

// 6. Validation OK nette (corps grave court + harmonique claire)
function addConfirmClick(timeSec, pan = 0, gain = 0.19, chimeMidi = null) {
    const dur = 0.15;
    const s0 = Math.floor(timeSec * SAMPLE_RATE);
    const s1 = Math.min(TOTAL_SAMPLES, Math.ceil((timeSec + dur) * SAMPLE_RATE));
    for (let i = s0; i < s1; i++) {
        const dt = i / SAMPLE_RATE - timeSec;
        if (dt < 0) continue;
        const atk = smoothstep(0, 0.0015, dt);
        const body = Math.sin(TWO_PI * (240 + 180 * Math.exp(-dt / 0.007)) * dt) * Math.exp(-dt / 0.022);
        const top = Math.sin(TWO_PI * 1880 * dt) * Math.exp(-dt / 0.009) * 0.30;
        addStereo(i, (body + top) * atk, pan, gain);
    }
    if (chimeMidi) {
        addChordChime(timeSec + 0.008, chimeMidi, gain * 0.5, 0.85, pan);
    }
}

// 7. Réverbération stéréo propre (taps premiers amortis, zéro queue après 26.95 s)
function applyStereoReverb(L, R) {
    const tapsL = [1327, 2143, 3319, 4673];
    const tapsR = [1451, 2297, 3557, 4931];
    const gains = [0.20, 0.15, 0.10, 0.07];
    const wetL = new Float32Array(TOTAL_SAMPLES);
    const wetR = new Float32Array(TOTAL_SAMPLES);

    for (let k = 0; k < tapsL.length; k++) {
        const dL = tapsL[k];
        const dR = tapsR[k];
        const g = gains[k];
        let lpL = 0, lpR = 0;
        for (let i = 0; i < TOTAL_SAMPLES; i++) {
            const srcL = i >= dL ? L[i - dL] : 0;
            const srcR = i >= dR ? R[i - dR] : 0;
            lpL += 0.42 * (srcL - lpL);
            lpR += 0.42 * (srcR - lpR);
            wetL[i] += (lpL * 0.76 + lpR * 0.24) * g;
            wetR[i] += (lpR * 0.76 + lpL * 0.24) * g;
        }
    }
    for (let i = 0; i < TOTAL_SAMPLES; i++) {
        L[i] = L[i] * 0.88 + wetL[i] * 0.20;
        R[i] = R[i] * 0.88 + wetR[i] * 0.20;
    }
}

function writeWav(filePath, L, R) {
    // Fade-in 30 ms, extinction complète avant 26.96 s, puis SILENCE ABSOLU (0.0) sur 27.00 -> 28.00 s
    const silenceStartIdx = Math.floor(26.98 * SAMPLE_RATE);
    for (let i = 0; i < TOTAL_SAMPLES; i++) {
        if (i >= silenceStartIdx) {
            L[i] = 0;
            R[i] = 0;
            continue;
        }
        const t = i / SAMPLE_RATE;
        const fIn = smoothstep(0.0, 0.03, t);
        const fOut = 1 - smoothstep(26.15, 26.95, t);
        const m = fIn * fOut;
        L[i] *= m;
        R[i] *= m;
    }

    let peak = 1e-6;
    for (let i = 0; i < TOTAL_SAMPLES; i++) {
        const a = Math.abs(L[i]);
        const b = Math.abs(R[i]);
        if (a > peak) peak = a;
        if (b > peak) peak = b;
    }
    const scale = 0.80 / peak;

    const numChannels = 2;
    const bitsPerSample = 16;
    const byteRate = SAMPLE_RATE * numChannels * (bitsPerSample / 8);
    const blockAlign = numChannels * (bitsPerSample / 8);
    const dataSize = TOTAL_SAMPLES * blockAlign;
    const buf = Buffer.alloc(44 + dataSize);

    buf.write("RIFF", 0);
    buf.writeUInt32LE(36 + dataSize, 4);
    buf.write("WAVE", 8);
    buf.write("fmt ", 12);
    buf.writeUInt32LE(16, 16);
    buf.writeUInt16LE(1, 20);
    buf.writeUInt16LE(numChannels, 22);
    buf.writeUInt32LE(SAMPLE_RATE, 24);
    buf.writeUInt32LE(byteRate, 28);
    buf.writeUInt16LE(blockAlign, 32);
    buf.writeUInt16LE(bitsPerSample, 34);
    buf.write("data", 36);
    buf.writeUInt32LE(dataSize, 40);

    let off = 44;
    for (let i = 0; i < TOTAL_SAMPLES; i++) {
        const l = Math.max(-1, Math.min(1, L[i] * scale));
        const r = Math.max(-1, Math.min(1, R[i] * scale));
        buf.writeInt16LE(Math.round(l * 32767), off);
        buf.writeInt16LE(Math.round(r * 32767), off + 2);
        off += 4;
    }

    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    fs.writeFileSync(filePath, buf);
}

// =============================================================================
// PARTITION COMPLÈTE 120 BPM SYNCHRONISÉE À LA FRAME (28.000 s · 840 frames)
// =============================================================================
renderHarmonicPad();

// ACTE 1 (0.00 - 4.50 s) : Ouverture Prisme + Slogan 1 + Moving Bands
addChordChime(0.04, [74, 78, 81], 0.14, 1.8, 0.0);    // 0.04 s : Faisceau & Prisme
addGlassPluck(0.96, 74, 0.08, 0.65, -0.15);           // 0.96 s : "Votre Smart TV,"
addGlassPluck(1.30, 81, 0.10, 0.75, 0.15);            // 1.30 s : "repensée pour la fluidité."
// Pulse léger qui prépare le cut à 4.50 s
addGlassPluck(2.25, 69, 0.06, 0.35, -0.30);
addGlassPluck(2.75, 74, 0.07, 0.35, 0.30);
addGlassPluck(3.25, 76, 0.07, 0.35, -0.20);
addGlassPluck(3.75, 78, 0.08, 0.35, 0.20);
addSubPulse(4.00, 38, 0.16, 0.35);

// ACTE 2 (4.50 - 11.50 s) : "Allumé. Prêt. Fluide." + Navigation 100 % D-pad
// Cadence 3 temps sur beats 9, 10, 11
addSubPulse(4.50, 35, 0.24, 0.36);                    // 4.50 s : "Allumé."
addGlassPluck(4.50, 71, 0.11, 0.55, -0.28);
addSubPulse(5.00, 35, 0.22, 0.36);                    // 5.00 s : "Prêt."
addGlassPluck(5.00, 74, 0.11, 0.55, 0.0);
addSubPulse(5.50, 38, 0.26, 0.42);                    // 5.50 s : "Fluide."
addChordChime(5.50, [74, 78, 81, 86], 0.15, 1.3, 0.22);

// Groove 120 BPM discret (tous les temps 6.50 -> 11.00 s)
const grooveNotesAct2 = [62, 66, 69, 71, 66, 69, 74, 71, 69, 66];
for (let k = 0; k < 10; k++) {
    const bt = 6.50 + k * 0.50;
    if (k % 2 === 0) addSubPulse(bt, k % 4 === 0 ? 35 : 38, 0.18, 0.32);
    addGlassPluck(bt + 0.25, grooveNotesAct2[k], 0.055, 0.30, (k % 2 === 0 ? -0.35 : 0.35));
}

// Micro-clics D-pad panoramiqués selon la position X réelle de chaque tuile !
addDpadStep(6.85, 560, -0.52, 0.11);                  // YouTube (extrême gauche)
addDpadStep(7.50, 610, -0.34, 0.11);                  // Netflix
addDpadStep(8.00, 660, -0.16, 0.12);                  // Spotify (+ réaction header)
addGlassPluck(8.04, 78, 0.06, 0.45, 0.0);             // Micro-écho Spotify TV
addDpadStep(8.50, 710,  0.02, 0.11);                  // Disney+
addDpadStep(9.25, 520, -0.40, 0.13);                  // Descente Consoles : PlayStation 5
addDpadStep(10.00, 580, -0.05, 0.12);                 // Nintendo Switch
addDpadStep(10.75, 780,  0.46, 0.12);                 // Remontée header : Loupe Recherche (droite)

// ACTE 3 (11.50 - 17.50 s) : Break feutré -> Recherche sombre OLED & frappe YouTube
addConfirmClick(11.50, 0.46, 0.20, [74, 81, 86]);     // 11.50 s : Clic OK loupe -> Modale recherche
// Frappe rythmée "YouTube" (7 micro-touches cristallines au centre)
const typeTimes = [12.50, 12.67, 12.84, 13.01, 13.18, 13.35, 13.52];
typeTimes.forEach((tt, idx) => {
    addDpadStep(tt, 860 + (idx % 3) * 65, -0.06 + idx * 0.02, 0.065);
});
addGlassPluck(14.50, 81, 0.10, 0.70, 0.0);            // 14.50 s : "Zéro chargement." + focus YouTube
addConfirmClick(15.50, 0.0, 0.20, [78, 81, 86]);      // 15.50 s : Validation OK "YouTube Ouvrir"
// Couture horizontale "Open a seam" (16.35 -> 17.45 s)
addGlassPluck(16.35, 76, 0.09, 0.90, 0.0);
addSubPulse(17.00, 40, 0.16, 0.36);

// ACTE 4 (17.50 - 23.50 s) : "Le luxe d'une interface légère." + RAM 63 Mo + 3 piliers
addSubPulse(17.50, 33, 0.24, 0.40);                   // 17.50 s : "Le luxe"
addChordChime(17.50, [69, 73, 76, 81], 0.14, 1.4, 0.0);
addGlassPluck(17.82, 81, 0.09, 0.65, 0.12);           // 17.82 s : "d'une interface légère."

// Groove mesuré pendant Santé TV & 3 piliers (19.00 -> 22.50 s)
const grooveNotesAct4 = [69, 73, 76, 81, 76, 73, 74, 78];
for (let k = 0; k < 8; k++) {
    const bt = 19.00 + k * 0.50;
    if (k % 2 === 0) addSubPulse(bt, k < 4 ? 33 : 35, 0.19, 0.34);
    addGlassPluck(bt + 0.25, grooveNotesAct4[k], 0.06, 0.32, (k % 2 === 0 ? -0.30 : 0.30));
}

addConfirmClick(20.22, 0.30, 0.18, [81, 85, 88]);     // 20.22 s : Pilule "-58 % RAM" verrouillée !
addDpadStep(20.95, 620, -0.40, 0.10);                 // Pilier 1 : 0 pub
addDpadStep(21.18, 690,  0.00, 0.10);                 // Pilier 2 : ~2 Mo
addDpadStep(21.41, 780,  0.40, 0.11);                 // Pilier 3 : #000000

// ACTE 5 (23.50 - 27.00 s) : Cadence finale résolue (arrêt du groove, décroissance propre avant 27.00 s)
addSubPulse(23.50, 38, 0.22, 0.55);
addChordChime(23.50, [62, 69, 74, 78, 86], 0.18, 1.85, 0.0);
addGlassPluck(24.00, 81, 0.09, 1.25, 0.0);            // "OLED TV Launcher"

applyStereoReverb(left, right);
writeWav(OUT_WAV, left, right);
console.log(`[audio] Bande-son Cinetic générée : ${OUT_WAV} (${DURATION_SEC.toFixed(3)} s · ${SAMPLE_RATE} Hz stéréo · 120 BPM)`);
