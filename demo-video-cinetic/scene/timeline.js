// Timeline déterministe Cinetic v3 — OLED TV Launcher (28.000 s @ 30 fps = 840 frames · 120 BPM)
// Règles Philips OLED 810 respectées :
//   - Fond #000000 pur, zéro halo diffus plein écran, zéro grain/dither
//   - Dernière seconde complète (27.00 s -> 28.00 s · frames 810..839) en vrai noir pur RGB(0,0,0)

const DURATION_SEC = 28.0;
const FPS = 30;

const clamp = (x, lo = 0, hi = 1) => Math.max(lo, Math.min(hi, x));
const invLerp = (a, b, x) => (b <= a ? (x >= b ? 1 : 0) : clamp((x - a) / (b - a)));
const mix = (a, b, u) => a + (b - a) * u;

// Courbes Cinetic précises (départ vif, arrivée amortie sans rebond gadget)
const easeOutExpo = (x) => {
    const u = clamp(x);
    return u >= 1 ? 1 : 1 - Math.pow(2, -9.5 * u);
};
const easeOutQuart = (x) => {
    const u = clamp(x);
    return 1 - Math.pow(1 - u, 4);
};
const easeOutQuint = (x) => {
    const u = clamp(x);
    return 1 - Math.pow(1 - u, 5);
};
const easeInOutCubic = (x) => {
    const u = clamp(x);
    return u < 0.5 ? 4 * u * u * u : 1 - Math.pow(-2 * u + 2, 3) / 2;
};
const easeInOutQuart = (x) => {
    const u = clamp(x);
    return u < 0.5 ? 8 * u * u * u * u : 1 - Math.pow(-2 * u + 2, 4) / 2;
};
// Ressort sur-amorti subtil pour focus D-pad et cartes
const easeOutSpring = (x) => {
    const u = clamp(x);
    if (u <= 0) return 0;
    if (u >= 1) return 1;
    return 1 - Math.exp(-7.5 * u) * Math.cos(4.2 * u);
};

function bell(t, a, peak, b) {
    if (t <= a || t >= b) return 0;
    if (t <= peak) return easeOutQuart(invLerp(a, peak, t));
    return 1 - easeInOutCubic(invLerp(peak, b, t));
}

const el = {
    blackoutLayer: document.getElementById("blackoutLayer"),

    // Acte 1
    act1Layer: document.getElementById("act1Layer"),
    openingSlash: document.getElementById("openingSlash"),
    act1PrismWrap: document.getElementById("act1PrismWrap"),
    a1Facet: document.getElementById("a1Facet"),
    a1Top: document.getElementById("a1Top"),
    a1Bottom: document.getElementById("a1Bottom"),
    a1Diag: document.getElementById("a1Diag"),
    a1Stand: document.getElementById("a1Stand"),
    a1Spark: document.getElementById("a1Spark"),
    act1CopyWrap: document.getElementById("act1CopyWrap"),
    a1Lead: document.getElementById("a1Lead"),
    a1Strong: document.getElementById("a1Strong"),
    a1Rule: document.getElementById("a1Rule"),
    act1Bands: document.getElementById("act1Bands"),
    bandRow1: document.getElementById("bandRow1"),
    bandRow2: document.getElementById("bandRow2"),

    // Actes 2 & 3
    act23Layer: document.getElementById("act23Layer"),
    tripletHeadline: document.getElementById("tripletHeadline"),
    wAllume: document.getElementById("wAllume"),
    wPret: document.getElementById("wPret"),
    wFluide: document.getElementById("wFluide"),
    navHeadline: document.getElementById("navHeadline"),
    dpUp: document.getElementById("dpUp"),
    dpDown: document.getElementById("dpDown"),
    dpRight: document.getElementById("dpRight"),
    dpOk: document.getElementById("dpOk"),
    searchHeadlineA: document.getElementById("searchHeadlineA"),
    searchHeadlineB: document.getElementById("searchHeadlineB"),

    oledWakeLine: document.getElementById("oledWakeLine"),
    tvFrameWrap: document.getElementById("tvFrameWrap"),
    tvViewport: document.getElementById("tvViewport"),
    homeScreen: document.getElementById("homeScreen"),
    homeHeader: document.getElementById("homeHeader"),
    spotifyPill: document.getElementById("spotifyPill"),
    eq1: document.getElementById("eq1"),
    eq2: document.getElementById("eq2"),
    eq3: document.getElementById("eq3"),
    btnSearch: document.getElementById("btnSearch"),
    appsSection: document.getElementById("appsSection"),
    consolesSection: document.getElementById("consolesSection"),
    hintsBar: document.getElementById("hintsBar"),

    searchScrim: document.getElementById("searchScrim"),
    searchPanel: document.getElementById("searchPanel"),
    searchPlaceholder: document.getElementById("searchPlaceholder"),
    searchTyped: document.getElementById("searchTyped"),
    searchCaret: document.getElementById("searchCaret"),
    searchBadge: document.getElementById("searchBadge"),
    searchRows: Array.from(document.querySelectorAll(".search-row")),

    seamMaskTop: document.getElementById("seamMaskTop"),
    seamMaskBottom: document.getElementById("seamMaskBottom"),
    seamLine: document.getElementById("seamLine"),

    // Acte 4
    act4Layer: document.getElementById("act4Layer"),
    act4HeadlineWrap: document.getElementById("act4HeadlineWrap"),
    a4Lead: document.getElementById("a4Lead"),
    a4Strong: document.getElementById("a4Strong"),
    a4Rule: document.getElementById("a4Rule"),
    ramCard: document.getElementById("ramCard"),
    ramDeltaPill: document.getElementById("ramDeltaPill"),
    valGoogleRam: document.getElementById("valGoogleRam"),
    valOledRam: document.getElementById("valOledRam"),
    barGoogle: document.getElementById("barGoogle"),
    barOled: document.getElementById("barOled"),
    pillar1: document.getElementById("pillar1"),
    pillar2: document.getElementById("pillar2"),
    pillar3: document.getElementById("pillar3"),

    // Acte 5
    act5Layer: document.getElementById("act5Layer"),
    act5Signature: document.getElementById("act5Signature"),
    act5PrismWrap: document.getElementById("act5PrismWrap"),
    a5Facet: document.getElementById("a5Facet"),
    a5Top: document.getElementById("a5Top"),
    a5Bottom: document.getElementById("a5Bottom"),
    a5Diag: document.getElementById("a5Diag"),
    a5Stand: document.getElementById("a5Stand"),
    a5Spark: document.getElementById("a5Spark"),
    outroTitle: document.getElementById("outroTitle"),
    outroRule: document.getElementById("outroRule"),
    outroSub: document.getElementById("outroSub"),
};

const appTiles = {};
for (const node of document.querySelectorAll(".app-tile")) {
    appTiles[node.dataset.tile] = {
        root: node,
        ring: node.querySelector(".tile-ring"),
        sheen: node.querySelector(".tile-sheen"),
        label: node.querySelector(".tile-label"),
    };
}
const appTileOrder = ["youtube", "netflix", "spotify", "disney", "twitch", "prime", "all"];

const consoleTiles = {};
for (const node of document.querySelectorAll(".console-tile")) {
    consoleTiles[node.dataset.console] = {
        root: node,
        ring: node.querySelector(".tile-ring"),
    };
}

const QUERY = "YouTube";

function setLayerVisible(node, visible) {
    node.style.visibility = visible ? "visible" : "hidden";
    if (!visible) node.style.opacity = "0";
}

function renderAct1(t) {
    const active = t < 4.50;
    setLayerVisible(el.act1Layer, active);
    if (!active) return;

    const actExit = 1 - easeInOutQuart(invLerp(4.20, 4.48, t));
    el.act1Layer.style.opacity = actExit.toFixed(4);

    // 0.00 - 0.34 s : faisceau diagonal net qui lance le Prisme dès la frame 1
    const slashIn = easeOutExpo(invLerp(0.0, 0.16, t));
    const slashOut = 1 - easeOutQuart(invLerp(0.16, 0.38, t));
    const slashOp = clamp(slashIn * slashOut, 0, 1);
    el.openingSlash.style.opacity = slashOp.toFixed(4);
    el.openingSlash.style.transform =
        `rotate(-43.5deg) scaleX(${(0.15 + slashIn * 1.15).toFixed(4)})`;

    // 0.04 - 0.72 s : Tracé nerveux du Prisme Variante A, puis glissement haut pour ouvrir la place au slogan 1
    const prismDrawTop = easeOutExpo(invLerp(0.04, 0.50, t));
    const prismDrawBot = easeOutExpo(invLerp(0.12, 0.56, t));
    const prismDrawDiag = easeOutExpo(invLerp(0.20, 0.58, t));
    const prismDrawStand = easeOutExpo(invLerp(0.28, 0.64, t));
    const prismFacet = easeOutQuart(invLerp(0.32, 0.68, t));
    const prismSpark = bell(t, 0.44, 0.68, 4.35);

    el.a1Top.style.strokeDashoffset = (1 - prismDrawTop).toFixed(4);
    el.a1Bottom.style.strokeDashoffset = (1 - prismDrawBot).toFixed(4);
    el.a1Diag.style.strokeDashoffset = (1 - prismDrawDiag).toFixed(4);
    el.a1Stand.style.strokeDashoffset = (1 - prismDrawStand).toFixed(4);
    el.a1Facet.setAttribute("opacity", (prismFacet * 0.92).toFixed(4));
    el.a1Spark.setAttribute("opacity", (prismSpark * 0.95).toFixed(4));

    const enterScale = mix(0.88, 1.0, easeOutExpo(invLerp(0.04, 0.55, t)));
    const liftPhase = easeInOutQuart(invLerp(0.76, 1.24, t));
    const prismY = mix(0, -158, liftPhase) + (1 - actExit) * -28;
    const prismScale = enterScale * mix(1.0, 0.62, liftPhase);
    el.act1PrismWrap.style.transform =
        `translate3d(0, ${prismY.toFixed(2)}px, 0) scale(${prismScale.toFixed(4)})`;

    // 1.00 - 4.48 s : Slogan 1 ("Votre Smart TV, repensée pour la fluidité.")
    const copyShiftY = (1 - actExit) * -24;
    el.act1CopyWrap.style.transform = `translate3d(0, ${copyShiftY.toFixed(2)}px, 0)`;

    const leadP = easeOutExpo(invLerp(0.96, 1.44, t));
    const strongP = easeOutExpo(invLerp(1.30, 1.82, t));
    el.a1Lead.style.opacity = clamp(leadP * 1.15, 0, 1).toFixed(4);
    el.a1Lead.style.transform = `translate3d(0, ${((1 - leadP) * 78).toFixed(2)}px, 0)`;
    el.a1Strong.style.opacity = clamp(strongP * 1.15, 0, 1).toFixed(4);
    el.a1Strong.style.transform = `translate3d(0, ${((1 - strongP) * 78).toFixed(2)}px, 0)`;

    const ruleP = easeOutExpo(invLerp(1.55, 2.05, t));
    el.a1Rule.style.opacity = ruleP.toFixed(4);
    el.a1Rule.style.transform = `scaleX(${ruleP.toFixed(4)})`;

    // 2.10 - 4.48 s : Moving Bands de vraies tuiles sous la phrase
    const bandsIn = easeOutExpo(invLerp(2.10, 2.68, t));
    const bandsDrift = invLerp(2.10, 4.48, t);
    const bandsRush = easeInOutQuart(invLerp(4.15, 4.48, t));

    el.act1Bands.style.opacity = clamp(bandsIn * actExit, 0, 1).toFixed(4);
    const row1X = mix(-180, -24, bandsIn) + bandsDrift * 52 + bandsRush * 360;
    const row2X = mix(180, 24, bandsIn) - bandsDrift * 52 - bandsRush * 360;
    el.bandRow1.style.transform = `translate3d(${row1X.toFixed(2)}px, 0, 0)`;
    el.bandRow2.style.transform = `translate3d(${row2X.toFixed(2)}px, 0, 0)`;
}

function renderAct23(t) {
    const active = t >= 4.50 && t < 17.50;
    setLayerVisible(el.act23Layer, active);
    if (!active) return;
    el.act23Layer.style.opacity = "1";

    // ----- 1. Bandeau éditorial (baseline unique y=46..124px) -----
    // Slogan 2 : "Allumé. Prêt. Fluide." (4.50 -> 6.72 s)
    const tripOut = 1 - easeInOutCubic(invLerp(6.48, 6.74, t));
    const tripVis = t >= 4.50 && t < 6.76;
    el.tripletHeadline.style.opacity = tripVis ? tripOut.toFixed(4) : "0";
    el.tripletHeadline.style.transform = `translate3d(0, ${((1 - tripOut) * -14).toFixed(2)}px, 0)`;

    const pAllume = easeOutExpo(invLerp(4.50, 4.86, t));
    const pPret = easeOutExpo(invLerp(5.00, 5.36, t));
    const pFluide = easeOutExpo(invLerp(5.50, 5.88, t));

    el.wAllume.style.opacity = pAllume.toFixed(4);
    el.wAllume.style.transform = `translate3d(0, ${((1 - pAllume) * 18).toFixed(2)}px, 0)`;
    el.wPret.style.opacity = pPret.toFixed(4);
    el.wPret.style.transform = `translate3d(0, ${((1 - pPret) * 18).toFixed(2)}px, 0)`;
    el.wFluide.style.opacity = pFluide.toFixed(4);
    el.wFluide.style.transform = `translate3d(0, ${((1 - pFluide) * 18).toFixed(2)}px, 0)`;
    // Flash cyan contrôlé sur "Fluide." à l'impact 5.50 s puis retour blanc pur
    const fluideCyan = bell(t, 5.50, 5.66, 6.18);
    if (fluideCyan > 0.02) {
        const r = Math.round(mix(255, 125, fluideCyan));
        const g = Math.round(mix(255, 211, fluideCyan));
        const b = Math.round(mix(255, 252, fluideCyan));
        el.wFluide.style.color = `rgb(${r},${g},${b})`;
    } else {
        el.wFluide.style.color = "#ffffff";
    }

    // Proof 2 : "Navigation 100 % D-pad." (6.74 -> 11.48 s)
    const navIn = easeOutExpo(invLerp(6.74, 7.06, t));
    const navOut = 1 - easeInOutCubic(invLerp(11.30, 11.55, t));
    const navOp = t >= 6.72 && t < 11.58 ? clamp(navIn * navOut, 0, 1) : 0;
    el.navHeadline.style.opacity = navOp.toFixed(4);
    el.navHeadline.style.transform = `translate3d(0, ${((1 - navIn) * 16 - (1 - navOut) * 12).toFixed(2)}px, 0)`;

    // Indicateur D-pad synchronisé à chaque pas réel
    const pulseRight =
        (t >= 7.00 && t < 7.22) ||
        (t >= 7.50 && t < 7.72) ||
        (t >= 8.00 && t < 8.22) ||
        (t >= 8.50 && t < 8.72) ||
        (t >= 10.00 && t < 10.22);
    const pulseDown = t >= 9.25 && t < 9.48;
    const pulseUp = t >= 10.75 && t < 10.98;
    const pulseOk = t >= 11.44 && t < 11.72;
    el.dpRight.classList.toggle("active", pulseRight);
    el.dpDown.classList.toggle("active", pulseDown);
    el.dpUp.classList.toggle("active", pulseUp);
    el.dpOk.classList.toggle("active", pulseOk);

    // Proof 3a ("Recherche instantanée.") -> 3b ("Zéro chargement.") sur la même baseline
    const sAIn = easeOutExpo(invLerp(11.96, 12.28, t));
    const sAOut = 1 - easeOutQuart(invLerp(14.34, 14.48, t));
    const sAOp = t >= 11.95 && t < 14.50 ? clamp(sAIn * sAOut, 0, 1) : 0;
    el.searchHeadlineA.style.opacity = sAOp.toFixed(4);
    el.searchHeadlineA.style.transform = `translate3d(0, ${((1 - sAIn) * 14).toFixed(2)}px, 0)`;

    const sBIn = easeOutExpo(invLerp(14.50, 14.76, t));
    const sBOut = 1 - easeInOutCubic(invLerp(16.28, 16.56, t));
    const sBOp = t >= 14.50 && t < 16.60 ? clamp(sBIn * sBOut, 0, 1) : 0;
    el.searchHeadlineB.style.opacity = sBOp.toFixed(4);
    el.searchHeadlineB.style.transform = `translate3d(0, ${((1 - sBIn) * 12).toFixed(2)}px, 0)`;

    // ----- 2. Allumage OLED 16:9 (4.50 -> 5.05 s) & Cadrage TV -----
    const wakeLineOp = bell(t, 4.50, 4.62, 4.92);
    const wakeLineSx = easeOutExpo(invLerp(4.50, 4.68, t));
    el.oledWakeLine.style.opacity = wakeLineOp.toFixed(4);
    el.oledWakeLine.style.transform = `scaleX(${wakeLineSx.toFixed(4)})`;

    const screenOpen = easeOutExpo(invLerp(4.56, 5.06, t));
    const modalZoom = easeInOutCubic(invLerp(11.62, 12.18, t));
    const seamClose = easeInOutQuart(invLerp(16.35, 17.10, t));

    const tvScale = mix(0.96, 1.0, screenOpen) * mix(1.0, 1.045, modalZoom);
    const tvY = mix(0, 12, modalZoom);
    const tvScaleY = mix(0.012, 1.0, screenOpen);
    el.tvFrameWrap.style.opacity = clamp(screenOpen * 1.4, 0, 1).toFixed(4);
    el.tvFrameWrap.style.transform =
        `translate3d(0, ${tvY.toFixed(2)}px, 0) scale(${tvScale.toFixed(4)}, ${(tvScale * tvScaleY).toFixed(4)})`;

    // Cascade interne des zones au démarrage (Allumé -> Prêt -> Fluide)
    const headerIn = easeOutQuart(invLerp(4.62, 5.08, t));
    el.homeHeader.style.opacity = headerIn.toFixed(4);
    el.homeHeader.style.transform = `translate3d(0, ${((1 - headerIn) * 12).toFixed(2)}px, 0)`;

    const appsIn = easeOutExpo(invLerp(5.00, 5.42, t));
    el.appsSection.style.opacity = appsIn.toFixed(4);
    el.appsSection.style.transform = `translate3d(0, ${((1 - appsIn) * 18).toFixed(2)}px, 0)`;

    const consolesIn = easeOutExpo(invLerp(5.48, 5.90, t));
    el.consolesSection.style.opacity = consolesIn.toFixed(4);
    el.consolesSection.style.transform = `translate3d(0, ${((1 - consolesIn) * 18).toFixed(2)}px, 0)`;

    const hintsIn = easeOutQuart(invLerp(5.70, 6.15, t));
    el.hintsBar.style.opacity = (hintsIn * 0.78).toFixed(4);

    // ----- 3. Navigation 100 % D-pad (6.80 -> 11.50 s) -----
    const focusMap = {
        youtube: [6.85, 7.50],
        netflix: [7.50, 8.00],
        spotify: [8.00, 8.50],
        disney:  [8.50, 9.25],
    };

    for (let idx = 0; idx < appTileOrder.length; idx++) {
        const key = appTileOrder[idx];
        const tile = appTiles[key];
        const tileStagger = easeOutExpo(invLerp(5.00 + idx * 0.032, 5.36 + idx * 0.032, t));
        const win = focusMap[key];
        let focus = 0;
        if (win && t >= win[0] && t < win[1]) {
            const enter = easeOutSpring(invLerp(win[0], win[0] + 0.22, t));
            const leave = 1 - easeOutQuart(invLerp(win[1] - 0.08, win[1], t));
            focus = clamp(Math.min(enter, leave), 0, 1.03);
        }
        const scale = 1 + focus * 0.068;
        const ty = (1 - tileStagger) * 16 - focus * 4;
        tile.root.style.opacity = tileStagger.toFixed(4);
        tile.root.style.transform = `translate3d(0, ${ty.toFixed(2)}px, 0) scale(${scale.toFixed(4)})`;
        tile.ring.style.opacity = clamp(focus, 0, 1).toFixed(4);
        tile.sheen.style.opacity = clamp(focus * 0.85, 0, 1).toFixed(4);
        tile.label.style.color = focus > 0.35 ? "#ffffff" : "rgba(244, 245, 247, 0.56)";
    }

    // Réaction interdépendante du mini-contrôleur Spotify TV quand Spotify a le focus (8.00 -> 8.50 s)
    const spotifyActive = t >= 8.00 && t < 8.65;
    el.spotifyPill.classList.toggle("active", spotifyActive);
    const eqAmp = spotifyActive ? 1.0 : 0.45;
    const b1 = 0.35 + eqAmp * (0.45 + 0.20 * Math.sin(t * 14.0));
    const b2 = 0.35 + eqAmp * (0.50 + 0.22 * Math.sin(t * 17.5 + 1.2));
    const b3 = 0.35 + eqAmp * (0.40 + 0.25 * Math.sin(t * 12.2 + 2.4));
    el.eq1.style.transform = `scaleY(${(b1 * 2.2).toFixed(3)})`;
    el.eq2.style.transform = `scaleY(${(b2 * 2.4).toFixed(3)})`;
    el.eq3.style.transform = `scaleY(${(b3 * 2.0).toFixed(3)})`;

    // Focus Consoles HDMI-CEC (PlayStation 5 : 9.25 -> 10.00 s, Nintendo Switch : 10.00 -> 10.75 s)
    const consoleWindows = {
        ps5: [9.25, 10.00],
        switch: [10.00, 10.75],
    };
    for (const [key, cTile] of Object.entries(consoleTiles)) {
        const win = consoleWindows[key];
        let focus = 0;
        if (t >= win[0] && t < win[1]) {
            const enter = easeOutSpring(invLerp(win[0], win[0] + 0.22, t));
            const leave = 1 - easeOutQuart(invLerp(win[1] - 0.08, win[1], t));
            focus = clamp(Math.min(enter, leave), 0, 1.03);
        }
        cTile.root.style.transform = `translate3d(0, ${(-focus * 3).toFixed(2)}px, 0) scale(${(1 + focus * 0.04).toFixed(4)})`;
        cTile.ring.style.opacity = clamp(focus, 0, 1).toFixed(4);
    }

    // Focus Loupe Recherche (10.75 -> 11.72 s) + pression OK à 11.50 s
    const searchBtnFocus = t >= 10.75 && t < 11.75;
    const searchBtnEnter = easeOutSpring(invLerp(10.75, 10.98, t));
    const searchBtnPress = bell(t, 11.46, 11.54, 11.72) * 0.16;
    el.btnSearch.classList.toggle("focused", searchBtnFocus);
    el.btnSearch.style.transform = searchBtnFocus
        ? `scale(${(1 + searchBtnEnter * 0.14 - searchBtnPress).toFixed(4)})`
        : "scale(1)";

    // ----- 4. Modale de recherche sombre OLED (11.62 -> 16.45 s) -----
    const modalIn = easeOutExpo(invLerp(11.62, 12.12, t));
    const modalOp = t >= 11.60 ? modalIn : 0;
    el.searchScrim.style.opacity = (modalOp * 0.92).toFixed(4);
    el.searchPanel.style.opacity = modalOp.toFixed(4);
    const panelY = (1 - modalIn) * -22;
    const panelScale = mix(0.94, 1.0, modalIn);
    el.searchPanel.style.transform = `translate3d(0, ${panelY.toFixed(2)}px, 0) scale(${panelScale.toFixed(4)})`;

    // Frappe "YouTube" : 7 lettres de 12.50 s à 13.70 s (~170 ms / lettre)
    const typeTimes = [12.50, 12.67, 12.84, 13.01, 13.18, 13.35, 13.52];
    let charCount = 0;
    for (const tt of typeTimes) {
        if (t >= tt) charCount++;
    }
    el.searchPlaceholder.style.display = charCount === 0 ? "inline" : "none";
    el.searchTyped.textContent = QUERY.slice(0, charCount);

    const caretVisible = t >= 12.00 && t < 14.48 ? (Math.floor(t * 2.4) % 2 === 0 ? 1 : 0.25) : 0;
    el.searchCaret.style.opacity = (modalOp * caretVisible).toFixed(3);

    // Filtrage instantané en mémoire dès la 1re lettre (12.52 -> 13.00 s)
    const filterP = easeOutQuart(invLerp(12.52, 13.02, t));
    el.searchBadge.textContent = charCount === 0 ? "6 applis" : "1 résultat";
    el.searchBadge.classList.toggle("matched", charCount > 0);

    const ytFocused = t >= 14.50 && t < 16.50;
    const ytPressed = t >= 15.50 && t < 15.78;
    const ytPressDip = bell(t, 15.48, 15.56, 15.82) * 0.025;

    for (const row of el.searchRows) {
        const key = row.dataset.result;
        if (key === "youtube") {
            row.style.height = "70px";
            row.style.opacity = "1";
            row.style.marginTop = "0px";
            row.classList.toggle("focused", ytFocused);
            row.classList.toggle("pressed", ytPressed);
            row.style.transform = `scale(${(1 - ytPressDip).toFixed(4)})`;
        } else {
            const remain = 1 - filterP;
            row.style.height = `${(70 * remain).toFixed(2)}px`;
            row.style.opacity = (remain * remain).toFixed(4);
            row.style.marginTop = remain < 0.04 ? "-6px" : "0px";
            row.classList.remove("focused", "pressed");
        }
    }

    // ----- 5. Transition Cinetic "Open a seam" (16.35 -> 17.50 s) -----
    if (t >= 16.30) {
        // Deux volets noirs ferment proprement sur la couture horizontale centrale, laissant le filet cyan
        const lineAppear = easeOutExpo(invLerp(16.32, 16.58, t));
        const shutterClose = easeInOutQuart(invLerp(16.46, 17.08, t));
        const lineShrink = easeInOutQuart(invLerp(17.10, 17.48, t));

        el.seamMaskTop.style.opacity = "1";
        el.seamMaskBottom.style.opacity = "1";
        el.seamMaskTop.style.transform = `translate3d(0, ${((-1 + shutterClose) * 540).toFixed(2)}px, 0)`;
        el.seamMaskBottom.style.transform = `translate3d(0, ${((1 - shutterClose) * 540).toFixed(2)}px, 0)`;

        const sx = mix(0.02, 1.0, lineAppear) * mix(1.0, 56 / 1920, lineShrink);
        const syShift = mix(0, 41, lineShrink);
        el.seamLine.style.opacity = clamp(lineAppear, 0, 1).toFixed(4);
        el.seamLine.style.transform = `translate3d(0, ${syShift.toFixed(2)}px, 0) scaleX(${sx.toFixed(5)})`;
    } else {
        el.seamMaskTop.style.opacity = "0";
        el.seamMaskBottom.style.opacity = "0";
        el.seamLine.style.opacity = "0";
    }
}

function renderAct4(t) {
    const active = t >= 17.50 && t < 23.50;
    setLayerVisible(el.act4Layer, active);
    if (!active) return;

    const actExit = 1 - easeInOutCubic(invLerp(22.80, 23.46, t));
    el.act4Layer.style.opacity = actExit.toFixed(4);

    // 17.50 - 18.85 s : Slogan 3 plein cadre ("Le luxe d'une interface légère.")
    // 18.85 - 19.45 s : Glisse proprement en tête (y=472 -> 76px, scale 1.0 -> 0.74)
    const leadP = easeOutExpo(invLerp(17.50, 17.94, t));
    const strongP = easeOutExpo(invLerp(17.82, 18.28, t));
    el.a4Lead.style.opacity = clamp(leadP * 1.15, 0, 1).toFixed(4);
    el.a4Lead.style.transform = `translate3d(0, ${((1 - leadP) * 78).toFixed(2)}px, 0)`;
    el.a4Strong.style.opacity = clamp(strongP * 1.15, 0, 1).toFixed(4);
    el.a4Strong.style.transform = `translate3d(0, ${((1 - strongP) * 78).toFixed(2)}px, 0)`;

    const dockP = easeInOutQuart(invLerp(18.78, 19.38, t));
    const headY = mix(0, -390, dockP);
    const headScale = mix(1.0, 0.74, dockP);
    el.act4HeadlineWrap.style.transform =
        `translate3d(0, ${headY.toFixed(2)}px, 0) scale(${headScale.toFixed(4)})`;

    el.a4Rule.style.opacity = (1 - dockP * 0.4).toFixed(4);
    el.a4Rule.style.transform = `scaleX(${mix(1.0, 1.35, dockP).toFixed(4)})`;

    // 19.05 - 23.45 s : Carte Santé TV (149 Mo vs 63 Mo · -58 % RAM)
    const cardIn = easeOutExpo(invLerp(19.05, 19.58, t));
    el.ramCard.style.opacity = cardIn.toFixed(4);
    el.ramCard.style.transform = `translate3d(0, ${((1 - cardIn) * 32).toFixed(2)}px, 0)`;

    const barG = easeOutQuart(invLerp(19.35, 20.15, t));
    const barO = easeOutExpo(invLerp(19.55, 20.30, t));
    el.barGoogle.style.width = `${(barG * 100).toFixed(2)}%`;
    el.barOled.style.width = `${(barO * (63 / 149) * 100).toFixed(2)}%`;
    el.valGoogleRam.textContent = `${Math.round(barG * 149)} Mo`;
    el.valOledRam.textContent = `${Math.round(barO * 63)} Mo`;

    const pillIn = easeOutSpring(invLerp(20.22, 20.62, t));
    el.ramDeltaPill.style.opacity = clamp(pillIn, 0, 1).toFixed(4);
    el.ramDeltaPill.style.transform = `scale(${mix(0.82, 1.0, pillIn).toFixed(4)})`;

    // 20.95 - 23.45 s : 3 piliers en cascade vive (0 pub · ~2 Mo · #000000)
    const pillars = [
        { node: el.pillar1, start: 20.95 },
        { node: el.pillar2, start: 21.18 },
        { node: el.pillar3, start: 21.41 },
    ];
    for (const p of pillars) {
        const u = easeOutExpo(invLerp(p.start, p.start + 0.45, t));
        p.node.style.opacity = u.toFixed(4);
        p.node.style.transform = `translate3d(0, ${((1 - u) * 26).toFixed(2)}px, 0)`;
    }
}

function renderAct5(t) {
    // 23.50 - 27.00 s : Signature verrouillée puis fondu complet vers noir absolu à 27.00 s
    const active = t >= 23.50 && t < 27.00;
    setLayerVisible(el.act5Layer, active);
    if (!active) return;

    // Fondu de sortie doux 26.25 -> 26.96 s (garantit 0 pixel résiduel dès 27.00 s)
    const outAlpha = 1 - easeInOutCubic(invLerp(26.25, 26.96, t));
    el.act5Layer.style.opacity = outAlpha.toFixed(4);

    // 23.50 - 24.30 s : Tracé propre du Prisme Variante A
    const drawTop = easeOutExpo(invLerp(23.50, 24.08, t));
    const drawBot = easeOutExpo(invLerp(23.62, 24.16, t));
    const drawDiag = easeOutExpo(invLerp(23.74, 24.22, t));
    const drawStand = easeOutExpo(invLerp(23.84, 24.28, t));
    const facet = easeOutQuart(invLerp(23.90, 24.34, t));
    const spark = easeOutQuart(invLerp(24.06, 24.38, t));

    el.a5Top.style.strokeDashoffset = (1 - drawTop).toFixed(4);
    el.a5Bottom.style.strokeDashoffset = (1 - drawBot).toFixed(4);
    el.a5Diag.style.strokeDashoffset = (1 - drawDiag).toFixed(4);
    el.a5Stand.style.strokeDashoffset = (1 - drawStand).toFixed(4);
    el.a5Facet.setAttribute("opacity", (facet * 0.92).toFixed(4));
    el.a5Spark.setAttribute("opacity", (spark * 0.95).toFixed(4));

    const pScale = mix(0.92, 1.0, easeOutExpo(invLerp(23.50, 24.25, t)));
    el.act5PrismWrap.style.transform = `scale(${pScale.toFixed(4)})`;

    // 24.00 - 24.55 s : Wordmark + filet cyan + "Allumé. Prêt. Fluide." (stationnaire 24.55 -> 26.25 s !)
    const titleP = easeOutExpo(invLerp(24.00, 24.48, t));
    el.outroTitle.style.opacity = titleP.toFixed(4);
    el.outroTitle.style.transform = `translate3d(0, ${((1 - titleP) * 64).toFixed(2)}px, 0)`;

    const ruleP = easeOutExpo(invLerp(24.16, 24.52, t));
    el.outroRule.style.opacity = ruleP.toFixed(4);
    el.outroRule.style.transform = `scaleX(${ruleP.toFixed(4)})`;

    const subP = easeOutExpo(invLerp(24.22, 24.60, t));
    el.outroSub.style.opacity = subP.toFixed(4);
    el.outroSub.style.transform = `translate3d(0, ${((1 - subP) * 40).toFixed(2)}px, 0)`;
}

function renderFrame(t) {
    // Sécurité absolue OLED 810 : sur la dernière seconde complète (t >= 27.00 s, frames 810..839),
    // 100 % des pixels sont strictement RGB(0,0,0).
    if (t >= 26.999) {
        setLayerVisible(el.act1Layer, false);
        setLayerVisible(el.act23Layer, false);
        setLayerVisible(el.act4Layer, false);
        setLayerVisible(el.act5Layer, false);
        el.blackoutLayer.style.opacity = "1";
        return;
    }

    el.blackoutLayer.style.opacity = "0";
    renderAct1(t);
    renderAct23(t);
    renderAct4(t);
    renderAct5(t);
}

window.renderFrame = renderFrame;
window.DEMO_DURATION_SEC = DURATION_SEC;
window.DEMO_FPS = FPS;

const params = new URLSearchParams(window.location.search);
if (params.has("t")) {
    renderFrame(parseFloat(params.get("t")) || 0);
} else if (params.get("play") === "1") {
    let start = null;
    function step(ts) {
        if (start === null) start = ts;
        const t = ((ts - start) / 1000) % DURATION_SEC;
        renderFrame(t);
        requestAnimationFrame(step);
    }
    requestAnimationFrame(step);
} else {
    renderFrame(0);
}
