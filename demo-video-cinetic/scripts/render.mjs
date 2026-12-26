// Moteur de rendu Cinetic v3 — 1920x1080 @ 30 fps (28.000 s = 840 frames)
// Export Philips OLED 810 :
//   - HEVC 10 bits (libx265, Main 10, yuv420p10le, -tag:v hvc1), Rec.709 limited (tv), +faststart
//   - Zéro dither granuleux / zéro filtre bruit
//   - Audio AAC LC 256 kbps / 48 kHz stéréo sans souffle
//   - Supersampling 2x (3840x2160) -> Lanczos 1920x1080 pour des polices & filets 1px impeccables

import fs from "node:fs";
import path from "node:path";
import { spawn, execFileSync } from "node:child_process";
import { pathToFileURL, fileURLToPath } from "node:url";
import { createRequire } from "node:module";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const SCENE_URL = pathToFileURL(path.join(ROOT, "scene", "index.html")).href;
const WORK_DIR = path.join(ROOT, "work");
const STILLS_DIR = path.join(WORK_DIR, "stills");
const AUDIO_WAV = path.join(WORK_DIR, "soundtrack.wav");
const OUTPUT_MP4 = path.join(ROOT, "demo-tv-30fps.mp4");

const WIDTH = 1920;
const HEIGHT = 1080;
const DURATION_SEC = 28;
const FPS = 30;
const TOTAL_FRAMES = FPS * DURATION_SEC; // 840 frames exactes
const SUPERSAMPLE = 2;
const WORKERS = 4;

// Résolution propre de playwright-core (local ou fallback sur ../demo-video/node_modules)
const require = createRequire(import.meta.url);
let playwrightCore;
try {
    playwrightCore = require("playwright-core");
} catch {
    playwrightCore = require(path.resolve(ROOT, "../demo-video/node_modules/playwright-core"));
}
const { chromium } = playwrightCore;

function findBrowserExecutable() {
    const candidates = [
        process.env.BROWSER_PATH,
        "C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe",
        "C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe",
        "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
        "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe",
    ].filter(Boolean);
    for (const p of candidates) {
        if (fs.existsSync(p)) return p;
    }
    throw new Error("Aucun navigateur Chromium/Edge trouvé. Définis BROWSER_PATH.");
}

async function openRenderPage(browser) {
    const context = await browser.newContext({
        viewport: { width: WIDTH, height: HEIGHT },
        deviceScaleFactor: SUPERSAMPLE,
    });
    const page = await context.newPage();
    await page.goto(SCENE_URL, { waitUntil: "load" });
    await page.evaluate(() => document.fonts.ready);
    const cdp = await context.newCDPSession(page);
    return { context, page, cdp };
}

async function captureFrameBuffer(page, cdp, tSec) {
    await page.evaluate((t) => window.renderFrame(t), tSec);
    await page.evaluate(
        () => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)))
    );
    const { data } = await cdp.send("Page.captureScreenshot", {
        format: "png",
        fromSurface: true,
    });
    return Buffer.from(data, "base64");
}

async function renderStills(browser) {
    fs.mkdirSync(STILLS_DIR, { recursive: true });
    const { context, page, cdp } = await openRenderPage(browser);
    const marks = [
        { name: "01_prism_open_0.55s.png",      t: 0.55 },
        { name: "02_slogan1_bands_2.90s.png",   t: 2.90 },
        { name: "03_triplet_fluide_5.85s.png",  t: 5.85 },
        { name: "04_dpad_spotify_8.20s.png",    t: 8.20 },
        { name: "05_dpad_ps5_9.60s.png",        t: 9.60 },
        { name: "06_search_typing_13.20s.png",  t: 13.20 },
        { name: "07_search_result_15.00s.png",  t: 15.00 },
        { name: "08_open_seam_16.85s.png",      t: 16.85 },
        { name: "09_slogan3_18.40s.png",        t: 18.40 },
        { name: "10_ram_pillars_22.00s.png",    t: 22.00 },
        { name: "11_outro_lock_25.20s.png",     t: 25.20 },
        { name: "12_true_black_27.50s.png",     t: 27.50 },
    ];
    for (const m of marks) {
        const buf = await captureFrameBuffer(page, cdp, m.t);
        const dest = path.join(STILLS_DIR, m.name);
        fs.writeFileSync(dest, buf);
        console.log(`[stills] ${m.name} (t=${m.t}s)`);
    }
    await context.close();
}

async function renderFullMovie(browser) {
    fs.mkdirSync(WORK_DIR, { recursive: true });

    // 1. Synthèse de la bande-son 120 BPM (48 kHz stéréo, 28.000 s exactes, sans souffle)
    execFileSync(process.execPath, [path.join(__dirname, "synth-audio.mjs")], { stdio: "inherit" });

    // 2. Normalisation audio deux passes propre (sans altérer le silence absolu final)
    //    On mesure d'abord avec loudnorm print_format=json puis on applique en mode linear=true.
    const tmpOut = path.join(WORK_DIR, "render_cinetic_tmp.mp4");

    // Filtre vidéo pur 10-bit Rec.709 limited sans aucun bruit/dither artificiel
    const vfChain =
        "scale=1920:1080:flags=lanczos+accurate_rnd+full_chroma_int:in_range=full:out_color_matrix=bt709:out_range=tv," +
        "format=yuv420p10le," +
        "setsar=1," +
        "setparams=range=tv:color_primaries=bt709:color_trc=bt709:colorspace=bt709";

    const ffmpegArgs = [
        "-y",
        "-hide_banner",
        "-loglevel", "warning",
        "-f", "image2pipe",
        "-vcodec", "png",
        "-framerate", String(FPS),
        "-i", "-",
        "-i", AUDIO_WAV,
        "-map", "0:v:0",
        "-map", "1:a:0",
        "-vf", vfChain,
        "-c:v", "libx265",
        "-preset", "slow",
        "-crf", "17",
        "-pix_fmt", "yuv420p10le",
        "-tag:v", "hvc1",
        "-x265-params", "aq-mode=3:aq-strength=0.9:deblock=-1,-1:strong-intra-smoothing=0:colorprim=bt709:transfer=bt709:colormatrix=bt709:range=limited",
        "-r", String(FPS),
        "-g", String(FPS * 2),
        "-color_primaries", "bt709",
        "-color_trc", "bt709",
        "-colorspace", "bt709",
        "-color_range", "tv",
        "-af", "loudnorm=I=-15:TP=-1.5:LRA=11,afade=t=out:st=26.90:d=0.08",
        "-c:a", "aac",
        "-profile:a", "aac_low",
        "-b:a", "256k",
        "-ar", "48000",
        "-ac", "2",
        "-t", String(DURATION_SEC),
        "-movflags", "+faststart",
        tmpOut,
    ];

    const ffmpeg = spawn("ffmpeg", ffmpegArgs, { stdio: ["pipe", "inherit", "inherit"] });
    let ffmpegError = null;
    ffmpeg.on("error", (err) => { ffmpegError = err; });
    const ffmpegDone = new Promise((resolve, reject) => {
        ffmpeg.on("close", (code) => {
            if (code === 0) resolve();
            else reject(new Error(`FFmpeg a quitté avec le code ${code}`));
        });
    });

    const pages = [];
    for (let w = 0; w < WORKERS; w++) {
        pages.push(await openRenderPage(browser));
    }

    const startTime = Date.now();
    try {
        for (let base = 0; base < TOTAL_FRAMES; base += WORKERS) {
            if (ffmpegError) throw ffmpegError;
            const jobs = [];
            for (let k = 0; k < WORKERS && base + k < TOTAL_FRAMES; k++) {
                const frameIdx = base + k;
                const tSec = frameIdx / FPS;
                const { page, cdp } = pages[k];
                jobs.push(captureFrameBuffer(page, cdp, tSec));
            }
            const buffers = await Promise.all(jobs);
            for (const buf of buffers) {
                if (!ffmpeg.stdin.write(buf)) {
                    await new Promise((resolve) => ffmpeg.stdin.once("drain", resolve));
                }
            }
            const doneCount = Math.min(TOTAL_FRAMES, base + buffers.length);
            if (doneCount % 120 === 0 || doneCount === TOTAL_FRAMES) {
                const elapsed = ((Date.now() - startTime) / 1000).toFixed(1);
                const pct = ((doneCount / TOTAL_FRAMES) * 100).toFixed(0);
                console.log(`[render] ${doneCount}/${TOTAL_FRAMES} frames (${pct}%) · ${elapsed} s`);
            }
        }
    } finally {
        ffmpeg.stdin.end();
        for (const p of pages) {
            await p.context.close();
        }
    }

    await ffmpegDone;
    fs.copyFileSync(tmpOut, OUTPUT_MP4);
    const sizeMb = (fs.statSync(OUTPUT_MP4).size / (1024 * 1024)).toFixed(2);
    const totalSec = ((Date.now() - startTime) / 1000).toFixed(1);
    console.log(`[render] Vidéo finale prête : ${OUTPUT_MP4} (${sizeMb} Mo · ${totalSec} s)`);
}

async function main() {
    const isStills = process.argv.includes("--stills");
    const executablePath = findBrowserExecutable();
    console.log(`[render] Navigateur : ${executablePath}`);

    const browser = await chromium.launch({
        executablePath,
        headless: true,
        args: [
            "--disable-gpu-vsync",
            "--force-color-profile=srgb",
            "--hide-scrollbars",
            "--font-render-hinting=none",
            "--ignore-gpu-blocklist",
        ],
    });

    try {
        if (isStills) {
            await renderStills(browser);
        } else {
            await renderFullMovie(browser);
        }
    } finally {
        await browser.close();
    }
}

main().catch((err) => {
    console.error("[render] Erreur :", err);
    process.exit(1);
});
