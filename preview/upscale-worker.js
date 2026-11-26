/*
 * Upscaling haute qualité exécuté hors du thread UI (Web Worker ici, thread de fond côté Android).
 *   1. Lanczos3 séparable (passe horizontale en float, puis verticale)
 *   2. Léger masque flou (unsharp mask 3x3 gaussien, force 0.35) pour redonner du piqué
 * Même algorithme que Upscaler.kt dans l'APK.
 */
(function (root) {
    'use strict';

    function lanczos3(x) {
        if (x === 0) return 1;
        if (x <= -3 || x >= 3) return 0;
        var px = Math.PI * x;
        return 3 * Math.sin(px) * Math.sin(px / 3) / (px * px);
    }

    // Poids pré-calculés pour chaque pixel de destination (indices bornés aux bords).
    function kernel(srcLen, dstLen) {
        var scale = srcLen / dstLen;
        var fs = Math.max(1, scale);              // élargit le filtre en cas de réduction
        var support = 3 * fs;
        var taps = Math.ceil(support * 2) + 1;
        var idx = new Int32Array(dstLen * taps);
        var w = new Float32Array(dstLen * taps);
        for (var i = 0; i < dstLen; i++) {
            var center = (i + 0.5) * scale - 0.5;
            var start = Math.floor(center - support) + 1;
            var sum = 0;
            for (var t = 0; t < taps; t++) {
                var s = start + t;
                var wt = lanczos3((s - center) / fs);
                idx[i * taps + t] = s < 0 ? 0 : (s >= srcLen ? srcLen - 1 : s);
                w[i * taps + t] = wt;
                sum += wt;
            }
            for (t = 0; t < taps; t++) w[i * taps + t] /= sum;
        }
        return { taps: taps, idx: idx, w: w };
    }

    function lanczosResize(src, sw, sh, dw, dh) {
        var kx = kernel(sw, dw), ky = kernel(sh, dh);
        var tmp = new Float32Array(dw * sh * 3);
        var t, base, si, wt, r, g, b, o, x, y;

        for (y = 0; y < sh; y++) {
            var row = y * sw * 4;
            for (x = 0; x < dw; x++) {
                r = g = b = 0;
                base = x * kx.taps;
                for (t = 0; t < kx.taps; t++) {
                    si = row + kx.idx[base + t] * 4;
                    wt = kx.w[base + t];
                    r += src[si] * wt;
                    g += src[si + 1] * wt;
                    b += src[si + 2] * wt;
                }
                o = (y * dw + x) * 3;
                tmp[o] = r; tmp[o + 1] = g; tmp[o + 2] = b;
            }
        }

        var out = new Uint8ClampedArray(dw * dh * 4);
        var acc = new Float32Array(dw * 3);
        for (y = 0; y < dh; y++) {
            acc.fill(0);
            base = y * ky.taps;
            for (t = 0; t < ky.taps; t++) {
                var srow = ky.idx[base + t] * dw * 3;
                wt = ky.w[base + t];
                if (wt === 0) continue;
                for (var i = 0; i < dw * 3; i++) acc[i] += tmp[srow + i] * wt;
            }
            o = y * dw * 4;
            for (x = 0; x < dw; x++) {
                out[o++] = acc[x * 3];
                out[o++] = acc[x * 3 + 1];
                out[o++] = acc[x * 3 + 2];
                out[o++] = 255;
            }
        }
        return out;
    }

    function unsharp(px, w, h, amount) {
        var out = new Uint8ClampedArray(px.length);
        var stride = w * 4;
        for (var y = 0; y < h; y++) {
            var up = (y > 0 ? y - 1 : 0) * stride, mid = y * stride, dn = (y < h - 1 ? y + 1 : y) * stride;
            for (var x = 0; x < w; x++) {
                var l = (x > 0 ? x - 1 : 0) * 4, c = x * 4, rt = (x < w - 1 ? x + 1 : x) * 4;
                for (var k = 0; k < 3; k++) {
                    var p = px[mid + c + k];
                    var blur = (px[up + l + k] + 2 * px[up + c + k] + px[up + rt + k] +
                        2 * px[mid + l + k] + 4 * p + 2 * px[mid + rt + k] +
                        px[dn + l + k] + 2 * px[dn + c + k] + px[dn + rt + k]) / 16;
                    out[mid + c + k] = p + amount * (p - blur);
                }
                out[mid + c + 3] = 255;
            }
        }
        return out;
    }

    function upscale(src, sw, sh, dw, dh, sharpen) {
        var resized = lanczosResize(src, sw, sh, dw, dh);
        return sharpen > 0 ? unsharp(resized, dw, dh, sharpen) : resized;
    }

    var api = { upscale: upscale, lanczosResize: lanczosResize, unsharp: unsharp };

    if (typeof module !== 'undefined' && module.exports) {
        module.exports = api;
    } else if (typeof WorkerGlobalScope !== 'undefined' && root instanceof WorkerGlobalScope) {
        root.onmessage = function (e) {
            var d = e.data;
            var t0 = Date.now();
            var out = upscale(new Uint8ClampedArray(d.rgba), d.sw, d.sh, d.dw, d.dh, d.sharpen);
            root.postMessage({ rgba: out.buffer, ms: Date.now() - t0 }, [out.buffer]);
        };
    }
})(typeof self !== 'undefined' ? self : this);
