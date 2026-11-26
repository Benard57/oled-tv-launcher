/*
 * Encodeur QR code minimal, 100 % local (aucune dépendance, aucun réseau).
 * Mode octet (UTF-8), versions 1 à 40, niveaux L/M/Q/H, choix automatique du masque.
 * Port compact de l'algorithme de référence de Project Nayuki (MIT) ; QrEncoder.kt en sera la traduction.
 */
(function (root) {
    'use strict';

    var ECC_LEVEL = { L: 0, M: 1, Q: 2, H: 3 };
    var FORMAT_BITS = [1, 0, 3, 2];

    var ECC_PER_BLOCK = [
        [-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
        [-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28],
        [-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30],
        [-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30]
    ];

    var NUM_BLOCKS = [
        [-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25],
        [-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49],
        [-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38, 40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68],
        [-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45, 48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81]
    ];

    // ---------- Reed-Solomon sur GF(2^8), polynôme 0x11D ----------

    function gfMul(x, y) {
        var z = 0;
        for (var i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    function rsDivisor(degree) {
        var r = [];
        for (var i = 0; i < degree - 1; i++) r.push(0);
        r.push(1);
        var rootVal = 1;
        for (i = 0; i < degree; i++) {
            for (var j = 0; j < r.length; j++) {
                r[j] = gfMul(r[j], rootVal);
                if (j + 1 < r.length) r[j] ^= r[j + 1];
            }
            rootVal = gfMul(rootVal, 0x02);
        }
        return r;
    }

    function rsRemainder(data, div) {
        var r = div.map(function () { return 0; });
        data.forEach(function (b) {
            var f = b ^ r.shift();
            r.push(0);
            div.forEach(function (c, i) { r[i] ^= gfMul(c, f); });
        });
        return r;
    }

    // ---------- Capacités ----------

    function rawModules(ver) {
        var result = (16 * ver + 128) * ver + 64;
        if (ver >= 2) {
            var n = Math.floor(ver / 7) + 2;
            result -= (25 * n - 10) * n - 55;
            if (ver >= 7) result -= 36;
        }
        return result;
    }

    function dataCodewords(ver, ecl) {
        return Math.floor(rawModules(ver) / 8) - ECC_PER_BLOCK[ecl][ver] * NUM_BLOCKS[ecl][ver];
    }

    function utf8(str) {
        return Array.prototype.slice.call(new TextEncoder().encode(str));
    }

    // ---------- Encodage ----------

    function encode(text, level) {
        var ecl = ECC_LEVEL[level || 'M'];
        var bytes = utf8(text);
        var ver, cap, ccBits;
        for (ver = 1; ver <= 40; ver++) {
            ccBits = ver < 10 ? 8 : 16;
            cap = dataCodewords(ver, ecl) * 8;
            if (4 + ccBits + bytes.length * 8 <= cap) break;
        }
        if (ver > 40) throw new Error('Texte trop long pour un QR code');

        var bits = [];
        function put(val, len) { for (var i = len - 1; i >= 0; i--) bits.push((val >>> i) & 1); }
        put(4, 4);                                  // mode octet
        put(bytes.length, ccBits);
        bytes.forEach(function (b) { put(b, 8); });
        put(0, Math.min(4, cap - bits.length));     // terminateur
        put(0, (8 - bits.length % 8) % 8);
        for (var pad = 0xEC; bits.length < cap; pad ^= 0xEC ^ 0x11) put(pad, 8);

        var data = [];
        for (var i = 0; i < bits.length; i += 8) {
            var v = 0;
            for (var k = 0; k < 8; k++) v = (v << 1) | bits[i + k];
            data.push(v);
        }
        return build(ver, ecl, interleave(data, ver, ecl));
    }

    function interleave(data, ver, ecl) {
        var numBlocks = NUM_BLOCKS[ecl][ver];
        var eccLen = ECC_PER_BLOCK[ecl][ver];
        var raw = Math.floor(rawModules(ver) / 8);
        var numShort = numBlocks - raw % numBlocks;
        var shortLen = Math.floor(raw / numBlocks);
        var div = rsDivisor(eccLen);
        var blocks = [];
        for (var i = 0, k = 0; i < numBlocks; i++) {
            var dat = data.slice(k, k + shortLen - eccLen + (i < numShort ? 0 : 1));
            k += dat.length;
            var ecc = rsRemainder(dat, div);
            if (i < numShort) dat.push(0);
            blocks.push(dat.concat(ecc));
        }
        var result = [];
        for (i = 0; i < blocks[0].length; i++) {
            for (var j = 0; j < blocks.length; j++) {
                if (i !== shortLen - eccLen || j >= numShort) result.push(blocks[j][i]);
            }
        }
        return result;
    }

    function build(ver, ecl, codewords) {
        var size = ver * 4 + 17;
        var m = [], fn = [];
        for (var y = 0; y < size; y++) {
            m.push(new Array(size).fill(false));
            fn.push(new Array(size).fill(false));
        }
        function setF(x, y, dark) { m[y][x] = dark; fn[y][x] = true; }

        function finder(cx, cy) {
            for (var dy = -4; dy <= 4; dy++) {
                for (var dx = -4; dx <= 4; dx++) {
                    var d = Math.max(Math.abs(dx), Math.abs(dy));
                    var x = cx + dx, yy = cy + dy;
                    if (x >= 0 && x < size && yy >= 0 && yy < size) setF(x, yy, d !== 2 && d !== 4);
                }
            }
        }

        function alignment(cx, cy) {
            for (var dy = -2; dy <= 2; dy++) {
                for (var dx = -2; dx <= 2; dx++) setF(cx + dx, cy + dy, Math.max(Math.abs(dx), Math.abs(dy)) !== 1);
            }
        }

        function alignPositions() {
            if (ver === 1) return [];
            var n = Math.floor(ver / 7) + 2;
            var step = Math.floor((ver * 8 + n * 3 + 5) / (n * 4 - 4)) * 2;
            var r = [6];
            for (var pos = size - 7; r.length < n; pos -= step) r.splice(1, 0, pos);
            return r;
        }

        function formatBits(mask) {
            var data = FORMAT_BITS[ecl] << 3 | mask;
            var rem = data;
            for (var i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
            var b = (data << 10 | rem) ^ 0x5412;
            function bit(i) { return ((b >>> i) & 1) !== 0; }
            for (i = 0; i <= 5; i++) setF(8, i, bit(i));
            setF(8, 7, bit(6));
            setF(8, 8, bit(7));
            setF(7, 8, bit(8));
            for (i = 9; i < 15; i++) setF(14 - i, 8, bit(i));
            for (i = 0; i < 8; i++) setF(size - 1 - i, 8, bit(i));
            for (i = 8; i < 15; i++) setF(8, size - 15 + i, bit(i));
            setF(8, size - 8, true);
        }

        function versionBits() {
            if (ver < 7) return;
            var rem = ver;
            for (var i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
            var b = ver << 12 | rem;
            for (i = 0; i < 18; i++) {
                var dark = ((b >>> i) & 1) !== 0;
                var a = size - 11 + i % 3, c = Math.floor(i / 3);
                setF(a, c, dark);
                setF(c, a, dark);
            }
        }

        // Motifs fixes
        for (var i = 0; i < size; i++) {
            setF(6, i, i % 2 === 0);
            setF(i, 6, i % 2 === 0);
        }
        finder(3, 3);
        finder(size - 4, 3);
        finder(3, size - 4);
        var ap = alignPositions(), n = ap.length;
        for (i = 0; i < n; i++) {
            for (var j = 0; j < n; j++) {
                if ((i === 0 && j === 0) || (i === 0 && j === n - 1) || (i === n - 1 && j === 0)) continue;
                alignment(ap[i], ap[j]);
            }
        }
        formatBits(0);
        versionBits();

        // Données en zigzag
        var bitIndex = 0, total = codewords.length * 8;
        for (var right = size - 1; right >= 1; right -= 2) {
            if (right === 6) right = 5;
            for (var vert = 0; vert < size; vert++) {
                for (var t = 0; t < 2; t++) {
                    var x = right - t;
                    var upward = ((right + 1) & 2) === 0;
                    var yy = upward ? size - 1 - vert : vert;
                    if (!fn[yy][x] && bitIndex < total) {
                        m[yy][x] = ((codewords[bitIndex >>> 3] >>> (7 - (bitIndex & 7))) & 1) !== 0;
                        bitIndex++;
                    }
                }
            }
        }

        function applyMask(mask) {
            for (var y = 0; y < size; y++) {
                for (var x = 0; x < size; x++) {
                    var inv;
                    switch (mask) {
                        case 0: inv = (x + y) % 2 === 0; break;
                        case 1: inv = y % 2 === 0; break;
                        case 2: inv = x % 3 === 0; break;
                        case 3: inv = (x + y) % 3 === 0; break;
                        case 4: inv = (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0; break;
                        case 5: inv = x * y % 2 + x * y % 3 === 0; break;
                        case 6: inv = (x * y % 2 + x * y % 3) % 2 === 0; break;
                        default: inv = ((x + y) % 2 + x * y % 3) % 2 === 0;
                    }
                    if (!fn[y][x] && inv) m[y][x] = !m[y][x];
                }
            }
        }

        function addHistory(run, h) {
            if (h[0] === 0) run += size;
            h.pop();
            h.unshift(run);
        }
        function countPatterns(h) {
            var c = h[1];
            var core = c > 0 && h[2] === c && h[3] === c * 3 && h[4] === c && h[5] === c;
            return (core && h[0] >= c * 4 && h[6] >= c ? 1 : 0) + (core && h[6] >= c * 4 && h[0] >= c ? 1 : 0);
        }
        function terminate(color, run, h) {
            if (color) { addHistory(run, h); run = 0; }
            run += size;
            addHistory(run, h);
            return countPatterns(h);
        }

        function penalty() {
            var score = 0, x, y, color, run, h;
            for (var pass = 0; pass < 2; pass++) {
                for (var a = 0; a < size; a++) {
                    color = false; run = 0; h = [0, 0, 0, 0, 0, 0, 0];
                    for (var b = 0; b < size; b++) {
                        var cell = pass === 0 ? m[a][b] : m[b][a];
                        if (cell === color) {
                            run++;
                            if (run === 5) score += 3;
                            else if (run > 5) score++;
                        } else {
                            addHistory(run, h);
                            if (!color) score += countPatterns(h) * 40;
                            color = cell;
                            run = 1;
                        }
                    }
                    score += terminate(color, run, h) * 40;
                }
            }
            for (y = 0; y < size - 1; y++) {
                for (x = 0; x < size - 1; x++) {
                    var c = m[y][x];
                    if (c === m[y][x + 1] && c === m[y + 1][x] && c === m[y + 1][x + 1]) score += 3;
                }
            }
            var dark = 0;
            for (y = 0; y < size; y++) for (x = 0; x < size; x++) if (m[y][x]) dark++;
            var totalCells = size * size;
            score += (Math.ceil(Math.abs(dark * 20 - totalCells * 10) / totalCells) - 1) * 10;
            return score;
        }

        var best = 0, bestScore = Infinity;
        for (var mask = 0; mask < 8; mask++) {
            applyMask(mask);
            formatBits(mask);
            var s = penalty();
            if (s < bestScore) { best = mask; bestScore = s; }
            applyMask(mask);
        }
        applyMask(best);
        formatBits(best);

        return { version: ver, size: size, modules: m };
    }

    // Dessine le QR (modules noirs sur blanc, marge de 4 modules) en pixels entiers nets.
    function toCanvas(qr, canvas, maxPx) {
        var border = 4;
        var scale = Math.max(1, Math.floor(maxPx / (qr.size + border * 2)));
        var px = (qr.size + border * 2) * scale;
        canvas.width = px;
        canvas.height = px;
        var g = canvas.getContext('2d');
        g.fillStyle = '#fff';
        g.fillRect(0, 0, px, px);
        g.fillStyle = '#000';
        for (var y = 0; y < qr.size; y++) {
            for (var x = 0; x < qr.size; x++) {
                if (qr.modules[y][x]) g.fillRect((x + border) * scale, (y + border) * scale, scale, scale);
            }
        }
        return canvas;
    }

    var api = { encode: encode, toCanvas: toCanvas };
    if (typeof module !== 'undefined' && module.exports) module.exports = api;
    else root.QR = api;
})(typeof self !== 'undefined' ? self : this);
