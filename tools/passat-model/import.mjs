// Importa un modelo real del Passat B8 (GLB de Sketchfab) y lo deja listo para la app:
//
//   node tools/passat-model/import.mjs <entrada.glb>
//
// - Lo gira y escala al sistema de la app: metros, X adelante, Y arriba, Z lado derecho,
//   centrado entre las ruedas y con las ruedas apoyadas en y = 0.
// - Quita la malla de colisión, pinta la carrocería en gris oscuro metalizado con barniz
//   (clearcoat) y simplifica las mallas para que vaya fluido en el móvil.
// - Genera el wireframe del HUD (cortes reales de la carrocería) y los puntos interactivos.
//
// Salida: app/src/main/assets/models/passat_b8_custom.glb y passat_hud_custom.json.
// Modelo por defecto: "Volkswagen Passat B8" de Mihai Candrea (CC BY 4.0),
// https://sketchfab.com/3d-models/volkswagen-passat-b8-98c3a29331834026838439c38e5a97e4

import { NodeIO } from '@gltf-transform/core';
import { ALL_EXTENSIONS, KHRMaterialsClearcoat } from '@gltf-transform/extensions';
import { flatten, transformMesh, prune, dedup, weld, simplifyPrimitive, getBounds } from '@gltf-transform/functions';
import { KHRMaterialsUnlit } from '@gltf-transform/extensions';
import { MeshoptSimplifier } from 'meshoptimizer';
import { createCanvas, GlobalFonts } from '@napi-rs/canvas';
import { writeFileSync, statSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const input = process.argv[2];
if (!input) { console.error('Uso: node tools/passat-model/import.mjs <entrada.glb>'); process.exit(1); }
const outDir = resolve(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/models');

const REAL_LENGTH = 4.767;                  // Passat B8 berlina, metros
const PAINT = [0.055, 0.058, 0.064];        // gris oscuro metalizado (lineal) ≈ #424549
const PLATE_TEXT = '1829 JHP';

const io = new NodeIO().registerExtensions(ALL_EXTENSIONS);
const doc = await io.read(input);
const root = doc.getRoot();

// --- 1. Fuera la colisión y todo a la raíz de la escena con su transformación aplicada ----------
for (const n of root.listNodes()) if (/COLIDER/i.test(n.getName())) n.dispose();
await doc.transform(flatten());
for (const n of root.listNodes()) {
  const mesh = n.getMesh();
  if (!mesh) continue;
  transformMesh(mesh, n.getWorldMatrix());
  n.setMatrix([1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1]);
}
for (const n of root.listNodes()) if (!n.getMesh()) { n.listChildren().length === 0 && n.dispose(); }
await doc.transform(prune());

// --- 2. Al sistema de la app ------------------------------------------------------------------
// En el GLB: delante = +Z, izquierda = +X, arriba = +Y. En la app: X adelante, Z derecha.
const wheel = name => root.listNodes().find(n => n.getName().startsWith(name + '_negru'));
const wb = name => getBounds(wheel(name));
const fl = wb('FL'), rl = wb('RL'), fr = wb('FR');
const groundY = Math.min(fl.min[1], rl.min[1]);
const centerX = (fl.min[0] + fl.max[0] + fr.min[0] + fr.max[0]) / 4;
const all = getBounds(root.listScenes()[0]);
const centerZ = (all.min[2] + all.max[2]) / 2;
const s = REAL_LENGTH / (all.max[2] - all.min[2]);
// app = s * R * (p - c), con R: (x, y, z) -> (z, y, -x)
const M = [
  0, 0, -s, 0,
  0, s, 0, 0,
  s, 0, 0, 0,
  -s * centerZ, -s * groundY, s * centerX, 1,
];
for (const mesh of root.listMeshes()) transformMesh(mesh, M);

// --- 3. Materiales ----------------------------------------------------------------------------
const clearcoat = doc.createExtension(KHRMaterialsClearcoat);
for (const m of root.listMaterials()) {
  const name = m.getName();
  if (name === 'primary') {
    m.setName('pintura_gris_oscuro');
    // Pintura metalizada de verdad: base muy metálica con escamas (rugosidad media) y una capa de
    // barniz casi espejo encima. Es el barniz el que dibuja los reflejos nítidos del estudio.
    m.setBaseColorFactor([...PAINT, 1]).setMetallicFactor(0.82).setRoughnessFactor(0.3);
    m.setExtension('KHR_materials_clearcoat', clearcoat.createClearcoat().setClearcoatFactor(1).setClearcoatRoughnessFactor(0.02));
  } else if (name === 'chrome' || name === 'rims') {
    m.setMetallicFactor(1).setRoughnessFactor(name === 'rims' ? 0.22 : 0.06);
    m.setBaseColorFactor(name === 'rims' ? [0.62, 0.63, 0.65, 1] : [0.92, 0.93, 0.95, 1]);
  } else if (name === 'negru') {
    // Neumáticos y plásticos negros: mate, sin brillo de "chicle".
    m.setBaseColorFactor([0.022, 0.022, 0.024, 1]).setMetallicFactor(0).setRoughnessFactor(0.78);
  } else if (name === 'interior') {
    m.setMetallicFactor(0).setRoughnessFactor(0.7);
  } else if (name === 'glass') {
    m.setBaseColorFactor([0.006, 0.008, 0.01, 0.82]).setRoughnessFactor(0).setMetallicFactor(0);
  } else if (name === 'front') {
    m.setBaseColorFactor([0.85, 0.87, 0.9, 1]).setMetallicFactor(0.9).setRoughnessFactor(0.08);  // faros
  } else if (name === 'back') {
    m.setBaseColorFactor([0.45, 0.01, 0.015, 1]).setMetallicFactor(0.2).setRoughnessFactor(0.1); // pilotos
  } else if (name === 'left' || name === 'right') {
    m.setBaseColorFactor([0.9, 0.42, 0.04, 1]).setMetallicFactor(0.2).setRoughnessFactor(0.1);   // intermitentes
  }
}

// --- 4. Ligero para el móvil -------------------------------------------------------------------
// La carrocería, los cristales y las luces se quedan con toda su geometría (simplificarlas deforma
// las superficies y la pintura se ve "blanda"); se aligeran las piezas que apenas se ven de cerca.
await doc.transform(dedup(), weld());
await MeshoptSimplifier.ready;
const KEEP = { interior: 0.3, chrome: 0.45, negru: 0.55, rims: 0.7, oglinzi: 0.6 };
for (const mesh of root.listMeshes()) for (const prim of mesh.listPrimitives()) {
  const ratio = KEEP[prim.getMaterial()?.getName()];
  if (ratio) simplifyPrimitive(prim, { simplifier: MeshoptSimplifier, ratio, error: 0.0008, lockBorder: true });
}
await doc.transform(prune());

// --- 5. Wireframe del HUD: cortes reales de la carrocería -----------------------------------------
const bodyPrims = root.listMeshes()
  .filter(m => /primary|glass|front|back/.test(m.getName()) || m.listPrimitives().some(p => /pintura|glass|front|back/.test(p.getMaterial()?.getName() ?? '')))
  .flatMap(m => m.listPrimitives())
  .filter(p => /pintura|glass|front|back/.test(p.getMaterial()?.getName() ?? ''));
const tris = [];
for (const p of bodyPrims) {
  const pos = p.getAttribute('POSITION'), idx = p.getIndices();
  const n = idx ? idx.getCount() : pos.getCount();
  const v = i => pos.getElement(idx ? idx.getScalar(i) : i, []);
  for (let i = 0; i < n; i += 3) tris.push([v(i), v(i + 1), v(i + 2)]);
}
const bodyVerts = tris.flat();

/** Corta la carrocería con el plano p[axis] = d y devuelve polilíneas encadenadas. */
function slice(axis, d) {
  const segs = [];
  for (const t of tris) {
    const sd = t.map(p => p[axis] - d), pts = [];
    for (let k = 0; k < 3; k++) {
      const a = t[k], b = t[(k + 1) % 3], da = sd[k], db = sd[(k + 1) % 3];
      if ((da < 0) !== (db < 0)) { const u = da / (da - db); pts.push(a.map((x, j) => x + (b[j] - x) * u)); }
    }
    if (pts.length === 2) segs.push(pts);
  }
  const key = p => p.map(x => Math.round(x * 2000)).join(',');
  const adj = new Map();
  segs.forEach((sg, i) => sg.forEach(p => { const k = key(p); (adj.get(k) ?? adj.set(k, []).get(k)).push(i); }));
  const used = new Uint8Array(segs.length), out = [];
  for (let i = 0; i < segs.length; i++) {
    if (used[i]) continue;
    used[i] = 1;
    const chain = [...segs[i]];
    for (const dir of [1, -1]) {
      for (;;) {
        const end = dir > 0 ? chain[chain.length - 1] : chain[0];
        const next = (adj.get(key(end)) ?? []).find(j => !used[j]);
        if (next == null) break;
        used[next] = 1;
        const [a, b] = segs[next], far = key(a) === key(end) ? b : a;
        dir > 0 ? chain.push(far) : chain.unshift(far);
      }
    }
    out.push(chain);
  }
  return out;
}
const len = pl => pl.reduce((a, p, i) => i ? a + Math.hypot(...p.map((x, j) => x - pl[i - 1][j])) : 0, 0);
/** Deja puntos cada ~step metros. */
const thin = (pl, step) => pl.reduce((acc, p, i, arr) => {
  if (!acc.length || i === arr.length - 1 || Math.hypot(...p.map((x, j) => x - acc[acc.length - 1][j])) >= step) acc.push(p);
  return acc;
}, []);
/** El contorno más largo de cada corte (la piel exterior), sin restos interiores. */
const outer = (axis, d, minLen) => slice(axis, d).filter(pl => len(pl) >= minLen).sort((a, b) => len(b) - len(a));

/**
 * Contorno exterior del corte p[axis] = d: la carrocería está hecha de muchas piezas sueltas,
 * así que en vez de encadenar segmentos se toma, en cada dirección desde el centro (u0, v0),
 * el punto de corte más alejado. Las secciones de un coche son casi convexas: sale limpio.
 */
function envelope(axis, d, u, v, u0, v0, bins = 96, keep = () => true) {
  const far = new Array(bins).fill(null);
  for (const [a, b] of slice(axis, d).flatMap(pl => pl.slice(1).map((p, i) => [pl[i], p]))) {
    for (const p of [a, b]) {
      const du = p[u] - u0, dv = p[v] - v0, r = Math.hypot(du, dv);
      const k = Math.floor(((Math.atan2(dv, du) + Math.PI) / (2 * Math.PI)) * bins) % bins;
      if (keep(p) && (!far[k] || r > far[k].r)) far[k] = { p, r };
    }
  }
  const pts = far.filter(Boolean).map(f => f.p);
  if (pts.length > 8) pts.push(pts[0]);
  return pts;
}
// Suaviza un poco los picos sueltos (media con los vecinos).
const smooth = pl => pl.map((p, i) => i === 0 || i === pl.length - 1 ? p : p.map((x, j) => (pl[i - 1][j] + 2 * x + pl[i + 1][j]) / 4));

const bb = getBounds(root.listScenes()[0]);
const L = bb.max[0] - bb.min[0];
const lines = [];
const add = pl => { if (pl.length > 8) lines.push(smooth(pl)); };
// Secciones transversales (plano X), centradas en el habitáculo
for (let i = 0; i <= 12; i++) add(envelope(0, bb.min[0] + 0.14 + (L - 0.28) * i / 12, 2, 1, 0, 0.7, 64));
// Perfil central: techo, parabrisas, capó y maletero
add(envelope(2, 0, 0, 1, 0, 0.6, 160, p => p[1] > 0.3));
// Contornos en planta: cintura y faldón
for (const y of [0.95, 0.72, 0.45]) add(envelope(1, y, 0, 2, 0, 0, 160));

// Ruedas: círculos del neumático y la llanta
const wheelInfo = {};
for (const [name, key] of [['FL', 'wheel_FL'], ['FR', 'wheel_FR'], ['RL', 'wheel_RL'], ['RR', 'wheel_RR']]) {
  const tire = getBounds(wheel(name));
  const rim = getBounds(root.listNodes().find(n => n.getName().startsWith(name + '_rims')));
  const cx = (tire.min[0] + tire.max[0]) / 2, cy = (tire.min[1] + tire.max[1]) / 2;
  const outZ = Math.abs(tire.max[2]) > Math.abs(tire.min[2]) ? tire.max[2] : tire.min[2];
  wheelInfo[key] = [cx, cy, outZ];
  for (const r of [(tire.max[1] - tire.min[1]) / 2, (rim.max[1] - rim.min[1]) / 2]) {
    const c = [];
    for (let k = 0; k <= 32; k++) { const a = k / 32 * Math.PI * 2; c.push([cx + Math.cos(a) * r, cy + Math.sin(a) * r, outZ]); }
    lines.push(c);
  }
}

// --- 6. Puntos interactivos sobre la superficie real ------------------------------------------------
const pick = (filter, score) => bodyVerts.filter(filter).reduce((best, p) => (!best || score(p) > score(best) ? p : best), null);
const frontAxle = wheelInfo.wheel_FL[0], rearAxle = wheelInfo.wheel_RL[0];
const hood = pick(p => Math.abs(p[2]) < 0.08 && p[0] > frontAxle - 0.35 && p[0] < frontAxle - 0.15, p => p[1]);
// Tapa del depósito: costado derecho, aleta trasera por encima de la rueda.
const fuel = pick(p => Math.abs(p[0] - (rearAxle + 0.02)) < 0.05 && Math.abs(p[1] - 0.93) < 0.04 && p[2] > 0, p => p[2]);

// --- 7. Matrículas 1829 JHP y sombra de contacto ------------------------------------------------------
GlobalFonts.registerFromPath('C:/Windows/Fonts/bahnschrift.ttf', 'Bahnschrift');   // DIN 1451, como las placas

/** Textura de una matrícula española (520 × 110 mm a 2 px/mm) con la franja azul de la UE. */
function plateImage(text) {
  const W = 1040, H = 220, c = createCanvas(W, H), g = c.getContext('2d');
  const round = (x, y, w, h, r) => { g.beginPath(); g.roundRect(x, y, w, h, r); };
  round(0, 0, W, H, 18); g.fillStyle = '#16181a'; g.fill();                      // reborde oscuro
  round(6, 6, W - 12, H - 12, 14); g.fillStyle = '#f3f4f0'; g.fill();             // fondo blanco reflectante
  g.save(); round(6, 6, 84, H - 12, 14); g.clip(); g.fillStyle = '#1d46b0'; g.fillRect(6, 6, 84, H - 12); g.restore();
  g.fillStyle = '#ffd200';                                                          // 12 estrellas
  for (let i = 0; i < 12; i++) {
    const a = i / 12 * Math.PI * 2, sx = 48 + Math.cos(a) * 26, sy = 70 + Math.sin(a) * 26;
    g.beginPath();
    for (let k = 0; k < 10; k++) {
      const r = k % 2 ? 2.6 : 6.2, b = -Math.PI / 2 + k * Math.PI / 5;
      g[k ? 'lineTo' : 'moveTo'](sx + Math.cos(b) * r, sy + Math.sin(b) * r);
    }
    g.closePath(); g.fill();
  }
  g.fillStyle = '#ffffff'; g.font = '600 64px Bahnschrift'; g.textAlign = 'center'; g.textBaseline = 'alphabetic';
  g.fillText('E', 48, 184);
  // Caracteres: estrechos y gruesos como la tipografía de las placas.
  g.fillStyle = '#121212'; g.font = '600 176px Bahnschrift'; g.textAlign = 'left';
  const w = g.measureText(text).width, avail = W - 140, sx = Math.min(0.86, avail / w);
  g.save(); g.translate(112 + (avail - w * sx) / 2, 172); g.scale(sx, 1);
  g.lineWidth = 3; g.strokeStyle = '#121212'; g.strokeText(text, 0, 0); g.fillText(text, 0, 0);
  g.restore();
  return c.toBuffer('image/png');
}

/** Sombra de contacto: mancha oscura y difusa con la huella del coche, más densa bajo las ruedas. */
function shadowImage(halfL, halfW, wheels) {
  const W = 512, H = 256, c = createCanvas(W, H), g = c.getContext('2d');
  const img = g.createImageData(W, H);
  for (let j = 0; j < H; j++) for (let i = 0; i < W; i++) {
    const x = (i / (W - 1) * 2 - 1) * SHADOW_L / 2, z = (j / (H - 1) * 2 - 1) * SHADOW_W / 2;
    const dx = Math.max(0, Math.abs(x) - (halfL - 0.25)), dz = Math.max(0, Math.abs(z) - (halfW - 0.18));
    let a = 0.72 * Math.exp(-((Math.hypot(dx, dz) / 0.22) ** 2));
    for (const [wx, wz] of wheels) a = Math.max(a, 0.92 * Math.exp(-(((x - wx) / 0.28) ** 2 + ((z - wz) / 0.13) ** 2)));
    const o = (j * W + i) * 4;
    img.data[o] = img.data[o + 1] = img.data[o + 2] = 0; img.data[o + 3] = Math.round(a * 255);
  }
  g.putImageData(img, 0, 0);
  return c.toBuffer('image/png');
}
const SHADOW_L = 5.4, SHADOW_W = 2.5;

const buffer = root.listBuffers()[0];
const acc = (type, arr) => doc.createAccessor().setType(type).setArray(arr).setBuffer(buffer);
/** Rectángulo con textura; corners = [abajo-izq, abajo-der, arriba-der, arriba-izq] vistos de frente. */
function addQuad(name, corners, normal, material) {
  const prim = doc.createPrimitive()
    .setAttribute('POSITION', acc('VEC3', new Float32Array(corners.flat())))
    .setAttribute('NORMAL', acc('VEC3', new Float32Array([...normal, ...normal, ...normal, ...normal])))
    .setAttribute('TEXCOORD_0', acc('VEC2', new Float32Array([0, 1, 1, 1, 1, 0, 0, 0])))
    .setIndices(acc('SCALAR', new Uint16Array([0, 1, 2, 0, 2, 3])))
    .setMaterial(material);
  root.listScenes()[0].addChild(doc.createNode(name).setMesh(doc.createMesh(name).addPrimitive(prim)));
}

const allVerts = root.listMeshes().flatMap(m => m.listPrimitives())
  .filter(p => /pintura|negru|chrome/.test(p.getMaterial()?.getName() ?? ''))
  .flatMap(p => { const a = p.getAttribute('POSITION'); return Array.from({ length: a.getCount() }, (_, i) => a.getElement(i, [])); });

/** Coloca una placa de 520 × 110 mm pegada a la superficie (side +1 = delante, -1 = detrás). */
function plateQuad(side, cy, material, name) {
  const PW = 0.26, PH = 0.055;
  const protrusion = (y0, y1) => Math.max(...allVerts.filter(p => Math.abs(p[2]) < PW && p[1] > y0 && p[1] < y1).map(p => side * p[0]));
  const pTop = protrusion(cy + 0.02, cy + 0.06), pBot = protrusion(cy - 0.06, cy - 0.02), pMid = protrusion(cy - PH, cy + PH);
  const slope = (pTop - pBot) / 0.08;                       // cuánto sale la superficie al subir
  const n = [side, -slope, 0], nl = Math.hypot(...n); n.forEach((v, i) => (n[i] = v / nl));
  const c = [side * (pMid + 0.006), cy, 0];
  const f = n.map(v => -v);                                 // quien mira la placa mira hacia -n
  const right = [f[1] * 0 - f[2] * 1, f[2] * 0 - f[0] * 0, f[0] * 1 - f[1] * 0]; // f × (0,1,0)
  const rl = Math.hypot(...right); right.forEach((v, i) => (right[i] = v / rl));
  const up = [right[1] * f[2] - right[2] * f[1], right[2] * f[0] - right[0] * f[2], right[0] * f[1] - right[1] * f[0]];
  const at = (a, b) => c.map((v, i) => v + right[i] * a + up[i] * b);
  addQuad(name, [at(-PW, -PH), at(PW, -PH), at(PW, PH), at(-PW, PH)], n, material);
  return c;
}

const plateTex = doc.createTexture('matricula').setImage(plateImage(PLATE_TEXT)).setMimeType('image/png');
const plateMat = doc.createMaterial('matricula').setBaseColorTexture(plateTex).setMetallicFactor(0).setRoughnessFactor(0.4);
const rearPlate = plateQuad(-1, 0.70, plateMat, 'matricula_trasera');
plateQuad(1, 0.43, plateMat, 'matricula_delantera');

const unlit = doc.createExtension(KHRMaterialsUnlit);
const shadowTex = doc.createTexture('sombra').setImage(shadowImage(L / 2, 0.92, Object.values(wheelInfo).map(w => [w[0], Math.sign(w[2]) * 0.8])))
  .setMimeType('image/png');
const shadowMat = doc.createMaterial('sombra_contacto').setBaseColorTexture(shadowTex).setBaseColorFactor([1, 1, 1, 1])
  .setAlphaMode('BLEND').setMetallicFactor(0).setRoughnessFactor(1);
shadowMat.setExtension('KHR_materials_unlit', unlit.createUnlit());
const sy = 0.004, hl = SHADOW_L / 2, hw = SHADOW_W / 2;
// Vista desde arriba: "derecha" de la imagen = +X (morro), "arriba" = -Z.
addQuad('sombra_contacto', [[-hl, sy, hw], [hl, sy, hw], [hl, sy, -hw], [-hl, sy, -hw]], [0, 1, 0], shadowMat);

const r3 = v => Math.round(v * 1000) / 1000;
const hud = {
  baked: true,   // la app lo carga tal cual, sin reescalar
  bounds: { length: r3(L), width: r3(bb.max[2] - bb.min[2]), height: r3(bb.max[1] - bb.min[1]) },
  lines: lines.map(l => l.map(p => p.map(r3))),
  hotspots: {
    ...Object.fromEntries(Object.entries(wheelInfo).map(([k, v]) => [k, v.map(r3)])),
    hood: [hood[0], hood[1] + 0.01, hood[2]].map(r3),
    fuel: [fuel[0], fuel[1], fuel[2] + 0.01].map(r3),
    plate: [rearPlate[0] - 0.01, rearPlate[1], 0].map(r3),
    // Ventanilla del conductor (lado izquierdo, -Z): abre la puerta y muestra el interior.
    interior: [0.32, 1.0, -0.79],
  },
};

// --- 7b. Ópticas: cristales propios y nombres claros para encender las luces -------------------------
// El modelo usaba el mismo cristal tintado (casi negro) para ventanillas y tapas de faros y pilotos,
// así que las luces nunca se veían. Las tapas pasan a cristal transparente propio y la tira inferior
// del faro (luz diurna LED) se separa del intermitente. La app enciende "faro", "luz_diurna" y "piloto".
const lampGlass = doc.createMaterial('cristal_faro').setBaseColorFactor([0.92, 0.94, 0.97, 0.1])
  .setAlphaMode('BLEND').setMetallicFactor(0).setRoughnessFactor(0.02);
const tailGlass = doc.createMaterial('cristal_piloto').setBaseColorFactor([0.55, 0.04, 0.05, 0.3])
  .setAlphaMode('BLEND').setMetallicFactor(0).setRoughnessFactor(0.02);
const drlMat = doc.createMaterial('luz_diurna').setBaseColorFactor([0.85, 0.86, 0.88, 1]).setMetallicFactor(0.2).setRoughnessFactor(0.15);
for (const m of root.listMaterials()) {
  if (m.getName() === 'front') m.setName('faro').setBaseColorFactor([0.8, 0.82, 0.85, 1]).setMetallicFactor(0.6).setRoughnessFactor(0.1);
  if (m.getName() === 'back') m.setName('piloto');
}
for (const node of root.listScenes()[0].listChildren()) {
  const mesh = node.getMesh();
  if (!mesh) continue;
  for (const prim of [...mesh.listPrimitives()]) {
    const name = prim.getMaterial()?.getName();
    if (name !== 'glass' && name !== 'left') continue;
    const { tris, hasUv } = readTris(prim);
    const groups = new Map([[prim.getMaterial(), []], [lampGlass, []], [tailGlass, []], [drlMat, []]]);
    for (const comp of components(tris)) {
      const vs = comp.flat(), cx = vs.reduce((a, v) => a + v.p[0], 0) / vs.length, cy = vs.reduce((a, v) => a + v.p[1], 0) / vs.length;
      let target = prim.getMaterial();
      if (name === 'glass' && cy < 0.95) target = cx > 1.8 ? lampGlass : cx < -1.9 ? tailGlass : target;   // tapas delante / detrás
      if (name === 'left' && cx > 1.9) target = drlMat;                                                  // tira del faro, no el retrovisor
      groups.get(target).push(...comp);
    }
    if (groups.get(prim.getMaterial()).length === tris.length) continue;
    mesh.removePrimitive(prim);
    for (const [mat, t] of groups) if (t.length) mesh.addPrimitive(buildPrim(t, mat, hasUv));
    prim.dispose();
  }
}

// --- 8. Piezas que se abren: capó, maletero y puerta del conductor ------------------------------------
// La carrocería del modelo es una sola malla, así que se recorta por las líneas de cada panel
// (planos) y cada panel pasa a un nodo propio con el origen en su bisagra. La app solo tiene que
// girar ese nodo ("capo", "maletero", "puerta_conductor") para abrirlo.
//
// Región = intersección de semiespacios {n, d}: un punto p está dentro si n·p <= d.
const plane = (n, d) => ({ n, d });
const PANELS = [
  {
    name: 'capo', hinge: [1.27, 0.955, 0],
    planes: [plane([-1, 0, 0], -1.25), plane([0, -1, 0], -0.715), plane([0.08, 0, 1], 0.78), plane([0.08, 0, -1], 0.78)],
  },
  {
    name: 'maletero', hinge: [-1.9, 1.02, 0],
    planes: [plane([1, 0, 0], -1.89), plane([0, -1, 0], -0.615), plane([0, 0, 1], 0.578), plane([0, 0, -1], 0.578)],
  },
  {
    name: 'puerta_conductor', hinge: [0.99, 0.6, -0.87],
    planes: [plane([-1, 0, 0], 0.175), plane([1, 0, 0], 0.985), plane([0, -1, 0], -0.265), plane([0, 1, 0], 1.32),
      plane([0, 0, 1], -0.6), plane([0.615, 1, 0], 1.555)],
    // Se quedan en el coche: el cinturón y sus anclajes (pegados al pilar central, por dentro del
    // guarnecido de la puerta) y lo que asoma por delante de la puerta (salpicadero).
    keep: (min, max) => ((min[0] + max[0]) / 2 < 0.05 && max[2] > -0.66) || max[0] > 1.03,
  },
];
const dist = (pl, p) => pl.n[0] * p[0] + pl.n[1] * p[1] + pl.n[2] * p[2] - pl.d;
const inside = (panel, p, tol = 0) => panel.planes.every(pl => dist(pl, p) <= tol);

/** Lee un primitivo como triángulos de vértices {p, n, uv}. */
function readTris(prim) {
  const pos = prim.getAttribute('POSITION'), nor = prim.getAttribute('NORMAL'), uv = prim.getAttribute('TEXCOORD_0');
  const idx = prim.getIndices(), count = idx ? idx.getCount() : pos.getCount();
  const vert = i => ({ p: pos.getElement(i, []), n: nor ? nor.getElement(i, []) : [0, 1, 0], uv: uv ? uv.getElement(i, []) : [0, 0] });
  const tris = [];
  for (let t = 0; t < count; t += 3) tris.push([0, 1, 2].map(k => vert(idx ? idx.getScalar(t + k) : t + k)));
  return { tris, hasUv: !!uv };
}
const mix = (a, b, t) => ({
  p: a.p.map((v, i) => v + (b.p[i] - v) * t),
  n: (() => { const n = a.n.map((v, i) => v + (b.n[i] - v) * t), l = Math.hypot(...n) || 1; return n.map(v => v / l); })(),
  uv: a.uv.map((v, i) => v + (b.uv[i] - v) * t),
});
/** Corta un polígono con un plano: [parte dentro, parte fuera]. */
function splitPoly(poly, pl) {
  const ins = [], out = [];
  for (let i = 0; i < poly.length; i++) {
    const a = poly[i], b = poly[(i + 1) % poly.length], da = dist(pl, a.p), db = dist(pl, b.p);
    (da <= 0 ? ins : out).push(a);
    if ((da <= 0) !== (db <= 0)) { const c = mix(a, b, da / (da - db)); ins.push(c); out.push(c); }
  }
  return [ins, out];
}
const fan = poly => poly.slice(2).map((_, i) => [poly[0], poly[i + 1], poly[i + 2]]);

/** Primitivo nuevo (no indexado) a partir de triángulos, desplazado por -offset. */
function buildPrim(tris, material, hasUv, offset = [0, 0, 0]) {
  const P = [], N = [], U = [];
  for (const t of tris) for (const v of t) { P.push(v.p[0] - offset[0], v.p[1] - offset[1], v.p[2] - offset[2]); N.push(...v.n); U.push(...v.uv); }
  const prim = doc.createPrimitive().setMaterial(material)
    .setAttribute('POSITION', acc('VEC3', new Float32Array(P))).setAttribute('NORMAL', acc('VEC3', new Float32Array(N)));
  if (hasUv) prim.setAttribute('TEXCOORD_0', acc('VEC2', new Float32Array(U)));
  return prim;
}

/** Piezas sueltas (componentes conexas por posición) de una lista de triángulos. */
function components(tris) {
  const key = p => p.map(x => Math.round(x * 2000)).join(',');
  const parent = tris.map((_, i) => i), owner = new Map();
  const find = a => { while (parent[a] !== a) { parent[a] = parent[parent[a]]; a = parent[a]; } return a; };
  tris.forEach((t, i) => t.forEach(v => {
    const k = key(v.p);
    if (owner.has(k)) { const a = find(i), b = find(owner.get(k)); if (a !== b) parent[a] = b; } else owner.set(k, i);
  }));
  const groups = new Map();
  tris.forEach((t, i) => { const r = find(i); (groups.get(r) ?? groups.set(r, []).get(r)).push(t); });
  return [...groups.values()];
}

const panelTris = PANELS.map(() => new Map());   // material -> {tris, hasUv}
const SKIP = /^(FL|FR|RL|RR)_|sombra|matricula_delantera/;
for (const node of root.listScenes()[0].listChildren()) {
  const mesh = node.getMesh();
  if (!mesh || SKIP.test(node.getName())) continue;
  for (const prim of [...mesh.listPrimitives()]) {
    const mat = prim.getMaterial(), { tris, hasUv } = readTris(prim);
    const stay = [], moved = PANELS.map(() => []);
    if (mat?.getName() === 'pintura_gris_oscuro') {
      // Chapa: corte exacto por los planos de cada panel.
      for (const t of tris) {
        let rest = [t];
        PANELS.forEach((panel, k) => {
          const next = [];
          for (const tri of rest) {
            let poly = tri, outs = [];
            for (const pl of panel.planes) { const [i, o] = splitPoly(poly, pl); if (o.length >= 3) outs.push(o); poly = i; if (poly.length < 3) break; }
            if (poly.length >= 3) moved[k].push(...fan(poly));
            for (const o of outs) next.push(...fan(o));
          }
          rest = next;
        });
        stay.push(...rest);
      }
    } else {
      // Resto (cristales, cromados, guarnecidos, retrovisor, matrícula...): la pieza entera va con el
      // panel si al menos el 75 % de sus vértices cae dentro.
      for (const comp of components(tris)) {
        const vs = comp.flat();
        const min = [0, 1, 2].map(j => Math.min(...vs.map(v => v.p[j]))), max = [0, 1, 2].map(j => Math.max(...vs.map(v => v.p[j])));
        const k = PANELS.findIndex(panel => !panel.keep?.(min, max) &&
          vs.filter(v => inside(panel, v.p, 0.02)).length >= 0.75 * vs.length);
        (k >= 0 ? moved[k] : stay).push(...comp);
      }
    }
    if (moved.every(m => m.length === 0)) continue;
    moved.forEach((m, k) => {
      if (!m.length) return;
      const entry = panelTris[k].get(mat) ?? panelTris[k].set(mat, { tris: [], hasUv }).get(mat);
      entry.tris.push(...m);
    });
    mesh.removePrimitive(prim);
    if (stay.length) mesh.addPrimitive(buildPrim(stay, mat, hasUv));
    prim.dispose();
  }
}
PANELS.forEach((panel, k) => {
  const mesh = doc.createMesh(panel.name);
  for (const [mat, { tris, hasUv }] of panelTris[k]) mesh.addPrimitive(buildPrim(tris, mat, hasUv, panel.hinge));
  root.listScenes()[0].addChild(doc.createNode(panel.name).setTranslation(panel.hinge).setMesh(mesh));
  console.log(`Panel ${panel.name}: ${[...panelTris[k].values()].reduce((a, e) => a + e.tris.length, 0)} triángulos`);
});
// Por dentro los paneles y la carrocería también se ven al abrir: chapa a dos caras.
root.listMaterials().find(m => m.getName() === 'pintura_gris_oscuro')?.setDoubleSided(true);

// Vano motor y maletero: al abrir no debe verse el suelo a través del coche.
const makeMat = (name, color, metallic, roughness) =>
  doc.createMaterial(name).setBaseColorFactor([...color, 1]).setMetallicFactor(metallic).setRoughnessFactor(roughness);
const bayMat = makeMat('vano', [0.012, 0.012, 0.013], 0, 0.9);
const engineMat = makeMat('motor', [0.06, 0.062, 0.066], 0.5, 0.45);
const engineCoverMat = makeMat('tapa_motor', [0.02, 0.02, 0.022], 0.1, 0.55);
const oilMat = makeMat('tapon_aceite', [0.85, 0.55, 0.03], 0, 0.4);
const coolantMat = makeMat('deposito_refrigerante', [0.75, 0.74, 0.7], 0, 0.35);
const pinkMat = makeMat('tapon_refrigerante', [0.8, 0.12, 0.45], 0, 0.4);
const blueMat = makeMat('tapon_limpiaparabrisas', [0.08, 0.3, 0.85], 0, 0.4);
const carpetMat = makeMat('moqueta_maletero', [0.018, 0.018, 0.02], 0, 1);

/** Caja alineada con los ejes, de min a max. */
function addBox(name, min, max, material) {
  const [x0, y0, z0] = min, [x1, y1, z1] = max, P = [], N = [];
  const face = (n, a, b, c, d) => { for (const v of [a, b, c, a, c, d]) { P.push(...v); N.push(...n); } };
  face([1, 0, 0], [x1, y0, z1], [x1, y0, z0], [x1, y1, z0], [x1, y1, z1]);
  face([-1, 0, 0], [x0, y0, z0], [x0, y0, z1], [x0, y1, z1], [x0, y1, z0]);
  face([0, 1, 0], [x0, y1, z1], [x1, y1, z1], [x1, y1, z0], [x0, y1, z0]);
  face([0, -1, 0], [x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1]);
  face([0, 0, 1], [x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1]);
  face([0, 0, -1], [x1, y0, z0], [x0, y0, z0], [x0, y1, z0], [x1, y1, z0]);
  const prim = doc.createPrimitive().setMaterial(material)
    .setAttribute('POSITION', acc('VEC3', new Float32Array(P))).setAttribute('NORMAL', acc('VEC3', new Float32Array(N)));
  root.listScenes()[0].addChild(doc.createNode(name).setMesh(doc.createMesh(name).addPrimitive(prim)));
}
/** Tapón: cilindro vertical (prisma de 16 lados) con base en (x, y, z). */
function addCap(name, [x, y, z], r, h, material) {
  const P = [], N = [], S = 16;
  for (let i = 0; i < S; i++) {
    const a0 = i / S * 2 * Math.PI, a1 = (i + 1) / S * 2 * Math.PI;
    const p = (a, yy) => [x + Math.cos(a) * r, yy, z + Math.sin(a) * r];
    const n = a => [Math.cos(a), 0, Math.sin(a)];
    for (const [pp, nn] of [[p(a0, y), n(a0)], [p(a1, y + h), n(a1)], [p(a1, y), n(a1)], [p(a0, y), n(a0)], [p(a0, y + h), n(a0)], [p(a1, y + h), n(a1)]]) { P.push(...pp); N.push(...nn); }
    for (const pp of [[x, y + h, z], p(a1, y + h), p(a0, y + h)]) { P.push(...pp); N.push(0, 1, 0); }
  }
  const prim = doc.createPrimitive().setMaterial(material)
    .setAttribute('POSITION', acc('VEC3', new Float32Array(P))).setAttribute('NORMAL', acc('VEC3', new Float32Array(N)));
  root.listScenes()[0].addChild(doc.createNode(name).setMesh(doc.createMesh(name).addPrimitive(prim)));
}
// Motor (siempre por debajo del capó cerrado: el capó va de y≈0,95 atrás a y≈0,78 delante).
addBox('vano_motor', [1.27, 0.34, -0.66], [2.16, 0.66, 0.66], bayMat);
addBox('bloque_motor', [1.42, 0.62, -0.42], [1.92, 0.76, 0.32], engineMat);
addBox('tapa_motor', [1.46, 0.76, -0.36], [1.86, 0.8, 0.26], engineCoverMat);
addCap('tapon_aceite', [1.62, 0.8, -0.05], 0.03, 0.035, oilMat);
addBox('deposito_refrigerante', [1.34, 0.64, 0.42], [1.5, 0.82, 0.58], coolantMat);
addCap('tapon_refrigerante', [1.42, 0.82, 0.5], 0.032, 0.03, pinkMat);
addCap('tapon_limpiaparabrisas', [1.98, 0.66, -0.56], 0.028, 0.06, blueMat);
// Maletero: suelo enmoquetado y respaldo de los asientos traseros.
addBox('suelo_maletero', [-2.25, 0.42, -0.6], [-1.5, 0.5, 0.6], carpetMat);
addBox('fondo_maletero', [-1.58, 0.5, -0.6], [-1.5, 0.95, 0.6], carpetMat);

await doc.transform(weld(), prune());

doc.getRoot().getAsset().generator = 'mi-passat import.mjs';
const glbPath = resolve(outDir, 'passat_b8_custom.glb');
await io.write(glbPath, doc);
writeFileSync(resolve(outDir, 'passat_hud_custom.json'), JSON.stringify(hud));

const triCount = root.listMeshes().flatMap(m => m.listPrimitives()).reduce((a, p) => a + (p.getIndices()?.getCount() ?? 0) / 3, 0);
console.log(`Coche: ${(statSync(glbPath).size / 1048576).toFixed(1)} MB · ${triCount.toLocaleString('es-ES')} triángulos · HUD: ${lines.length} líneas`);
console.log('Medidas', hud.bounds, 'Puntos', hud.hotspots);
