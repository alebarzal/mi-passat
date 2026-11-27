// Generador del modelo 3D aproximado del VW Passat B8 berlina (2015), gris oscuro.
//
// Uso:   node tools/passat-model/generate.mjs
// Salida:
//   app/src/main/assets/models/passat_b8.glb   -> modelo que carga SceneView/Filament
//   app/src/main/assets/models/passat_hud.json -> líneas del wireframe del HUD y puntos interactivos
//
// No hay dependencias: escribe glTF 2.0 binario a mano. El modelo es una aproximación
// "low-poly" hecha por secciones (loft) con las cotas reales del Passat B8:
//   largo 4,767 m · ancho 1,832 m · alto 1,456 m · batalla 2,791 m · neumático 215/60 R16.
// Ejes: X hacia delante (morro en +X), Y hacia arriba (suelo en Y=0), Z hacia el lado derecho del coche.
//
// Para sustituirlo por un modelo exacto, consulta el README (sección "Cambiar el modelo 3D").

import { writeFileSync, mkdirSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const outDir = resolve(here, '../../app/src/main/assets/models');
mkdirSync(outDir, { recursive: true });

// ---------- cotas ----------
const L = 4.767, HALF_L = L / 2;
const W = 1.832, HALF_W = W / 2;
const WHEELBASE = 2.791;
const FRONT_AXLE = 1.40;                 // voladizo delantero ~0.98 m
const REAR_AXLE = FRONT_AXLE - WHEELBASE;
const TIRE_R = 0.33, TIRE_W = 0.215, RIM_R = 0.205;
const TRACK_HALF = 0.79;                 // vía ~1,58 m
const ARCH_R = 0.375;

const lerp = (a, b, t) => a + (b - a) * t;
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const smooth = t => t * t * (3 - 2 * t);
// Interpolación suave entre puntos de control [[x, y], ...] (x decreciente o creciente).
function curve(points, x) {
  const p = [...points].sort((a, b) => a[0] - b[0]);
  if (x <= p[0][0]) return p[0][1];
  for (let i = 0; i < p.length - 1; i++) {
    if (x <= p[i + 1][0]) {
      const t = (x - p[i][0]) / (p[i + 1][0] - p[i][0]);
      return lerp(p[i][1], p[i + 1][1], smooth(t));
    }
  }
  return p[p.length - 1][1];
}

// ---------- perfil de la carrocería inferior ----------
// Altura superior (capó, cintura, maletero) a lo largo del coche.
const topProfile = [
  [-HALF_L, 0.70], [-HALF_L + 0.06, 0.86], [-2.05, 0.99], [-1.60, 1.02],
  [-1.20, 0.99], [0.0, 0.98], [0.78, 0.97], [1.30, 0.90], [1.95, 0.80],
  [HALF_L - 0.10, 0.70], [HALF_L, 0.56],
];
// Medio ancho en planta (morro y cola redondeados).
const widthProfile = [
  [-HALF_L, 0.70], [-HALF_L + 0.12, 0.84], [-1.9, 0.905], [0, HALF_W - 0.004],
  [1.7, 0.90], [HALF_L - 0.14, 0.83], [HALF_L, 0.62],
];
// Altura inferior: libre al suelo + paso de rueda.
function bottomAt(x) {
  let y = curve([[-HALF_L, 0.36], [-2.1, 0.20], [-1.6, 0.16], [1.9, 0.16], [2.25, 0.24], [HALF_L, 0.30]], x);
  for (const ax of [FRONT_AXLE, REAR_AXLE]) {
    const d = Math.abs(x - ax);
    if (d < ARCH_R) y = Math.max(y, TIRE_R + Math.sqrt(ARCH_R * ARCH_R - d * d) * 0.98);
  }
  return y;
}

// ---------- utilidades de malla ----------
class Mesh {
  constructor(name, material) { this.name = name; this.material = material; this.pos = []; this.idx = []; }
  v(x, y, z) { this.pos.push(x, y, z); return this.pos.length / 3 - 1; }
  tri(a, b, c) { this.idx.push(a, b, c); }
  quad(a, b, c, d) { this.tri(a, b, c); this.tri(a, c, d); }
  // Une secciones (anillos) consecutivas. closed = el anillo es cerrado.
  loft(rings, closed = true, capEnds = true) {
    const n = rings[0].length;
    const base = rings.map(r => r.map(p => this.v(...p)));
    for (let i = 0; i < base.length - 1; i++) {
      const m = closed ? n : n - 1;
      for (let j = 0; j < m; j++) {
        const j2 = (j + 1) % n;
        this.quad(base[i][j], base[i + 1][j], base[i + 1][j2], base[i][j2]);
      }
    }
    if (capEnds && closed) {
      for (const [ring, flip] of [[base[0], true], [base[base.length - 1], false]]) {
        const c = ring.reduce((a, k) => [a[0] + this.pos[k * 3], a[1] + this.pos[k * 3 + 1], a[2] + this.pos[k * 3 + 2]], [0, 0, 0]).map(s => s / n);
        const ci = this.v(...c);
        for (let j = 0; j < n; j++) flip ? this.tri(ci, ring[(j + 1) % n], ring[j]) : this.tri(ci, ring[j], ring[(j + 1) % n]);
      }
    }
    return base;
  }
  box(cx, cy, cz, sx, sy, sz) {
    const r = [];
    for (const dx of [-1, 1]) {
      r.push([[cx + dx * sx / 2, cy - sy / 2, cz - sz / 2], [cx + dx * sx / 2, cy - sy / 2, cz + sz / 2], [cx + dx * sx / 2, cy + sy / 2, cz + sz / 2], [cx + dx * sx / 2, cy + sy / 2, cz - sz / 2]]);
    }
    this.loft(r);
  }
  // Normales suaves por acumulación de caras.
  normals() {
    const n = new Float32Array(this.pos.length);
    const P = this.pos;
    for (let i = 0; i < this.idx.length; i += 3) {
      const [a, b, c] = [this.idx[i], this.idx[i + 1], this.idx[i + 2]];
      const ux = P[b * 3] - P[a * 3], uy = P[b * 3 + 1] - P[a * 3 + 1], uz = P[b * 3 + 2] - P[a * 3 + 2];
      const vx = P[c * 3] - P[a * 3], vy = P[c * 3 + 1] - P[a * 3 + 1], vz = P[c * 3 + 2] - P[a * 3 + 2];
      const nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
      for (const k of [a, b, c]) { n[k * 3] += nx; n[k * 3 + 1] += ny; n[k * 3 + 2] += nz; }
    }
    for (let i = 0; i < n.length; i += 3) {
      const l = Math.hypot(n[i], n[i + 1], n[i + 2]) || 1;
      n[i] /= l; n[i + 1] /= l; n[i + 2] /= l;
    }
    return n;
  }
}

// Sección redondeada ("squircle") con caída de laterales hacia arriba (tumblehome).
function section(x, yBottom, yTop, halfW, pts = 28, topNarrow = 0.06, exp = 0.32) {
  const ring = [];
  const cy = (yBottom + yTop) / 2, hh = (yTop - yBottom) / 2;
  for (let k = 0; k < pts; k++) {
    const a = (k / pts) * Math.PI * 2;
    const c = Math.cos(a), s = Math.sin(a);
    const sx = Math.sign(c) * Math.pow(Math.abs(c), exp);
    const sy = Math.sign(s) * Math.pow(Math.abs(s), exp);
    const narrow = 1 - topNarrow * Math.max(0, sy);
    ring.push([x, cy + hh * sy, halfW * sx * narrow]);
  }
  return ring;
}

const meshes = [];
const M = {
  paint: { name: 'pintura_gris_urano', baseColorFactor: [0.075, 0.082, 0.09, 1], metallicFactor: 0.55, roughnessFactor: 0.32 },
  glass: { name: 'cristal', baseColorFactor: [0.015, 0.02, 0.025, 0.88], metallicFactor: 0.1, roughnessFactor: 0.05, alphaMode: 'BLEND' },
  black: { name: 'plastico_negro', baseColorFactor: [0.018, 0.018, 0.02, 1], metallicFactor: 0.0, roughnessFactor: 0.55 },
  chrome: { name: 'cromado', baseColorFactor: [0.78, 0.8, 0.82, 1], metallicFactor: 1.0, roughnessFactor: 0.12 },
  tire: { name: 'neumatico', baseColorFactor: [0.025, 0.025, 0.027, 1], metallicFactor: 0.0, roughnessFactor: 0.92 },
  rim: { name: 'llanta', baseColorFactor: [0.62, 0.64, 0.67, 1], metallicFactor: 0.95, roughnessFactor: 0.28 },
  headlight: { name: 'faro', baseColorFactor: [0.85, 0.88, 0.92, 1], metallicFactor: 0.3, roughnessFactor: 0.1, emissiveFactor: [0.35, 0.38, 0.42] },
  taillight: { name: 'piloto', baseColorFactor: [0.55, 0.02, 0.02, 1], metallicFactor: 0.1, roughnessFactor: 0.2, emissiveFactor: [0.45, 0.0, 0.0] },
  plate: { name: 'matricula', baseColorFactor: [0.92, 0.92, 0.9, 1], metallicFactor: 0.0, roughnessFactor: 0.6 },
};

// ---------- carrocería ----------
const STATIONS = 140;
const body = new Mesh('carroceria', M.paint);
const bodyRings = [];
for (let i = 0; i <= STATIONS; i++) {
  const x = lerp(-HALF_L, HALF_L, i / STATIONS);
  bodyRings.push(section(x, bottomAt(x), curve(topProfile, x), curve(widthProfile, x), 32, 0.07, 0.28));
}
body.loft(bodyRings);
meshes.push(body);

// ---------- habitáculo (cristales) ----------
// Perfil del techo: parabrisas, techo y luneta (berlina de 4 puertas con caída "coupé" suave).
const roofProfile = [[-1.62, 0.99], [-1.05, 1.30], [-0.72, 1.43], [-0.2, 1.456], [0.05, 1.445], [0.82, 0.985]];
const GH_FROM = -1.62, GH_TO = 0.82;
const greenhouse = new Mesh('habitaculo', M.glass);
const ghRings = [];
for (let i = 0; i <= 60; i++) {
  const x = lerp(GH_FROM, GH_TO, i / 60);
  const top = curve(roofProfile, x);
  const hw = curve([[GH_FROM, 0.70], [-1.2, 0.79], [-0.4, 0.80], [0.4, 0.79], [GH_TO, 0.74]], x);
  ghRings.push(section(x, 0.93, Math.max(top, 0.995), hw, 28, 0.25, 0.36));
}
greenhouse.loft(ghRings);
meshes.push(greenhouse);

// Techo en color carrocería encima del cristal.
const roof = new Mesh('techo', M.paint);
const roofRings = [];
for (let i = 0; i <= 40; i++) {
  const x = lerp(-0.92, 0.12, i / 40);
  const top = curve(roofProfile, x) + 0.006;
  const hw = 0.80 * 0.82;
  const ring = [];
  for (let k = 0; k <= 12; k++) {
    const t = k / 12 * 2 - 1;
    ring.push([x, top - 0.05 * t * t, hw * t]);
  }
  roofRings.push(ring);
}
roof.loft(roofRings, false, false);
meshes.push(roof);

// Pilares B y C (franjas negras/pintura) y moldura cromada de las ventanillas.
const trim = new Mesh('moldura_cromada', M.chrome);
for (const side of [-1, 1]) {
  const ring = [];
  for (let i = 0; i <= 50; i++) {
    const x = lerp(GH_FROM + 0.12, GH_TO - 0.05, i / 50);
    const z = side * (curve([[GH_FROM, 0.70], [-1.2, 0.79], [-0.4, 0.80], [0.4, 0.79], [GH_TO, 0.74]], x) + 0.012);
    ring.push([[x, 0.985, z], [x, 1.005, z]]);
  }
  trim.loft(ring.map(r => r), false, false);
}
meshes.push(trim);

// Faldones laterales en negro (como el bajo de puertas del B8).
const skirts = new Mesh('faldones', M.black);
for (const side of [-1, 1]) {
  const x0 = REAR_AXLE + ARCH_R + 0.02, x1 = FRONT_AXLE - ARCH_R - 0.02;
  skirts.box((x0 + x1) / 2, 0.2, side * (HALF_W - 0.03), x1 - x0, 0.08, 0.06);
}
meshes.push(skirts);

// ---------- parrilla, faros, pilotos, matrícula ----------
const grille = new Mesh('parrilla', M.black);
grille.box(HALF_L - 0.05, 0.60, 0, 0.06, 0.13, 0.80);
grille.box(HALF_L - 0.10, 0.36, 0, 0.08, 0.10, 1.00);   // toma inferior
meshes.push(grille);
const grilleChrome = new Mesh('parrilla_cromo', M.chrome);
for (const y of [0.565, 0.605, 0.645]) grilleChrome.box(HALF_L - 0.025, y, 0, 0.02, 0.01, 0.82);
grilleChrome.box(HALF_L - 0.01, 0.605, 0, 0.02, 0.12, 0.12);   // emblema
meshes.push(grilleChrome);

const headlights = new Mesh('faros', M.headlight);
// Faros y pilotos pegados a la superficie: se colocan según el perfil en esa X.
const hx = HALF_L - 0.10, hTop = curve(topProfile, hx);
for (const side of [-1, 1]) headlights.box(hx, hTop - 0.055, side * 0.54, 0.14, 0.075, 0.30);
meshes.push(headlights);
const taillights = new Mesh('pilotos', M.taillight);
const tx = -HALF_L + 0.10, tTop = curve(topProfile, tx);
for (const side of [-1, 1]) taillights.box(tx, tTop - 0.07, side * 0.56, 0.14, 0.08, 0.34);
meshes.push(taillights);
const plates = new Mesh('matriculas', M.plate);
plates.box(HALF_L + 0.005, 0.47, 0, 0.012, 0.11, 0.52);
plates.box(-HALF_L - 0.005, 0.70, 0, 0.012, 0.11, 0.52);
meshes.push(plates);
const mirrors = new Mesh('retrovisores', M.paint);
for (const side of [-1, 1]) mirrors.box(0.62, 1.04, side * 0.98, 0.16, 0.10, 0.18);
meshes.push(mirrors);

// ---------- ruedas (nodos separados: se pueden tocar) ----------
function wheel(name, x, side) {
  const tire = new Mesh(name + '_neumatico', M.tire);
  const rim = new Mesh(name + '_llanta', M.rim);
  const zc = side * TRACK_HALF;
  const seg = 36;
  const ringAt = (z, r) => Array.from({ length: seg }, (_, k) => {
    const a = k / seg * Math.PI * 2; return [x + Math.cos(a) * r, TIRE_R + Math.sin(a) * r, z];
  });
  const zi = zc - side * TIRE_W / 2, zo = zc + side * TIRE_W / 2;
  const rings = [ringAt(zi, TIRE_R * 0.9), ringAt(zi + side * 0.02, TIRE_R), ringAt(zo - side * 0.02, TIRE_R), ringAt(zo, TIRE_R * 0.9)];
  tire.loft(side > 0 ? rings : rings.reverse());
  // Llanta: disco con 10 radios (estilo de las llantas de 16" de la foto).
  const zr = zo - side * 0.012;
  const disk = [ringAt(zr - side * 0.02, RIM_R), ringAt(zr, RIM_R)];
  rim.loft(side > 0 ? disk : disk.reverse());
  for (let k = 0; k < 10; k++) {
    const a = k / 10 * Math.PI * 2;
    const r0 = 0.05, r1 = RIM_R * 0.97, w = 0.022;
    const px = Math.cos(a), py = Math.sin(a), qx = -py, qy = px;
    const quad = (r, o) => [x + px * r + qx * o, TIRE_R + py * r + qy * o];
    const z1 = zr + side * 0.004, z2 = zr + side * 0.016;
    const pts = [quad(r0, -w), quad(r1, -w * 1.6), quad(r1, w * 1.6), quad(r0, w)];
    rim.loft([pts.map(p => [p[0], p[1], z1]), pts.map(p => [p[0], p[1], z2])].map(r => side > 0 ? r : [...r].reverse()));
  }
  return [tire, rim];
}
const wheelNames = { FL: [FRONT_AXLE, 1], FR: [FRONT_AXLE, -1], RL: [REAR_AXLE, 1], RR: [REAR_AXLE, -1] };
// Nota: +Z es el lado derecho del coche visto desde el conductor -> FL (delantera izquierda) está en -Z.
wheelNames.FL[1] = -1; wheelNames.FR[1] = 1; wheelNames.RL[1] = -1; wheelNames.RR[1] = 1;
const wheelMeshes = {};
for (const [k, [x, side]] of Object.entries(wheelNames)) wheelMeshes[k] = wheel('rueda_' + k, x, side);

// ---------- escritura glTF binario ----------
// groups: [{ name, meshes: [Mesh], children?: [{ name, meshes }] }] -> nodos raíz de la escena
function writeGlb(file, groups) {
  const materials = [];
  const matIndex = m => { let i = materials.indexOf(m); if (i < 0) { materials.push(m); i = materials.length - 1; } return i; };
  const bufferParts = [];
  let byteOffset = 0;
  const bufferViews = [], accessors = [], gltfMeshes = [], nodes = [];
  function pushBuffer(typed, target) {
    const bytes = Buffer.from(typed.buffer, typed.byteOffset, typed.byteLength);
    const pad = (4 - (bytes.length % 4)) % 4;
    bufferViews.push({ buffer: 0, byteOffset, byteLength: bytes.length, target });
    bufferParts.push(bytes, Buffer.alloc(pad));
    byteOffset += bytes.length + pad;
    return bufferViews.length - 1;
  }
  function addMesh(mesh) {
    const pos = new Float32Array(mesh.pos), nor = mesh.normals();
    const idx = pos.length / 3 > 65535 ? new Uint32Array(mesh.idx) : new Uint16Array(mesh.idx);
    const min = [Infinity, Infinity, Infinity], max = [-Infinity, -Infinity, -Infinity];
    for (let i = 0; i < pos.length; i += 3) for (let a = 0; a < 3; a++) { min[a] = Math.min(min[a], pos[i + a]); max[a] = Math.max(max[a], pos[i + a]); }
    const pv = pushBuffer(pos, 34962), nv = pushBuffer(nor, 34962), iv = pushBuffer(idx, 34963);
    accessors.push({ bufferView: pv, componentType: 5126, count: pos.length / 3, type: "VEC3", min, max });
    const pa = accessors.length - 1;
    accessors.push({ bufferView: nv, componentType: 5126, count: nor.length / 3, type: "VEC3" });
    const na = accessors.length - 1;
    accessors.push({ bufferView: iv, componentType: idx instanceof Uint32Array ? 5125 : 5123, count: idx.length, type: "SCALAR" });
    const ia = accessors.length - 1;
    gltfMeshes.push({ name: mesh.name, primitives: [{ attributes: { POSITION: pa, NORMAL: na }, indices: ia, material: matIndex(mesh.material) }] });
    return gltfMeshes.length - 1;
  }
  function addGroup(g) {
    const kids = g.meshes.map(m => { nodes.push({ name: m.name, mesh: addMesh(m) }); return nodes.length - 1; });
    for (const c of g.children || []) kids.push(addGroup(c));
    nodes.push({ name: g.name, children: kids });
    return nodes.length - 1;
  }
  const roots = groups.map(addGroup);
  const gltf = {
    asset: { version: "2.0", generator: "Mi Passat · tools/passat-model/generate.mjs" },
    scene: 0, scenes: [{ name: "Passat", nodes: roots }], nodes, meshes: gltfMeshes,
    materials: materials.map(m => ({
      name: m.name,
      pbrMetallicRoughness: { baseColorFactor: m.baseColorFactor, metallicFactor: m.metallicFactor, roughnessFactor: m.roughnessFactor },
      ...(m.emissiveFactor ? { emissiveFactor: m.emissiveFactor } : {}),
      ...(m.alphaMode ? { alphaMode: m.alphaMode } : {}),
      // Doble cara: el loft no garantiza el mismo sentido de giro en todas las piezas.
      doubleSided: true,
    })),
    accessors, bufferViews, buffers: [{ byteLength: byteOffset }],
  };
  const bin = Buffer.concat(bufferParts);
  let json = Buffer.from(JSON.stringify(gltf), "utf8");
  json = Buffer.concat([json, Buffer.alloc((4 - (json.length % 4)) % 4, 0x20)]);
  const header = Buffer.alloc(12);
  header.writeUInt32LE(0x46546c67, 0); header.writeUInt32LE(2, 4); header.writeUInt32LE(12 + 8 + json.length + 8 + bin.length, 8);
  const chunk = (len, type) => { const b = Buffer.alloc(8); b.writeUInt32LE(len, 0); b.writeUInt32LE(type, 4); return b; };
  const glb = Buffer.concat([header, chunk(json.length, 0x4e4f534a), json, chunk(bin.length, 0x004e4942), bin]);
  writeFileSync(resolve(outDir, file), glb);
  return glb.length;
}

const carSize = writeGlb("passat_b8.glb", [{
  name: "Passat_B8_2015", meshes,
  children: Object.entries(wheelMeshes).map(([k, parts]) => ({ name: "rueda_" + k, meshes: parts })),
}]);

// ---------- suelo del HUD: disco oscuro brillante + rejilla luminosa que se apaga hacia fuera ----------
const floorMats = {
  floor: { name: "suelo", baseColorFactor: [0.0, 0.002, 0.004, 1], metallicFactor: 0.0, roughnessFactor: 0.55 },
  grid: [0.8, 0.4, 0.15].map((e, i) => ({ name: "rejilla_" + i, baseColorFactor: [0.05, 0.3, 0.45, 1], metallicFactor: 0, roughnessFactor: 1, emissiveFactor: [0.04 * e, 0.2 * e, 0.32 * e] })),
  ring: { name: "anillo", baseColorFactor: [0.05, 0.25, 0.35, 1], metallicFactor: 0, roughnessFactor: 1, emissiveFactor: [0.08, 0.35, 0.5] },
};
const floorMeshes = [];
const disc = new Mesh("suelo", floorMats.floor);
{
  const c = disc.v(0, -0.002, 0), seg = 72, R = 6.5;
  const ring = Array.from({ length: seg }, (_, k) => { const a = k / seg * Math.PI * 2; return disc.v(Math.cos(a) * R, -0.002, Math.sin(a) * R); });
  for (let k = 0; k < seg; k++) disc.tri(c, ring[(k + 1) % seg], ring[k]);
}
// El disco se deja fuera: con la luz IBL se veía gris. Fondo negro + rejilla queda más limpio.
void disc;
const STEP = 0.5, HALF = 6, LW = 0.012;
const gridMeshes = floorMats.grid.map((m, i) => new Mesh("rejilla_" + i, m));
for (let i = -HALF / STEP; i <= HALF / STEP; i++) {
  const t = i * STEP;
  for (let j = -HALF / STEP; j < HALF / STEP; j++) {
    const a = j * STEP, b = a + STEP, mid = (a + b) / 2;
    for (const [x0, z0, x1, z1] of [[t, a, t, b], [a, t, b, t]]) {
      const d = Math.hypot((x0 + x1) / 2, (z0 + z1) / 2);
      const level = d < 3.2 ? 0 : d < 4.6 ? 1 : d < 6 ? 2 : -1;
      if (level < 0) continue;
      const m = gridMeshes[level];
      const dx = x1 - x0, dz = z1 - z0, l = Math.hypot(dx, dz), nx = -dz / l * LW, nz = dx / l * LW;
      const p = [m.v(x0 + nx, 0.001, z0 + nz), m.v(x1 + nx, 0.001, z1 + nz), m.v(x1 - nx, 0.001, z1 - nz), m.v(x0 - nx, 0.001, z0 - nz)];
      m.quad(...p);
    }
  }
}
floorMeshes.push(...gridMeshes);
// Anillo bajo el coche.
const ringMesh = new Mesh("anillo", floorMats.ring);
{
  const seg = 120, rx = 3.0, rz = 1.45, w = 0.018;
  const outer = [], inner = [];
  for (let k = 0; k < seg; k++) { const a = k / seg * Math.PI * 2; outer.push(ringMesh.v(Math.cos(a) * (rx + w), 0.002, Math.sin(a) * (rz + w))); inner.push(ringMesh.v(Math.cos(a) * (rx - w), 0.002, Math.sin(a) * (rz - w))); }
  for (let k = 0; k < seg; k++) ringMesh.quad(outer[k], outer[(k + 1) % seg], inner[(k + 1) % seg], inner[k]);
}
floorMeshes.push(ringMesh);
const floorSize = writeGlb("hud_floor.glb", [{ name: "Suelo_HUD", meshes: floorMeshes }]);

// ---------- líneas del HUD (wireframe) y puntos interactivos ----------
const r3 = v => Math.round(v * 1000) / 1000;
const lines = [];
// Siluetas laterales a la altura de la cintura y del bajo.
for (const side of [-1, 1]) {
  const top = [], bottom = [], gh = [];
  for (let i = 0; i <= 48; i++) {
    const x = lerp(-HALF_L, HALF_L, i / 48);
    const w = curve(widthProfile, x) * side;
    top.push([x, curve(topProfile, x), w * 0.95]);
    bottom.push([x, bottomAt(x), w]);
  }
  for (let i = 0; i <= 30; i++) {
    const x = lerp(GH_FROM, GH_TO, i / 30);
    gh.push([x, curve(roofProfile, x), side * 0.62]);
  }
  lines.push(top, bottom, gh);
}
// Secciones transversales.
for (let i = 0; i <= 12; i++) {
  const x = lerp(-HALF_L + 0.1, HALF_L - 0.1, i / 12);
  const s = section(x, bottomAt(x), curve(topProfile, x), curve(widthProfile, x), 20, 0.07, 0.28);
  s.push(s[0]); lines.push(s);
}
for (let i = 0; i <= 6; i++) {
  const x = lerp(GH_FROM + 0.1, GH_TO - 0.05, i / 6);
  const top = curve(roofProfile, x);
  if (top < 1.02) continue;
  const s = section(x, 0.95, top, curve([[GH_FROM, 0.70], [-1.2, 0.79], [-0.4, 0.80], [0.4, 0.79], [GH_TO, 0.74]], x), 16, 0.25, 0.36);
  s.push(s[0]); lines.push(s);
}
// Ruedas.
for (const [x, side] of Object.values(wheelNames)) {
  const c = [];
  for (let k = 0; k <= 24; k++) { const a = k / 24 * Math.PI * 2; c.push([x + Math.cos(a) * TIRE_R, TIRE_R + Math.sin(a) * TIRE_R, side * (TRACK_HALF + TIRE_W / 2)]); }
  lines.push(c);
}
const hud = {
  bounds: { length: L, width: W, height: 1.456 },
  lines: lines.map(l => l.map(p => p.map(r3))),
  // Puntos interactivos (coordenadas del modelo). El tapón del depósito del B8 está detrás a la derecha.
  hotspots: {
    wheel_FL: [FRONT_AXLE, TIRE_R, -(TRACK_HALF + TIRE_W / 2)],
    wheel_FR: [FRONT_AXLE, TIRE_R, TRACK_HALF + TIRE_W / 2],
    wheel_RL: [REAR_AXLE, TIRE_R, -(TRACK_HALF + TIRE_W / 2)],
    wheel_RR: [REAR_AXLE, TIRE_R, TRACK_HALF + TIRE_W / 2],
    hood: [1.55, 0.90, 0],
    fuel: [-1.30, 0.86, 0.90],
    plate: [-HALF_L - 0.01, 0.70, 0],
  },
};
writeFileSync(resolve(outDir, 'passat_hud.json'), JSON.stringify(hud));
console.log(`Coche: ${(carSize / 1024).toFixed(1)} KB · suelo: ${(floorSize / 1024).toFixed(1)} KB · HUD: ${lines.length} líneas`);
