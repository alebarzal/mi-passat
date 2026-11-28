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
import { flatten, transformMesh, prune, dedup, weld, simplify, getBounds } from '@gltf-transform/functions';
import { MeshoptSimplifier } from 'meshoptimizer';
import { writeFileSync, statSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const input = process.argv[2];
if (!input) { console.error('Uso: node tools/passat-model/import.mjs <entrada.glb>'); process.exit(1); }
const outDir = resolve(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/models');

const REAL_LENGTH = 4.767;                  // Passat B8 berlina, metros
const PAINT = [0.040, 0.044, 0.050];        // gris oscuro (lineal) ≈ #393c40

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
    m.setBaseColorFactor([...PAINT, 1]).setMetallicFactor(0.6).setRoughnessFactor(0.38);
    m.setExtension('KHR_materials_clearcoat', clearcoat.createClearcoat().setClearcoatFactor(1).setClearcoatRoughnessFactor(0.06));
  } else if (name === 'chrome' || name === 'rims') {
    m.setMetallicFactor(1).setRoughnessFactor(name === 'rims' ? 0.28 : 0.12);
    if (name === 'rims') m.setBaseColorFactor([0.55, 0.56, 0.58, 1]);
  } else if (name === 'negru') {
    m.setRoughnessFactor(0.6);                                // plásticos y neumáticos
  } else if (name === 'glass') {
    m.setBaseColorFactor([0.01, 0.012, 0.015, 0.78]).setRoughnessFactor(0.02).setMetallicFactor(0);
  } else if (name === 'front') {
    m.setBaseColorFactor([0.85, 0.87, 0.9, 1]).setMetallicFactor(0.9).setRoughnessFactor(0.08);  // faros
  } else if (name === 'back') {
    m.setBaseColorFactor([0.45, 0.01, 0.015, 1]).setMetallicFactor(0.2).setRoughnessFactor(0.1); // pilotos
  } else if (name === 'left' || name === 'right') {
    m.setBaseColorFactor([0.9, 0.42, 0.04, 1]).setMetallicFactor(0.2).setRoughnessFactor(0.1);   // intermitentes
  }
}

// --- 4. Ligero para el móvil -------------------------------------------------------------------
await doc.transform(dedup(), weld(), simplify({ simplifier: MeshoptSimplifier, ratio: 0.45, error: 0.0006, lockBorder: true }), prune());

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
const plate = pick(p => Math.abs(p[2]) < 0.08 && Math.abs(p[1] - 0.98) < 0.05, p => -p[0]);

const r3 = v => Math.round(v * 1000) / 1000;
const hud = {
  baked: true,   // la app lo carga tal cual, sin reescalar
  bounds: { length: r3(L), width: r3(bb.max[2] - bb.min[2]), height: r3(bb.max[1] - bb.min[1]) },
  lines: lines.map(l => l.map(p => p.map(r3))),
  hotspots: {
    ...Object.fromEntries(Object.entries(wheelInfo).map(([k, v]) => [k, v.map(r3)])),
    hood: [hood[0], hood[1] + 0.01, hood[2]].map(r3),
    fuel: [fuel[0], fuel[1], fuel[2] + 0.01].map(r3),
    plate: [plate[0] - 0.02, plate[1], 0].map(r3),
  },
};

doc.getRoot().getAsset().generator = 'mi-passat import.mjs';
const glbPath = resolve(outDir, 'passat_b8_custom.glb');
await io.write(glbPath, doc);
writeFileSync(resolve(outDir, 'passat_hud_custom.json'), JSON.stringify(hud));

const triCount = root.listMeshes().flatMap(m => m.listPrimitives()).reduce((a, p) => a + (p.getIndices()?.getCount() ?? 0) / 3, 0);
console.log(`Coche: ${(statSync(glbPath).size / 1048576).toFixed(1)} MB · ${triCount.toLocaleString('es-ES')} triángulos · HUD: ${lines.length} líneas`);
console.log('Medidas', hud.bounds, 'Puntos', hud.hotspots);
