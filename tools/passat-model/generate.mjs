// Generador del modelo 3D del VW Passat B8 berlina (2015, pre-restyling), gris oscuro, 1829 JHP.
//
// Uso:   node tools/passat-model/generate.mjs
// Salida (app/src/main/assets/models/):
//   passat_b8.glb      coche
//   hud_floor.glb      rejilla luminosa del suelo
//   passat_hud.json    líneas del wireframe del HUD y puntos interactivos
//
// Sin dependencias. Cómo está hecho:
//   1. Carrocería por secciones (loft) con las cotas reales del B8 y dos tiras por sección
//      (bajo y sobre la línea de hombro) para que esa arista quede viva, como en el coche real.
//   2. Habitáculo (techo y pilares) por secciones, en color carrocería.
//   3. Detalles "pegados" a la superficie: se lanzan rayos contra la carrocería y se crea una malla
//      que sigue su forma (cristales, faros, parrilla, pilotos, juntas de puertas, tapa de depósito...).
//   4. Llantas de 10 radios (5 dobles), neumático 215/60 R16, disco de freno y pinza.
//
// Ejes: X hacia delante (morro en +X), Y hacia arriba (suelo en Y = 0), Z hacia el lado derecho.
// Cotas: largo 4,767 · ancho 1,832 · alto 1,456 · batalla 2,791 m.

import { writeFileSync, mkdirSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const outDir = resolve(here, '../../app/src/main/assets/models');
mkdirSync(outDir, { recursive: true });

// =====================================================================================
// Cotas
// =====================================================================================
const L = 4.767, HALF_L = L / 2;
const W = 1.832;
const FRONT_AXLE = 1.45, REAR_AXLE = FRONT_AXLE - 2.791;   // voladizos 0,93 / 1,04 m
const TIRE_R = 0.332, TIRE_HW = 0.1075, RIM_R = 0.203;     // 215/60 R16
const TRACK_HALF = 0.785;
const ARCH_R = 0.392;

const lerp = (a, b, t) => a + (b - a) * t;
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));

// Interpolación cúbica monótona (Fritsch–Carlson): curvas suaves sin ondas ni rebotes.
function spline(points) {
  const p = [...points].sort((a, b) => a[0] - b[0]);
  const n = p.length, xs = p.map(q => q[0]), ys = p.map(q => q[1]);
  const d = [], m = new Array(n);
  for (let i = 0; i < n - 1; i++) d.push((ys[i + 1] - ys[i]) / (xs[i + 1] - xs[i]));
  m[0] = d[0]; m[n - 1] = d[n - 2];
  for (let i = 1; i < n - 1; i++) m[i] = d[i - 1] * d[i] <= 0 ? 0 : (d[i - 1] + d[i]) / 2;
  for (let i = 0; i < n - 1; i++) {
    if (d[i] === 0) { m[i] = 0; m[i + 1] = 0; continue; }
    const a = m[i] / d[i], b = m[i + 1] / d[i], s = a * a + b * b;
    if (s > 9) { const t = 3 / Math.sqrt(s); m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]; }
  }
  return x => {
    if (x <= xs[0]) return ys[0];
    if (x >= xs[n - 1]) return ys[n - 1];
    let i = 0; while (x > xs[i + 1]) i++;
    const h = xs[i + 1] - xs[i], t = (x - xs[i]) / h, t2 = t * t, t3 = t2 * t;
    return (2 * t3 - 3 * t2 + 1) * ys[i] + (t3 - 2 * t2 + t) * h * m[i] + (-2 * t3 + 3 * t2) * ys[i + 1] + (t3 - t2) * h * m[i + 1];
  };
}

// =====================================================================================
// Perfiles de la carrocería (vista lateral y en planta)
// =====================================================================================
// Altura del borde superior: capó → base del parabrisas → cintura → maletero alto → trasera.
// El maletero acaba en un pequeño labio de alerón; el capó cae suave hasta la parrilla.
const topAt = spline([
  [-HALF_L, 0.86], [-2.37, 0.95], [-2.33, 1.01], [-2.27, 1.04], [-2.1, 1.045], [-1.65, 1.04], [-1.45, 1.025],
  [-0.6, 1.0], [0.3, 0.978], [0.86, 0.955], [1.4, 0.915], [1.9, 0.862], [2.15, 0.83], [2.28, 0.8], [2.35, 0.77], [HALF_L, 0.72],
]);
// Medio ancho en planta: morro y trasera muy redondeados vistos desde arriba (como el B8 real).
const widthAt = spline([
  [-HALF_L, 0.66], [-2.37, 0.755], [-2.33, 0.805], [-2.25, 0.85], [-2.1, 0.875], [-1.8, 0.903], [-1.3, 0.913], [0, 0.916],
  [1.3, 0.912], [1.8, 0.9], [2.05, 0.872], [2.2, 0.83], [2.3, 0.77], [2.35, 0.7], [HALF_L, 0.58],
]);
// Abombado central del capó (las dos nervaduras del B8) y ligera curvatura del techo del maletero.
const crownAt = x => x > 0.9 ? 0.028 * clamp((x - 0.9) / 0.4, 0, 1) * clamp((HALF_L - x) / 0.25, 0, 1) : x < -1.6 ? 0.012 : 0.0;
// Altura del bajo (libre al suelo y paragolpes), con los pasos de rueda.
const sillAt = spline([[-HALF_L, 0.34], [-2.3, 0.27], [-2.0, 0.205], [-1.7, 0.18], [1.9, 0.18], [2.15, 0.2], [2.3, 0.22], [HALF_L, 0.25]]);
function bottomAt(x) {
  let y = sillAt(x);
  for (const ax of [FRONT_AXLE, REAR_AXLE]) {
    const d = Math.abs(x - ax);
    if (d < ARCH_R) y = Math.max(y, TIRE_R + Math.sqrt(ARCH_R * ARCH_R - d * d));
  }
  return y;
}
// Línea de hombro ("tornado line"): casi recta, del faro al piloto, subiendo hacia atrás.
function creaseAt(x) {
  const raw = lerp(0.79, 0.915, clamp((2.3 - x) / 4.6, 0, 1));
  return clamp(raw, bottomAt(x) + 0.05, topAt(x) - 0.07);
}

// Habitáculo: parabrisas tumbado, techo largo y luneta con caída suave.
const GH_REAR = -1.62, GH_FRONT = 0.88;
const roofAt = spline([
  [GH_REAR, 1.035], [-1.42, 1.13], [-1.15, 1.29], [-0.85, 1.395], [-0.5, 1.447], [-0.25, 1.456],
  [0.0, 1.445], [0.25, 1.38], [0.55, 1.22], [GH_FRONT, 0.98],
]);
const beltAt = x => topAt(x) - 0.006;
const ghBeltHalf = x => widthAt(x) * 0.885;
const RAIL_HALF = 0.595;

// =====================================================================================
// Mallas
// =====================================================================================
class Mesh {
  constructor(name, material) { this.name = name; this.material = material; this.pos = []; this.idx = []; }
  v(x, y, z) { this.pos.push(x, y, z); return this.pos.length / 3 - 1; }
  tri(a, b, c) { this.idx.push(a, b, c); }
  quad(a, b, c, d) { this.tri(a, b, c); this.tri(a, c, d); }
  // Une polilíneas consecutivas (todas con el mismo número de puntos).
  strip(rows, closed = false) {
    const base = rows.map(r => r.map(p => this.v(p[0], p[1], p[2])));
    const n = rows[0].length;
    for (let i = 0; i < base.length - 1; i++) {
      for (let j = 0; j < (closed ? n : n - 1); j++) {
        const j2 = (j + 1) % n;
        this.quad(base[i][j], base[i + 1][j], base[i + 1][j2], base[i][j2]);
      }
    }
    return base;
  }
  // Tapa un anillo cerrado con un abanico.
  cap(ring) {
    const c = ring.reduce((a, p) => [a[0] + p[0], a[1] + p[1], a[2] + p[2]], [0, 0, 0]).map(s => s / ring.length);
    const ci = this.v(...c), ids = ring.map(p => this.v(...p));
    for (let j = 0; j < ids.length; j++) this.tri(ci, ids[j], ids[(j + 1) % ids.length]);
  }
  box(cx, cy, cz, sx, sy, sz) {
    const r = [];
    for (const dx of [-1, 1]) r.push([[cx + dx * sx / 2, cy - sy / 2, cz - sz / 2], [cx + dx * sx / 2, cy - sy / 2, cz + sz / 2], [cx + dx * sx / 2, cy + sy / 2, cz + sz / 2], [cx + dx * sx / 2, cy + sy / 2, cz - sz / 2]]);
    this.strip(r, true); this.cap(r[0]); this.cap(r[1]);
  }
  normals() {
    const n = new Float32Array(this.pos.length), P = this.pos;
    for (let i = 0; i < this.idx.length; i += 3) {
      const a = this.idx[i], b = this.idx[i + 1], c = this.idx[i + 2];
      const ux = P[b * 3] - P[a * 3], uy = P[b * 3 + 1] - P[a * 3 + 1], uz = P[b * 3 + 2] - P[a * 3 + 2];
      const vx = P[c * 3] - P[a * 3], vy = P[c * 3 + 1] - P[a * 3 + 1], vz = P[c * 3 + 2] - P[a * 3 + 2];
      const nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
      for (const k of [a, b, c]) { n[k * 3] += nx; n[k * 3 + 1] += ny; n[k * 3 + 2] += nz; }
    }
    for (let i = 0; i < n.length; i += 3) { const l = Math.hypot(n[i], n[i + 1], n[i + 2]) || 1; n[i] /= l; n[i + 1] /= l; n[i + 2] /= l; }
    return n;
  }
}

// =====================================================================================
// Materiales (PBR; la pintura lleva barniz con KHR_materials_clearcoat)
// =====================================================================================
const M = {
  paint: { name: 'pintura_gris_urano', baseColorFactor: [0.11, 0.118, 0.128, 1], metallicFactor: 0.65, roughnessFactor: 0.33, clearcoat: [1.0, 0.04] },
  glass: { name: 'cristal_tintado', baseColorFactor: [0.006, 0.008, 0.01, 1], metallicFactor: 0.0, roughnessFactor: 0.02, clearcoat: [1.0, 0.0] },
  black: { name: 'negro_brillo', baseColorFactor: [0.01, 0.01, 0.012, 1], metallicFactor: 0.0, roughnessFactor: 0.25 },
  matte: { name: 'plastico_negro', baseColorFactor: [0.02, 0.02, 0.022, 1], metallicFactor: 0.0, roughnessFactor: 0.75 },
  gap: { name: 'junta', baseColorFactor: [0.0, 0.0, 0.0, 1], metallicFactor: 0.0, roughnessFactor: 0.9 },
  chrome: { name: 'cromado', baseColorFactor: [0.92, 0.93, 0.95, 1], metallicFactor: 1.0, roughnessFactor: 0.1 },
  headlight: { name: 'faro', baseColorFactor: [0.8, 0.82, 0.86, 1], metallicFactor: 1.0, roughnessFactor: 0.08, emissiveFactor: [0.08, 0.09, 0.1] },
  drl: { name: 'led_diurno', baseColorFactor: [1, 1, 1, 1], metallicFactor: 0, roughnessFactor: 0.3, emissiveFactor: [1, 1, 1] },
  taillight: { name: 'piloto', baseColorFactor: [0.42, 0.012, 0.012, 1], metallicFactor: 0.2, roughnessFactor: 0.08, clearcoat: [1, 0.02] },
  taillightDark: { name: 'piloto_ahumado', baseColorFactor: [0.12, 0.01, 0.012, 1], metallicFactor: 0.2, roughnessFactor: 0.08 },
  tailLed: { name: 'led_piloto', baseColorFactor: [1, 0.1, 0.08, 1], metallicFactor: 0, roughnessFactor: 0.3, emissiveFactor: [0.9, 0.04, 0.02] },
  amber: { name: 'intermitente', baseColorFactor: [0.9, 0.45, 0.05, 1], metallicFactor: 0, roughnessFactor: 0.2, emissiveFactor: [0.25, 0.1, 0.0] },
  plate: { name: 'matricula', baseColorFactor: [0.85, 0.85, 0.83, 1], metallicFactor: 0.0, roughnessFactor: 0.45 },
  plateBlue: { name: 'matricula_azul', baseColorFactor: [0.02, 0.08, 0.45, 1], metallicFactor: 0, roughnessFactor: 0.5 },
  plateInk: { name: 'matricula_letras', baseColorFactor: [0.01, 0.01, 0.01, 1], metallicFactor: 0, roughnessFactor: 0.6 },
  tire: { name: 'neumatico', baseColorFactor: [0.022, 0.022, 0.024, 1], metallicFactor: 0.0, roughnessFactor: 0.92 },
  rim: { name: 'llanta', baseColorFactor: [0.66, 0.68, 0.7, 1], metallicFactor: 0.95, roughnessFactor: 0.22 },
  rimDark: { name: 'llanta_interior', baseColorFactor: [0.12, 0.12, 0.13, 1], metallicFactor: 0.8, roughnessFactor: 0.45 },
  brake: { name: 'disco_freno', baseColorFactor: [0.3, 0.3, 0.31, 1], metallicFactor: 0.9, roughnessFactor: 0.5 },
};

// =====================================================================================
// Carrocería
// =====================================================================================
// Sección: dos polilíneas que cruzan de un lado al otro (bajo y sobre la línea de hombro).
// `round` (0..1) redondea los extremos: el borde superior cae y el inferior sube, como un paragolpes.
function bodySection(x, round = 0) {
  const y0 = bottomAt(x) + round * 0.06, yt = topAt(x) - round * (x > 0 ? 0.045 : 0.022), yc = Math.min(creaseAt(x), yt - 0.05);
  const w = widthAt(x), h = yt - yc, c = crownAt(x);
  const lowerR = [
    [x, y0, 0], [x, y0, w * 0.8], [x, y0 + 0.012, w * 0.9], [x, y0 + 0.04, w * 0.955], [x, y0 + 0.09, w * 0.985],
    // Nervadura baja de las puertas: un rehundido suave que capta la luz y rompe el lateral.
    [x, lerp(y0, yc, 0.3), w * 0.994], [x, lerp(y0, yc, 0.42), w * 0.978], [x, lerp(y0, yc, 0.5), w * 0.99],
    [x, lerp(y0, yc, 0.72), w * 1.0], [x, yc - 0.012, w * 0.997], [x, yc, w * 0.994],
  ];
  // Sobre la línea de hombro: aleta que se redondea suave hacia el capó / maletero, con abombado central.
  const upperR = [
    [x, yc, w * 0.994], [x, yc + 0.3 * h, w * 0.978], [x, yc + 0.6 * h, w * 0.952], [x, yc + 0.82 * h, w * 0.918],
    [x, yt - 0.012, w * 0.872], [x, yt - 0.003, w * 0.81], [x, yt + 0.004 + c * 0.25, w * 0.7],
    [x, yt + 0.01 + c * 0.75, w * 0.45], [x, yt + 0.012 + c, w * 0.2], [x, yt + 0.013 + c, 0],
  ];
  const mirror = pts => pts.map(p => [p[0], p[1], -p[2]]);
  const lower = [...lowerR].reverse().concat(mirror(lowerR).slice(1));     // lado derecho -> izquierdo por abajo
  const upper = upperR.concat(mirror(upperR).reverse().slice(1));          // lado derecho -> izquierdo por arriba
  return { lower, upper };
}

const body = new Mesh('carroceria', M.paint);
{
  const xs = [];
  for (let i = 0; i <= 380; i++) xs.push(lerp(-HALF_L, HALF_L, i / 380));
  const ROUND = 0.16;   // radio del redondeo de morro y trasera en vista lateral
  const lowers = [], uppers = [];
  for (const x of xs) {
    const d = Math.min(x + HALF_L, HALF_L - x);
    const t = clamp(1 - d / ROUND, 0, 1);
    const s = bodySection(x, 1 - Math.sqrt(1 - t * t));
    lowers.push(s.lower); uppers.push(s.upper);
  }
  body.strip(lowers);
  body.strip(uppers);
  for (const k of [0, xs.length - 1]) body.cap(lowers[k].concat([...uppers[k]].reverse()));
}

// Habitáculo (techo y pilares) en color carrocería; los cristales van encima.
const greenhouse = new Mesh('habitaculo', M.paint);
{
  const rows = [];
  for (let i = 0; i <= 120; i++) {
    const x = lerp(GH_REAR, GH_FRONT, i / 120);
    const yb = beltAt(x) - 0.004, yr = Math.max(roofAt(x), yb + 0.004), h = yr - yb;
    const wb = ghBeltHalf(x), wr = Math.min(RAIL_HALF, wb);
    const rail = yb + Math.max(0, h - 0.045);
    // Laterales que caen hacia dentro y techo curvo.
    const right = [
      [x, yb, wb], [x, yb + h * 0.3, lerp(wb, wr, 0.4)], [x, yb + h * 0.62, lerp(wb, wr, 0.78)],
      [x, rail, wr], [x, yr - 0.022, wr * 0.9], [x, yr - 0.01, wr * 0.7], [x, yr - 0.003, wr * 0.4], [x, yr, 0],
    ];
    rows.push(right.concat(right.slice(0, -1).reverse().map(p => [p[0], p[1], -p[2]])));
  }
  greenhouse.strip(rows);
}

// =====================================================================================
// Rayos contra la superficie (para pegar detalles)
// =====================================================================================
function triangles(...ms) {
  const tris = [];
  for (const m of ms) {
    const P = m.pos;
    for (let i = 0; i < m.idx.length; i += 3) {
      const a = m.idx[i] * 3, b = m.idx[i + 1] * 3, c = m.idx[i + 2] * 3;
      const t = [P[a], P[a + 1], P[a + 2], P[b], P[b + 1], P[b + 2], P[c], P[c + 1], P[c + 2]];
      tris.push({
        t,
        min: [Math.min(t[0], t[3], t[6]), Math.min(t[1], t[4], t[7]), Math.min(t[2], t[5], t[8])],
        max: [Math.max(t[0], t[3], t[6]), Math.max(t[1], t[4], t[7]), Math.max(t[2], t[5], t[8])],
      });
    }
  }
  return tris;
}
const SURF = triangles(body, greenhouse);

// Rayos paralelos al eje `axis` (0=X, 1=Y, 2=Z) que vienen desde el lado `sign`;
// (u,v) son los otros dos ejes. Devuelve (u,v) -> { p, n } del primer impacto, o null.
function projector(axis, sign) {
  const [ua, va] = axis === 0 ? [2, 1] : axis === 1 ? [0, 2] : [0, 1];
  // Rejilla 2D de triángulos para no probarlos todos.
  const CELL = 0.05, grid = new Map();
  for (const tr of SURF) {
    for (let i = Math.floor(tr.min[ua] / CELL); i <= Math.floor(tr.max[ua] / CELL); i++)
      for (let j = Math.floor(tr.min[va] / CELL); j <= Math.floor(tr.max[va] / CELL); j++) {
        const k = i + ':' + j; if (!grid.has(k)) grid.set(k, []); grid.get(k).push(tr);
      }
  }
  return (u, v) => {
    const cell = grid.get(Math.floor(u / CELL) + ':' + Math.floor(v / CELL));
    if (!cell) return null;
    let best = null, bestDepth = -Infinity;
    for (const tr of cell) {
      if (u < tr.min[ua] - 1e-7 || u > tr.max[ua] + 1e-7 || v < tr.min[va] - 1e-7 || v > tr.max[va] + 1e-7) continue;
      const t = tr.t;
      const ax = t[ua], ay = t[va], bx = t[3 + ua], by = t[3 + va], cx = t[6 + ua], cy = t[6 + va];
      const det = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy);
      if (Math.abs(det) < 1e-14) continue;
      const l1 = ((by - cy) * (u - cx) + (cx - bx) * (v - cy)) / det;
      const l2 = ((cy - ay) * (u - cx) + (ax - cx) * (v - cy)) / det;
      const l3 = 1 - l1 - l2;
      if (l1 < -1e-7 || l2 < -1e-7 || l3 < -1e-7) continue;
      const depth = (l1 * t[axis] + l2 * t[3 + axis] + l3 * t[6 + axis]) * sign;
      if (depth > bestDepth) {
        bestDepth = depth;
        const e1 = [t[3] - t[0], t[4] - t[1], t[5] - t[2]], e2 = [t[6] - t[0], t[7] - t[1], t[8] - t[2]];
        let n = [e1[1] * e2[2] - e1[2] * e2[1], e1[2] * e2[0] - e1[0] * e2[2], e1[0] * e2[1] - e1[1] * e2[0]];
        const ln = Math.hypot(...n) || 1; n = n.map(c => c / ln);
        if (n[axis] * sign < 0) n = n.map(c => -c);
        const p = [0, 0, 0]; p[ua] = u; p[va] = v; p[axis] = depth * sign;
        best = { p, n };
      }
    }
    return best;
  };
}
const FRONT = projector(0, 1), REAR = projector(0, -1), TOP = projector(1, 1), RIGHT = projector(2, 1), LEFT = projector(2, -1);
const lift = (hit, off) => [hit.p[0] + hit.n[0] * off, hit.p[1] + hit.n[1] * off, hit.p[2] + hit.n[2] * off];

// --- Polígonos 2D ---
function inPoly(poly, u, v) {
  let inside = false;
  for (let i = 0, j = poly.length - 1; i < poly.length; j = i++) {
    const [xi, yi] = poly[i], [xj, yj] = poly[j];
    if ((yi > v) !== (yj > v) && u < ((xj - xi) * (v - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}
function nearestOnPolys(polys, u, v) {
  let best = [u, v], bd = Infinity;
  for (const poly of polys) for (let i = 0; i < poly.length; i++) {
    const [ax, ay] = poly[i], [bx, by] = poly[(i + 1) % poly.length];
    const dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy || 1;
    const t = clamp(((u - ax) * dx + (v - ay) * dy) / l2, 0, 1);
    const px = ax + dx * t, py = ay + dy * t, d = (px - u) ** 2 + (py - v) ** 2;
    if (d < bd) { bd = d; best = [px, py]; }
  }
  return best;
}
const mirrorU = poly => poly.map(([u, v]) => [-u, v]).reverse();
const circle = (cu, cv, r, n = 48) => Array.from({ length: n }, (_, k) => [cu + Math.cos(k / n * 2 * Math.PI) * r, cv + Math.sin(k / n * 2 * Math.PI) * r]);
function offsetPoly(poly, d) {
  let area = 0;
  for (let i = 0; i < poly.length; i++) { const [a, b] = poly[i], [c, e] = poly[(i + 1) % poly.length]; area += a * e - c * b; }
  const s = area > 0 ? 1 : -1;
  return poly.map((p, i) => {
    const prev = poly[(i - 1 + poly.length) % poly.length], next = poly[(i + 1) % poly.length];
    const n1 = [(p[1] - prev[1]) * s, -(p[0] - prev[0]) * s], n2 = [(next[1] - p[1]) * s, -(next[0] - p[0]) * s];
    const l1 = Math.hypot(...n1) || 1, l2 = Math.hypot(...n2) || 1;
    const nx = n1[0] / l1 + n2[0] / l2, ny = n1[1] / l1 + n2[1] / l2, ln = Math.hypot(nx, ny) || 1;
    return [p[0] + nx / ln * d, p[1] + ny / ln * d];
  });
}
function densify(pts, step) {
  const out = [];
  for (let i = 0; i < pts.length - 1; i++) {
    const a = pts[i], b = pts[i + 1], n = Math.max(1, Math.ceil(Math.hypot(b[0] - a[0], b[1] - a[1]) / step));
    for (let k = 0; k < n; k++) out.push([lerp(a[0], b[0], k / n), lerp(a[1], b[1], k / n)]);
  }
  out.push(pts[pts.length - 1]);
  return out;
}

// Calcomanía de área: rejilla recortada por el polígono, con los bordes ajustados al contorno.
function decal(mesh, proj, outer, { holes = [], step = 0.008, off = 0.003 } = {}) {
  const all = [outer, ...holes];
  const inside = (u, v) => inPoly(outer, u, v) && !holes.some(h => inPoly(h, u, v));
  let u0 = Infinity, u1 = -Infinity, v0 = Infinity, v1 = -Infinity;
  for (const [u, v] of outer) { u0 = Math.min(u0, u); u1 = Math.max(u1, u); v0 = Math.min(v0, v); v1 = Math.max(v1, v); }
  u0 -= step; v0 -= step;
  const nu = Math.ceil((u1 - u0) / step) + 2, nv = Math.ceil((v1 - v0) / step) + 2;
  const vid = new Map();
  const vertex = (i, j) => {
    const key = i * 100000 + j;
    if (vid.has(key)) return vid.get(key);
    let u = u0 + i * step, v = v0 + j * step;
    if (!inside(u, v)) [u, v] = nearestOnPolys(all, u, v);
    const hit = proj(u, v);
    const id = hit ? mesh.v(...lift(hit, off)) : -1;
    vid.set(key, id);
    return id;
  };
  for (let i = 0; i < nu - 1; i++) for (let j = 0; j < nv - 1; j++) {
    const cu = u0 + (i + 0.5) * step, cv = v0 + (j + 0.5) * step;
    if (!inside(cu, cv)) {
      const inCorners = [[i, j], [i + 1, j], [i + 1, j + 1], [i, j + 1]].filter(([a, b]) => inside(u0 + a * step, v0 + b * step)).length;
      if (inCorners < 2) continue;
    }
    const a = vertex(i, j), b = vertex(i + 1, j), c = vertex(i + 1, j + 1), d = vertex(i, j + 1);
    if (a < 0 || b < 0 || c < 0 || d < 0) continue;
    mesh.quad(a, b, c, d);
  }
}
// Cinta fina que sigue una polilínea (juntas, barras cromadas, LEDs).
function ribbon(mesh, proj, pts, w, off = 0.004, step = 0.01) {
  const path = densify(pts, step);
  let prev = null;
  for (let i = 0; i < path.length; i++) {
    const a = path[Math.max(0, i - 1)], b = path[Math.min(path.length - 1, i + 1)];
    let dx = b[0] - a[0], dy = b[1] - a[1]; const l = Math.hypot(dx, dy) || 1; dx /= l; dy /= l;
    const h1 = proj(path[i][0] - dy * w / 2, path[i][1] + dx * w / 2), h2 = proj(path[i][0] + dy * w / 2, path[i][1] - dx * w / 2);
    if (!h1 || !h2) { prev = null; continue; }
    const cur = [mesh.v(...lift(h1, off)), mesh.v(...lift(h2, off))];
    if (prev) mesh.quad(prev[0], prev[1], cur[1], cur[0]);
    prev = cur;
  }
}

const meshes = [body, greenhouse];
const mk = (name, mat) => { const m = new Mesh(name, mat); meshes.push(m); return m; };

// =====================================================================================
// Cristales
// =====================================================================================
const glass = mk('cristales', M.glass);
const pillarBlack = mk('pilares_negros', M.black);
const dloChrome = mk('moldura_ventanillas', M.chrome);

// Parabrisas y luneta, proyectados desde arriba: (u,v) = (x, z).
decal(glass, TOP, [[0.855, -0.70], [0.855, 0.70], [0.42, 0.665], [0.02, 0.585], [-0.03, 0.56], [-0.03, -0.56], [0.02, -0.585], [0.42, -0.665]], { step: 0.012, off: 0.003 });
decal(glass, TOP, [[-0.97, -0.555], [-0.97, 0.555], [-1.2, 0.62], [-1.52, 0.66], [-1.52, -0.66], [-1.2, -0.62]], { step: 0.012, off: 0.003 });

// Ventanillas laterales (DLO del B8), (u,v) = (x, y).
const dlo = [];
for (let x = 0.70; x >= -1.40; x -= 0.05) dlo.push([x, beltAt(x) + 0.03]);                        // borde inferior
dlo.push([-1.47, beltAt(-1.47) + 0.035], [-1.40, 1.10], [-1.30, 1.17], [-1.17, 1.245], [-1.05, 1.30]); // curva del pilar C
for (let x = -1.0; x <= -0.12; x += 0.05) dlo.push([x, roofAt(x) - 0.072]);                        // bajo el techo
dlo.push([-0.08, roofAt(-0.08) - 0.08], [0.2, 1.305], [0.5, 1.15], [0.74, beltAt(0.74) + 0.045]);  // pilar A
const bPillar = [[-0.275, beltAt(-0.275) + 0.02], [-0.37, beltAt(-0.37) + 0.02], [-0.42, roofAt(-0.42) - 0.06], [-0.33, roofAt(-0.33) - 0.06]];
const quarterBar = [[-1.10, beltAt(-1.10) + 0.02], [-1.125, beltAt(-1.125) + 0.02], [-1.02, 1.32], [-0.995, 1.32]];
for (const proj of [RIGHT, LEFT]) {
  decal(glass, proj, dlo, { holes: [bPillar, quarterBar], step: 0.01, off: 0.003 });
  decal(pillarBlack, proj, bPillar, { step: 0.006, off: 0.0035 });
  decal(dloChrome, proj, quarterBar, { step: 0.004, off: 0.0035 });
  decal(dloChrome, proj, offsetPoly(dlo, 0.016), { holes: [dlo], step: 0.006, off: 0.004 });
}

// =====================================================================================
// Frontal: faros, parrilla de 4 barras, emblema, paragolpes
// =====================================================================================
const headlight = mk('faros', M.headlight);
const drl = mk('led_diurnos', M.drl);
const grille = mk('parrilla', M.black);
const chrome = mk('cromados', M.chrome);
const matte = mk('plasticos', M.matte);
const gaps = mk('juntas', M.gap);
const amber = mk('intermitentes', M.amber);

// Faro derecho visto de frente, (u,v) = (z, y); el izquierdo es su espejo.
// Faro del B8: anguloso, con la punta interior bajando hacia la parrilla y el extremo exterior
// envolviendo la esquina redondeada.
const hlR = [[0.39, 0.705], [0.47, 0.672], [0.66, 0.676], [0.79, 0.695], [0.84, 0.725], [0.84, 0.77], [0.74, 0.79], [0.5, 0.79], [0.4, 0.775]];
for (const poly of [hlR, mirrorU(hlR)]) decal(headlight, FRONT, poly, { step: 0.005, off: 0.004 });
for (const s of [1, -1]) {
  // LED diurno en forma de ceja a lo largo del borde inferior.
  ribbon(drl, FRONT, [[0.42 * s, 0.7], [0.48 * s, 0.68], [0.66 * s, 0.684], [0.8 * s, 0.704]], 0.0065, 0.006, 0.005);
  // Dos módulos del faro (lentes) y reflector cromado.
  decal(chrome, FRONT, circle(0.56 * s, 0.735, 0.028, 28), { step: 0.004, off: 0.006 });
  decal(chrome, FRONT, circle(0.71 * s, 0.738, 0.03, 28), { step: 0.004, off: 0.006 });
  ribbon(chrome, FRONT, [[0.45 * s, 0.775], [0.78 * s, 0.778]], 0.004, 0.006, 0.006);
  const ind = [[0.43, 0.712], [0.47, 0.696], [0.52, 0.697], [0.5, 0.71]].map(([u, v]) => [u * s, v]);
  decal(amber, FRONT, s > 0 ? ind : ind.reverse(), { step: 0.003, off: 0.006 });
}
// Parrilla negra entre faros y 4 barras cromadas: las dos de arriba entran en los faros
// y la inferior sigue por debajo de ellos.
decal(grille, FRONT, [[-0.40, 0.632], [0.40, 0.632], [0.405, 0.785], [-0.405, 0.785]], { step: 0.008, off: 0.003 });
ribbon(chrome, FRONT, [[-0.47, 0.71], [-0.39, 0.738], [0.39, 0.738], [0.47, 0.71]], 0.0085, 0.0065, 0.008);
ribbon(chrome, FRONT, [[-0.44, 0.69], [-0.39, 0.708], [0.39, 0.708], [0.44, 0.69]], 0.0085, 0.0065, 0.008);
ribbon(chrome, FRONT, [[-0.39, 0.678], [0.39, 0.678]], 0.0085, 0.006, 0.01);
ribbon(chrome, FRONT, [[-0.80, 0.665], [-0.40, 0.648], [0.40, 0.648], [0.80, 0.665]], 0.009, 0.006, 0.01);
// Emblema VW.
const RB = 0.062, CY = 0.7;
decal(grille, FRONT, circle(0, CY, 0.066), { step: 0.004, off: 0.007 });
ribbon(chrome, FRONT, [...circle(0, CY, RB, 64), [RB, CY]], 0.008, 0.009, 0.004);
ribbon(chrome, FRONT, [[-0.55 * RB, CY + 0.8 * RB], [0, CY - 0.05 * RB], [0.55 * RB, CY + 0.8 * RB]], 0.0065, 0.009, 0.004);
ribbon(chrome, FRONT, [[-0.82 * RB, CY + 0.38 * RB], [-0.42 * RB, CY - 0.8 * RB], [0, CY + 0.12 * RB], [0.42 * RB, CY - 0.8 * RB], [0.82 * RB, CY + 0.38 * RB]], 0.0065, 0.009, 0.004);
// Junta del capó.
ribbon(gaps, FRONT, [[-0.83, 0.805], [-0.4, 0.79], [0.4, 0.79], [0.83, 0.805]], 0.004, 0.002, 0.01);
// Paragolpes: toma inferior, rejillas laterales con cromado y labio.
decal(matte, FRONT, [[-0.52, 0.225], [0.52, 0.225], [0.57, 0.335], [-0.57, 0.335]], { step: 0.008, off: 0.003 });
for (const s of [1, -1]) {
  const vent = [[0.6, 0.255], [0.77, 0.275], [0.75, 0.34], [0.61, 0.335]].map(([u, v]) => [u * s, v]);
  decal(matte, FRONT, s > 0 ? vent : vent.reverse(), { step: 0.006, off: 0.003 });
  ribbon(chrome, FRONT, [[0.6 * s, 0.345], [0.76 * s, 0.35]], 0.007, 0.005, 0.006);
}
decal(matte, FRONT, [[-0.8, 0.185], [0.8, 0.185], [0.8, 0.215], [-0.8, 0.215]], { step: 0.01, off: 0.002 });

// =====================================================================================
// Trasera: pilotos horizontales partidos, portón, emblema, difusor
// =====================================================================================
const tail = mk('pilotos', M.taillight);
const tailDark = mk('pilotos_ahumados', M.taillightDark);
const tailLed = mk('leds_pilotos', M.tailLed);
// Piloto en "L" tumbada: alto en la esquina, afilado hacia el portón.
const tlR = [[0.3, 0.955], [0.42, 0.93], [0.6, 0.9], [0.8, 0.89], [0.87, 0.915], [0.875, 0.99], [0.62, 1.0], [0.42, 0.995], [0.3, 0.98]];
for (const poly of [tlR, mirrorU(tlR)]) decal(tail, REAR, poly, { step: 0.005, off: 0.004 });
for (const s of [1, -1]) {
  const dark = [[0.6, 0.915], [0.8, 0.908], [0.86, 0.927], [0.86, 0.945], [0.6, 0.935]].map(([u, v]) => [u * s, v]);
  decal(tailDark, REAR, s > 0 ? dark : dark.reverse(), { step: 0.004, off: 0.0055 });
  // Firma LED: línea superior y la "L" de la esquina.
  ribbon(tailLed, REAR, [[0.33 * s, 0.97], [0.6 * s, 0.98], [0.82 * s, 0.975], [0.84 * s, 0.95]], 0.006, 0.006, 0.005);
}
// Juntas del portón del maletero.
for (const s of [1, -1]) ribbon(gaps, REAR, [[0.295 * s, 0.70], [0.295 * s, 1.03]], 0.004, 0.002, 0.01);
ribbon(gaps, REAR, [[-0.295, 0.70], [0.295, 0.70]], 0.004, 0.002, 0.01);
for (const s of [1, -1]) ribbon(gaps, TOP, [[-2.37, 0.62 * s], [-1.62, 0.66 * s]], 0.004, 0.002, 0.01);
ribbon(gaps, TOP, [[-1.62, -0.66], [-1.62, 0.66]], 0.004, 0.002, 0.01);
// Emblema trasero.
decal(grille, REAR, circle(0, 0.935, 0.05), { step: 0.004, off: 0.006 });
ribbon(chrome, REAR, [...circle(0, 0.935, 0.047, 56), [0.047, 0.935]], 0.0065, 0.008, 0.004);
// Difusor y cromado inferior.
decal(matte, REAR, [[-0.72, 0.27], [0.72, 0.27], [0.74, 0.35], [-0.74, 0.35]], { step: 0.008, off: 0.003 });
ribbon(chrome, REAR, [[-0.6, 0.36], [0.6, 0.36]], 0.008, 0.005, 0.01);

// =====================================================================================
// Laterales: juntas de puertas, manetas, tapa del depósito, faldón
// =====================================================================================
const doorLines = [
  [[1.02, 0.22], [1.035, 0.5], [0.97, 0.72], [0.86, 0.9], [0.8, beltAt(0.8) - 0.005]],
  [[-0.30, 0.215], [-0.315, 0.6], [-0.33, beltAt(-0.33) - 0.005]],
  [[-0.92, 0.215], [-0.925, 0.5], [-1.0, 0.68], [-1.18, 0.77], [-1.33, 0.86], [-1.43, beltAt(-1.43) - 0.005]],
  [[1.02, 0.225], [-0.92, 0.22]],
];
const handles = [[-0.06, -0.24], [-0.72, -0.9]];
for (const proj of [RIGHT, LEFT]) {
  for (const line of doorLines) ribbon(gaps, proj, line, 0.004, 0.002, 0.008);
  for (const [x0, x1] of handles) {
    const y = creaseAt((x0 + x1) / 2) + 0.03;
    const hp = [[x0, y - 0.013], [x1, y - 0.013], [x1 - 0.01, y + 0.013], [x0 + 0.01, y + 0.013]];
    ribbon(gaps, proj, [...hp, hp[0]], 0.0035, 0.003, 0.006);
    ribbon(gaps, proj, [[x0 + 0.01, y - 0.02], [x1 - 0.01, y - 0.02]], 0.006, 0.0025, 0.006);
  }
  decal(matte, proj, [[1.0, 0.18], [-0.9, 0.18], [-0.9, 0.205], [1.0, 0.205]], { step: 0.01, off: 0.002 });
}
// Tapa del depósito (lado derecho, detrás de la rueda trasera).
const FUEL = [-1.70, 0.905];
ribbon(gaps, RIGHT, [[-1.63, 0.86], [-1.77, 0.86], [-1.79, 0.95], [-1.65, 0.95], [-1.63, 0.86]], 0.0035, 0.003, 0.006);

// =====================================================================================
// Matrículas (520 × 110 mm) con "1829 JHP"
// =====================================================================================
const plates = mk('matriculas', M.plate);
const plateBlue = mk('matriculas_banda', M.plateBlue);
const plateInk = mk('matriculas_texto', M.plateInk);
const FONT = {
  '1': [[[1, 5], [2.2, 6], [2.2, 0]], [[1, 0], [3.4, 0]]],
  '8': [[[0.6, 3], [0.2, 3.5], [0.2, 5.4], [0.8, 6], [3.2, 6], [3.8, 5.4], [3.8, 3.5], [3.4, 3], [0.6, 3], [0, 2.4], [0, 0.6], [0.6, 0], [3.4, 0], [4, 0.6], [4, 2.4], [3.4, 3]]],
  '2': [[[0, 5], [0.8, 6], [3.2, 6], [4, 5.2], [4, 4.2], [0, 0.6], [0, 0], [4, 0]]],
  '9': [[[4, 3.4], [0.8, 3], [0, 3.6], [0, 5.3], [0.8, 6], [3.2, 6], [4, 5.3], [4, 0.8], [3.2, 0], [0.8, 0], [0, 0.6]]],
  'J': [[[1, 6], [4, 6]], [[3, 6], [3, 0.9], [2.2, 0], [0.8, 0], [0, 0.8]]],
  'H': [[[0, 0], [0, 6]], [[4, 0], [4, 6]], [[0, 3], [4, 3]]],
  'P': [[[0, 0], [0, 6], [3.2, 6], [4, 5.2], [4, 3.8], [3.2, 3], [0, 3]]],
  'E': [[[4, 6], [0, 6], [0, 0], [4, 0]], [[0, 3], [3, 3]]],
};
// Matrícula plana. `facing` = +1 delantera (mira a +X), -1 trasera.
function plate(cx, cy, facing) {
  const W2 = 0.26, H2 = 0.055;
  plates.box(cx - facing * 0.004, cy, 0, 0.008, H2 * 2, W2 * 2);
  const zOf = u => -facing * u;   // la derecha de quien la lee es -Z delante y +Z detrás
  const at = (u, v, dx) => [cx + facing * dx, v, zOf(u)];
  const q = (m, P, dx) => m.quad(...P.map(([u, v]) => m.v(...at(u, v, dx))));
  q(plateBlue, [[-W2 + 0.005, cy - H2 + 0.005], [-W2 + 0.045, cy - H2 + 0.005], [-W2 + 0.045, cy + H2 - 0.005], [-W2 + 0.005, cy + H2 - 0.005]], 0.0005);
  const strokes = (m, ch, u0, v0, s, w, dx) => {
    for (const line of FONT[ch]) for (let i = 0; i < line.length - 1; i++) {
      const pa = [u0 + line[i][0] * s, v0 + line[i][1] * s], pb = [u0 + line[i + 1][0] * s, v0 + line[i + 1][1] * s];
      let du = pb[0] - pa[0], dv = pb[1] - pa[1]; const l = Math.hypot(du, dv) || 1; du /= l; dv /= l;
      const nx = -dv * w / 2, ny = du * w / 2, ex = du * w / 2, ey = dv * w / 2;
      q(m, [[pa[0] + nx - ex, pa[1] + ny - ey], [pb[0] + nx + ex, pb[1] + ny + ey], [pb[0] - nx + ex, pb[1] - ny + ey], [pa[0] - nx - ex, pa[1] - ny - ey]], dx);
    }
  };
  strokes(plates, 'E', -W2 + 0.016, cy - 0.035, 0.0045, 0.004, 0.001);
  let u = -W2 + 0.075;
  for (const ch of '1829 JHP') { if (ch !== ' ') strokes(plateInk, ch, u, cy - 0.0385, 0.0128, 0.0085, 0.001); u += ch === ' ' ? 0.035 : 0.0614; }
}
{
  const f = FRONT(0, 0.43), r = REAR(0, 0.80);
  plate(f.p[0] + 0.012, 0.43, 1);
  plate(r.p[0] - 0.012, 0.80, -1);
}

// =====================================================================================
// Retrovisores, antena, pasos de rueda y bajos
// =====================================================================================
const mirrors = mk('retrovisores', M.paint);
const mirrorBase = mk('retrovisores_base', M.black);
for (const s of [1, -1]) {
  const rings = [];
  for (let k = 0; k <= 12; k++) {
    const t = k / 12, z = s * lerp(0.86, 1.06, t);
    const len = lerp(0.17, 0.245, Math.sin(t * Math.PI * 0.5)), hgt = lerp(0.09, 0.125, Math.min(1, t * 1.6)) * (1 - 0.35 * t ** 6);
    const cx = 0.69 - t * 0.02, cy = 1.06 + t * 0.012;
    const ring = [];
    for (let a = 0; a < 20; a++) {
      const ang = a / 20 * Math.PI * 2, c = Math.cos(ang), sn = Math.sin(ang);
      const front = c > 0 ? 1 : 0.55;
      ring.push([cx + Math.sign(c) * Math.pow(Math.abs(c), 0.55) * len / 2 * front, cy + Math.sign(sn) * Math.pow(Math.abs(sn), 0.7) * hgt / 2, z]);
    }
    rings.push(ring);
  }
  mirrors.strip(rings, true);
  mirrors.cap(rings[12]);
  mirrorBase.box(0.70, 0.995, s * 0.86, 0.14, 0.04, 0.06);
  amber.box(0.765, 1.03, s * 1.0, 0.01, 0.012, 0.09);
}
const antenna = mk('antena', M.black);
{
  const x0 = -1.02, y0 = roofAt(-1.02), rows = [];
  for (const z of [-0.02, 0.02]) rows.push([[x0 + 0.07, y0 - 0.005, z], [x0 - 0.06, y0 - 0.005, z], [x0 - 0.05, y0 + 0.045, z * 0.6], [x0 + 0.02, y0 + 0.01, z * 0.8]]);
  antenna.strip(rows, true); antenna.cap(rows[0]); antenna.cap(rows[1]);
}
const liners = mk('pasos_rueda', M.matte);
for (const ax of [FRONT_AXLE, REAR_AXLE]) {
  const rows = [];
  for (const z of [-0.93, 0.93]) {
    const row = [];
    for (let k = 0; k <= 36; k++) { const a = Math.PI * (k / 36); row.push([ax + Math.cos(a) * (ARCH_R - 0.004), TIRE_R + Math.sin(a) * (ARCH_R - 0.004), z]); }
    rows.push(row);
  }
  liners.strip(rows);
}
const under = mk('bajos', M.matte);
under.box(0, 0.172, 0, 4.2, 0.004, 1.6);

// =====================================================================================
// Ruedas: neumático 215/60 R16 y llanta de 10 radios (5 dobles)
// =====================================================================================
function revolve(mesh, profile, x, side, seg = 64) {
  // profile: [[zLocal, r]], zLocal hacia fuera del coche.
  const rows = profile.map(([zl, r]) => Array.from({ length: seg }, (_, k) => {
    const a = (k / seg) * Math.PI * 2;
    return [x + Math.cos(a) * r, TIRE_R + Math.sin(a) * r, side * (TRACK_HALF + zl)];
  }));
  mesh.strip(rows, true);
}
function wheel(name, x, side) {
  const tire = new Mesh(name + '_neumatico', M.tire);
  const rim = new Mesh(name + '_llanta', M.rim);
  const rimDark = new Mesh(name + '_llanta_interior', M.rimDark);
  const brake = new Mesh(name + '_freno', M.brake);
  const cal = new Mesh(name + '_pinza', M.black);
  revolve(tire, [
    [-TIRE_HW + 0.012, RIM_R + 0.004], [-TIRE_HW, 0.255], [-TIRE_HW + 0.004, 0.305], [-TIRE_HW + 0.018, 0.326], [-0.07, TIRE_R],
    [0.07, TIRE_R], [TIRE_HW - 0.018, 0.326], [TIRE_HW - 0.004, 0.305], [TIRE_HW, 0.255], [TIRE_HW - 0.01, 0.222], [TIRE_HW - 0.018, RIM_R + 0.004],
  ], x, side, 72);
  revolve(rim, [[TIRE_HW - 0.016, RIM_R + 0.002], [TIRE_HW - 0.008, RIM_R - 0.004], [TIRE_HW - 0.012, RIM_R - 0.014], [TIRE_HW - 0.03, RIM_R - 0.018]], x, side, 72);
  revolve(rimDark, [[TIRE_HW - 0.03, RIM_R - 0.018], [-0.08, RIM_R - 0.018]], x, side, 48);
  revolve(rim, [[0.05, 0.075], [0.068, 0.07], [0.075, 0.055], [0.078, 0.032]], x, side, 40);
  revolve(rimDark, [[0.078, 0.032], [0.081, 0.001]], x, side, 32);
  revolve(rim, [[0.0825, 0.027], [0.0825, 0.021]], x, side, 32);
  // 10 radios en 5 pares, cóncavos (más hundidos hacia el centro).
  for (let p = 0; p < 5; p++) for (const off of [-0.105, 0.105]) {
    const a = p / 5 * Math.PI * 2 + off + Math.PI / 2;
    const ca = Math.cos(a), sa = Math.sin(a), na = [-sa, ca];
    const rows = [];
    for (const [r, w, zl] of [[0.07, 0.017, 0.066], [0.12, 0.02, 0.075], [0.165, 0.024, 0.083], [RIM_R - 0.016, 0.028, 0.088]]) {
      const cxp = ca * r, cyp = sa * r;
      rows.push([
        [cxp + na[0] * w / 2, cyp + na[1] * w / 2, zl - 0.02],
        [cxp + na[0] * w / 2, cyp + na[1] * w / 2, zl - 0.003],
        [cxp + na[0] * w * 0.3, cyp + na[1] * w * 0.3, zl],
        [cxp - na[0] * w * 0.3, cyp - na[1] * w * 0.3, zl],
        [cxp - na[0] * w / 2, cyp - na[1] * w / 2, zl - 0.003],
        [cxp - na[0] * w / 2, cyp - na[1] * w / 2, zl - 0.02],
      ].map(([px, py, z]) => [x + px, TIRE_R + py, side * (TRACK_HALF + z)]));
    }
    rim.strip(rows);
  }
  for (let k = 0; k < 5; k++) {
    const a = k / 5 * Math.PI * 2 + Math.PI / 2 + Math.PI / 5;
    rimDark.box(x + Math.cos(a) * 0.05, TIRE_R + Math.sin(a) * 0.05, side * (TRACK_HALF + 0.07), 0.012, 0.012, 0.012);
  }
  revolve(brake, [[-0.03, 0.08], [-0.03, 0.15], [-0.005, 0.15], [-0.005, 0.08]], x, side, 48);
  cal.box(x - Math.sign(x) * 0.1, TIRE_R + 0.09, side * (TRACK_HALF + 0.005), 0.09, 0.07, 0.05);
  return [tire, rim, rimDark, brake, cal];
}
const WHEELS = { FL: [FRONT_AXLE, -1], FR: [FRONT_AXLE, 1], RL: [REAR_AXLE, -1], RR: [REAR_AXLE, 1] };
const wheelMeshes = {};
for (const [k, [x, side]] of Object.entries(WHEELS)) wheelMeshes[k] = wheel('rueda_' + k, x, side);

// =====================================================================================
// Escritura glTF binario
// =====================================================================================
function writeGlb(file, groups) {
  const materials = [];
  const matIndex = m => { let i = materials.indexOf(m); if (i < 0) { materials.push(m); i = materials.length - 1; } return i; };
  const parts = []; let byteOffset = 0;
  const bufferViews = [], accessors = [], gltfMeshes = [], nodes = [];
  const push = (typed, target) => {
    const bytes = Buffer.from(typed.buffer, typed.byteOffset, typed.byteLength), pad = (4 - (bytes.length % 4)) % 4;
    bufferViews.push({ buffer: 0, byteOffset, byteLength: bytes.length, target });
    parts.push(bytes, Buffer.alloc(pad)); byteOffset += bytes.length + pad;
    return bufferViews.length - 1;
  };
  const addMesh = mesh => {
    if (mesh.idx.length === 0) return -1;
    const pos = new Float32Array(mesh.pos), nor = mesh.normals();
    const idx = pos.length / 3 > 65535 ? new Uint32Array(mesh.idx) : new Uint16Array(mesh.idx);
    const min = [Infinity, Infinity, Infinity], max = [-Infinity, -Infinity, -Infinity];
    for (let i = 0; i < pos.length; i += 3) for (let a = 0; a < 3; a++) { min[a] = Math.min(min[a], pos[i + a]); max[a] = Math.max(max[a], pos[i + a]); }
    const pv = push(pos, 34962), nv = push(nor, 34962), iv = push(idx, 34963);
    accessors.push({ bufferView: pv, componentType: 5126, count: pos.length / 3, type: 'VEC3', min, max });
    accessors.push({ bufferView: nv, componentType: 5126, count: nor.length / 3, type: 'VEC3' });
    accessors.push({ bufferView: iv, componentType: idx instanceof Uint32Array ? 5125 : 5123, count: idx.length, type: 'SCALAR' });
    const a = accessors.length;
    gltfMeshes.push({ name: mesh.name, primitives: [{ attributes: { POSITION: a - 3, NORMAL: a - 2 }, indices: a - 1, material: matIndex(mesh.material) }] });
    return gltfMeshes.length - 1;
  };
  const addGroup = g => {
    const kids = [];
    for (const m of g.meshes) { const mi = addMesh(m); if (mi >= 0) { nodes.push({ name: m.name, mesh: mi }); kids.push(nodes.length - 1); } }
    for (const c of g.children || []) kids.push(addGroup(c));
    nodes.push({ name: g.name, children: kids });
    return nodes.length - 1;
  };
  const roots = groups.map(addGroup);
  const usesClearcoat = materials.some(m => m.clearcoat);
  const gltf = {
    asset: { version: '2.0', generator: 'Mi Passat · tools/passat-model/generate.mjs' },
    ...(usesClearcoat ? { extensionsUsed: ['KHR_materials_clearcoat'] } : {}),
    scene: 0, scenes: [{ name: 'Passat', nodes: roots }], nodes, meshes: gltfMeshes,
    materials: materials.map(m => ({
      name: m.name,
      pbrMetallicRoughness: { baseColorFactor: m.baseColorFactor, metallicFactor: m.metallicFactor, roughnessFactor: m.roughnessFactor },
      ...(m.emissiveFactor ? { emissiveFactor: m.emissiveFactor } : {}),
      ...(m.clearcoat ? { extensions: { KHR_materials_clearcoat: { clearcoatFactor: m.clearcoat[0], clearcoatRoughnessFactor: m.clearcoat[1] } } } : {}),
      doubleSided: true,
    })),
    accessors, bufferViews, buffers: [{ byteLength: byteOffset }],
  };
  const bin = Buffer.concat(parts);
  let json = Buffer.from(JSON.stringify(gltf), 'utf8');
  json = Buffer.concat([json, Buffer.alloc((4 - (json.length % 4)) % 4, 0x20)]);
  const header = Buffer.alloc(12);
  header.writeUInt32LE(0x46546c67, 0); header.writeUInt32LE(2, 4); header.writeUInt32LE(12 + 8 + json.length + 8 + bin.length, 8);
  const chunk = (len, type) => { const b = Buffer.alloc(8); b.writeUInt32LE(len, 0); b.writeUInt32LE(type, 4); return b; };
  const glb = Buffer.concat([header, chunk(json.length, 0x4e4f534a), json, chunk(bin.length, 0x004e4942), bin]);
  writeFileSync(resolve(outDir, file), glb);
  return glb.length;
}

const carSize = writeGlb('passat_b8.glb', [{
  name: 'Passat_B8_2015', meshes,
  children: Object.entries(wheelMeshes).map(([k, parts]) => ({ name: 'rueda_' + k, meshes: parts })),
}]);

// =====================================================================================
// Suelo del HUD: rejilla luminosa que se apaga hacia fuera y anillo bajo el coche
// =====================================================================================
const gridMeshes = [0.8, 0.4, 0.15].map((e, i) => new Mesh('rejilla_' + i, { name: 'rejilla_' + i, baseColorFactor: [0.05, 0.3, 0.45, 1], metallicFactor: 0, roughnessFactor: 1, emissiveFactor: [0.04 * e, 0.2 * e, 0.32 * e] }));
{
  const STEP = 0.5, HALF = 6, LW = 0.012;
  for (let i = -HALF / STEP; i <= HALF / STEP; i++) {
    const t = i * STEP;
    for (let j = -HALF / STEP; j < HALF / STEP; j++) {
      const a = j * STEP, b = a + STEP;
      for (const [x0, z0, x1, z1] of [[t, a, t, b], [a, t, b, t]]) {
        const d = Math.hypot((x0 + x1) / 2, (z0 + z1) / 2), level = d < 3.2 ? 0 : d < 4.6 ? 1 : d < 6 ? 2 : -1;
        if (level < 0) continue;
        const m = gridMeshes[level], dx = x1 - x0, dz = z1 - z0, l = Math.hypot(dx, dz), nx = -dz / l * LW, nz = dx / l * LW;
        m.quad(m.v(x0 + nx, 0.001, z0 + nz), m.v(x1 + nx, 0.001, z1 + nz), m.v(x1 - nx, 0.001, z1 - nz), m.v(x0 - nx, 0.001, z0 - nz));
      }
    }
  }
}
const ringMesh = new Mesh('anillo', { name: 'anillo', baseColorFactor: [0.05, 0.25, 0.35, 1], metallicFactor: 0, roughnessFactor: 1, emissiveFactor: [0.08, 0.35, 0.5] });
{
  const seg = 120, rx = 3.0, rz = 1.45, w = 0.018, o = [], n = [];
  for (let k = 0; k < seg; k++) { const a = k / seg * Math.PI * 2; o.push(ringMesh.v(Math.cos(a) * (rx + w), 0.002, Math.sin(a) * (rz + w))); n.push(ringMesh.v(Math.cos(a) * (rx - w), 0.002, Math.sin(a) * (rz - w))); }
  for (let k = 0; k < seg; k++) ringMesh.quad(o[k], o[(k + 1) % seg], n[(k + 1) % seg], n[k]);
}
const floorSize = writeGlb('hud_floor.glb', [{ name: 'Suelo_HUD', meshes: [...gridMeshes, ringMesh] }]);

// =====================================================================================
// Líneas del HUD (wireframe) y puntos interactivos
// =====================================================================================
const r3 = v => Math.round(v * 1000) / 1000;
const lines = [];
for (const side of [-1, 1]) {
  const crease = [], belt = [], sill = [], rail = [];
  for (let i = 0; i <= 60; i++) {
    const x = lerp(-HALF_L + 0.03, HALF_L - 0.03, i / 60), w = widthAt(x) * side;
    crease.push([x, creaseAt(x), w * 0.995]);
    belt.push([x, topAt(x), w * 0.86]);
    sill.push([x, bottomAt(x) + 0.03, w * 0.97]);
  }
  for (let i = 0; i <= 30; i++) { const x = lerp(GH_REAR, GH_FRONT, i / 30); rail.push([x, roofAt(x) - 0.03, side * Math.min(RAIL_HALF, ghBeltHalf(x)) * 0.95]); }
  lines.push(crease, belt, sill, rail);
  const proj = side > 0 ? RIGHT : LEFT;
  lines.push(densify([...dlo, dlo[0]], 0.08).map(([x, y]) => proj(x, y)).filter(Boolean).map(h => lift(h, 0.01)));
}
for (let i = 0; i <= 12; i++) {
  const x = lerp(-HALF_L + 0.12, HALF_L - 0.12, i / 12);
  const s = bodySection(x), ring = s.lower.concat([...s.upper].reverse());
  ring.push(ring[0]); lines.push(ring);
}
for (const [x, side] of Object.values(WHEELS)) {
  for (const r of [TIRE_R, RIM_R]) {
    const c = [];
    for (let k = 0; k <= 32; k++) { const a = k / 32 * Math.PI * 2; c.push([x + Math.cos(a) * r, TIRE_R + Math.sin(a) * r, side * (TRACK_HALF + TIRE_HW)]); }
    lines.push(c);
  }
}
const hood = TOP(1.75, 0), fuelHit = RIGHT(FUEL[0], FUEL[1]), plateRear = REAR(0, 0.80);
const hud = {
  bounds: { length: L, width: W, height: 1.456 },
  lines: lines.map(l => l.map(p => p.map(r3))),
  hotspots: {
    wheel_FL: [FRONT_AXLE, TIRE_R, -(TRACK_HALF + TIRE_HW)],
    wheel_FR: [FRONT_AXLE, TIRE_R, TRACK_HALF + TIRE_HW],
    wheel_RL: [REAR_AXLE, TIRE_R, -(TRACK_HALF + TIRE_HW)],
    wheel_RR: [REAR_AXLE, TIRE_R, TRACK_HALF + TIRE_HW],
    hood: lift(hood, 0.01).map(r3),
    fuel: lift(fuelHit, 0.01).map(r3),
    plate: [r3(plateRear.p[0] - 0.02), 0.8, 0],
  },
};
writeFileSync(resolve(outDir, 'passat_hud.json'), JSON.stringify(hud));
const tris = [...meshes, ...Object.values(wheelMeshes).flat()].reduce((a, m) => a + m.idx.length / 3, 0);
console.log(`Coche: ${(carSize / 1024).toFixed(0)} KB · ${tris.toLocaleString('es-ES')} triángulos · suelo: ${(floorSize / 1024).toFixed(0)} KB · HUD: ${lines.length} líneas`);
