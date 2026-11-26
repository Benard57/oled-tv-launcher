/*
 * Serveur de la prévisualisation. Simule les deux rôles de l'APK :
 *
 *   :8090  (127.0.0.1)  l'écran TV : fichiers de la prévisualisation + petite API d'import
 *   :8765  (Wi-Fi local) le mini-serveur HTTP embarqué que le téléphone atteint via le QR code.
 *                        Il ne sert QUE la page d'upload d'un jeton valide et accepte UN envoi.
 *
 * Usage : node preview/server.mjs
 * Aucune dépendance, aucun accès Internet.
 */
import { createServer } from 'node:http';
import { readFile, writeFile, mkdir, readdir, unlink } from 'node:fs/promises';
import { networkInterfaces } from 'node:os';
import { randomBytes } from 'node:crypto';
import { extname, join, normalize, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = dirname(fileURLToPath(import.meta.url));
const IMPORTS = join(ROOT, 'imports');
const UI_PORT = 8090;
const PHONE_PORT = 8765;
const TOKEN_TTL_MS = 5 * 60 * 1000;
const MAX_UPLOAD = 40 * 1024 * 1024;

const TYPES = {
    '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8', '.mjs': 'text/javascript; charset=utf-8',
    '.svg': 'image/svg+xml', '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png', '.webp': 'image/webp',
    '.gif': 'image/gif', '.avif': 'image/avif', '.woff2': 'font/woff2', '.json': 'application/json'
};
const EXT_BY_MIME = { 'image/jpeg': '.jpg', 'image/png': '.png', 'image/webp': '.webp', 'image/gif': '.gif', 'image/avif': '.avif', 'image/heic': '.heic', 'image/heif': '.heif' };

// ---------- Adresse sur le réseau local ----------

function lanAddress() {
    const found = [];
    for (const [name, list] of Object.entries(networkInterfaces())) {
        for (const a of list || []) {
            if (a.family !== 'IPv4' || a.internal) continue;
            if (/vethernet|virtualbox|vmware|wsl|hyper-v|docker|bluetooth|tailscale|zerotier/i.test(name)) continue;
            let score = /^192\.168\./.test(a.address) ? 3 : /^10\./.test(a.address) ? 2 : /^172\.(1[6-9]|2\d|3[01])\./.test(a.address) ? 1 : 0;
            if (/wi-?fi|wlan|wireless/i.test(name)) score += 2;
            else if (/ethernet/i.test(name)) score += 1;
            found.push({ address: a.address, score, name });
        }
    }
    found.sort((a, b) => b.score - a.score);
    return found[0] || { address: '127.0.0.1', name: 'loopback' };
}

// ---------- Session d'import (une seule à la fois, jeton à usage unique) ----------

let session = null;

function current(token) {
    if (!session || !token || token !== session.token) return null;
    if (Date.now() > session.expiresAt && !['received', 'uploading'].includes(session.state)) session.state = 'expired';
    return session;
}

function publicState(s) {
    return s ? { state: s.state, progress: s.progress, file: s.file, expiresAt: s.expiresAt, error: s.error || null } : { state: 'unknown' };
}

// ---------- Utilitaires HTTP ----------

function json(res, code, body) {
    res.writeHead(code, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
    res.end(JSON.stringify(body));
}

function readBody(req, limit, onProgress) {
    return new Promise((resolve, reject) => {
        const chunks = [];
        let size = 0;
        const total = Number(req.headers['content-length']) || 0;
        if (total > limit) { reject(Object.assign(new Error('Fichier trop volumineux (max 40 Mo).'), { code: 413 })); req.resume(); return; }
        req.on('data', (c) => {
            size += c.length;
            if (size > limit) { reject(Object.assign(new Error('Fichier trop volumineux (max 40 Mo).'), { code: 413 })); req.destroy(); return; }
            chunks.push(c);
            if (onProgress && total) onProgress(size / total);
        });
        req.on('end', () => resolve(Buffer.concat(chunks)));
        req.on('error', reject);
    });
}

async function serveStatic(res, urlPath) {
    const path = normalize(join(ROOT, urlPath === '/' ? 'index.html' : urlPath));
    if (!path.startsWith(ROOT)) { res.writeHead(403).end(); return; }
    try {
        const data = await readFile(path);
        res.writeHead(200, { 'Content-Type': TYPES[extname(path).toLowerCase()] || 'application/octet-stream', 'Cache-Control': 'no-store' });
        res.end(data);
    } catch {
        res.writeHead(404).end('not found');
    }
}

// ---------- :8090 — l'écran TV ----------

const lan = lanAddress();

createServer(async (req, res) => {
    const url = new URL(req.url, 'http://localhost');
    try {
        if (req.method === 'POST' && url.pathname === '/api/import/start') {
            session = {
                token: randomBytes(16).toString('hex'),
                expiresAt: Date.now() + TOKEN_TTL_MS,
                state: 'waiting',
                progress: 0,
                file: null
            };
            const phoneUrl = `http://${lan.address}:${PHONE_PORT}/u/${session.token}`;
            console.log(`[import] nouveau jeton, QR → ${phoneUrl}`);
            return json(res, 200, { token: session.token, url: phoneUrl, expiresAt: session.expiresAt, iface: lan.name });
        }
        if (req.method === 'GET' && url.pathname === '/api/import/status') {
            return json(res, 200, publicState(current(url.searchParams.get('token'))));
        }
        if (req.method === 'POST' && url.pathname === '/api/import/cancel') {
            const s = current(url.searchParams.get('token'));
            if (s && s.state !== 'received') s.state = 'cancelled';
            return json(res, 200, { ok: true });
        }
        // Le fond final (déjà upscalé côté « TV ») est rangé comme dans le stockage interne de l'app.
        if (req.method === 'POST' && url.pathname === '/api/wallpaper') {
            const body = await readBody(req, 60 * 1024 * 1024);
            await mkdir(IMPORTS, { recursive: true });
            await writeFile(join(IMPORTS, 'wallpaper.jpg'), body);
            return json(res, 200, { url: '/imports/wallpaper.jpg?v=' + Date.now(), bytes: body.length });
        }
        if (req.method === 'GET') return serveStatic(res, decodeURIComponent(url.pathname));
        res.writeHead(405).end();
    } catch (e) {
        json(res, e.code || 500, { error: e.message });
    }
}).listen(UI_PORT, '127.0.0.1', () => console.log(`Prévisualisation TV : http://localhost:${UI_PORT}`));

// ---------- :8765 — mini-serveur embarqué atteint par le téléphone ----------

const expiredPage = (msg) => `<!DOCTYPE html><html lang="fr"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<body style="margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#05050b;color:#f4f5f7;font:17px -apple-system,Segoe UI,Roboto,sans-serif;text-align:center;padding:24px">
<div><div style="font-size:44px;margin-bottom:12px">⌛</div><b>${msg}</b><p style="color:#999">Ouvre à nouveau « Importer une photo depuis mon téléphone » sur la TV pour obtenir un nouveau QR code.</p></div></body></html>`;

createServer(async (req, res) => {
    const url = new URL(req.url, 'http://phone');
    const m = url.pathname.match(/^\/u\/([0-9a-f]{32})(\/upload)?\/?$/);
    if (!m) { res.writeHead(404, { 'Content-Type': 'text/plain' }).end('Introuvable'); return; }
    const s = current(m[1]);
    const usable = s && ['waiting', 'opened'].includes(s.state);

    if (req.method === 'GET' && !m[2]) {
        if (!usable) {
            res.writeHead(410, { 'Content-Type': 'text/html; charset=utf-8' });
            res.end(expiredPage(s && s.state === 'received' ? 'Photo déjà envoyée.' : 'Ce QR code a expiré.'));
            return;
        }
        s.state = 'opened';
        console.log(`[import] page ouverte par ${req.socket.remoteAddress}`);
        res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
        res.end(await readFile(join(ROOT, 'mobile.html')));
        return;
    }

    if (req.method === 'POST' && m[2]) {
        if (!usable) { res.writeHead(410, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Ce QR code a expiré, régénère-le sur la TV.'); return; }
        const mime = String(req.headers['content-type'] || '').split(';')[0].trim().toLowerCase();
        if (!mime.startsWith('image/')) { res.writeHead(415, { 'Content-Type': 'text/plain; charset=utf-8' }).end('Seules les images sont acceptées.'); return; }
        s.state = 'uploading';
        try {
            const body = await readBody(req, MAX_UPLOAD, (p) => { s.progress = p; });
            await mkdir(IMPORTS, { recursive: true });
            const name = 'incoming-' + Date.now() + (EXT_BY_MIME[mime] || '.img');
            await writeFile(join(IMPORTS, name), body);
            s.state = 'received';            // jeton consommé : plus aucun envoi possible
            s.progress = 1;
            s.file = '/imports/' + name;
            s.mime = mime;
            console.log(`[import] reçu ${name} (${(body.length / 1048576).toFixed(1)} Mo, ${mime})`);
            res.writeHead(200, { 'Content-Type': 'text/plain; charset=utf-8' }).end('OK');
        } catch (e) {
            s.state = 'opened';
            s.progress = 0;
            res.writeHead(e.code || 500, { 'Content-Type': 'text/plain; charset=utf-8' }).end(e.message);
        }
        return;
    }
    res.writeHead(405).end();
}).listen(PHONE_PORT, '0.0.0.0', () => console.log(`Serveur téléphone : http://${lan.address}:${PHONE_PORT} (interface « ${lan.name} »)`));

// Ménage des envois précédents au démarrage.
readdir(IMPORTS).then((files) => Promise.all(files.filter((f) => f.startsWith('incoming-')).map((f) => unlink(join(IMPORTS, f))))).catch(() => {});
