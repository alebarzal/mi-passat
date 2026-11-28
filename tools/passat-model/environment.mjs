// Genera la iluminación de estudio del visor 3D: app/src/main/assets/environments/studio.hdr
//
//   node tools/passat-model/environment.mjs
//
// Mapa equirectangular HDR (Radiance .hdr) de un estudio de fotografía de coches. Los reflejos de
// estas luces sobre la pintura, los cristales y los cromados son los que hacen que el coche parezca
// real; un entorno plano lo deja "de plástico". Lo que hay:
//  - Una caja de luz cenital larga, con caída suave hacia los bordes (no un rectángulo duro).
//  - Tiras verticales a los lados: dibujan las líneas de reflejo largas en puertas y aletas.
//  - Luz principal cálida delante a la izquierda y relleno frío detrás a la derecha.
//  - Suelo gris oscuro algo más claro cerca del coche (se refleja en los bajos y las llantas).
//  - Línea de horizonte suave y paredes que se oscurecen hacia arriba.

import { writeFileSync, mkdirSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const W = 1024, H = 512;
const outDir = resolve(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/environments');

const clamp01 = x => Math.min(1, Math.max(0, x));
const smooth = (a, b, x) => { const t = clamp01((x - a) / (b - a)); return t * t * (3 - 2 * t); };
/** 1 dentro de [lo, hi] con bordes suaves de ancho `soft`. */
const band = (x, lo, hi, soft) => smooth(lo - soft, lo + soft, x) * (1 - smooth(hi - soft, hi + soft, x));
/** Caja de luz real: más intensa en el centro y cayendo hacia los bordes. */
const softbox = (u, half, soft) => band(u, -half, half, soft) * (0.55 + 0.45 * Math.cos(Math.min(1, Math.abs(u) / half) * Math.PI / 2));
const add = (a, b, k) => { a[0] += b[0] * k; a[1] += b[1] * k; a[2] += b[2] * k; };

const WARM = [1.0, 0.9, 0.78];     // ~4000 K
const NEUTRAL = [1.0, 0.98, 0.95];
const COOL = [0.82, 0.9, 1.0];     // ~7500 K

/** Radiancia (r, g, b) en la dirección d = (x adelante, y arriba, z derecha). */
function radiance([x, y, z]) {
  const c = [0, 0, 0];
  if (y < 0) {
    // Suelo: gris oscuro, más claro bajo el coche y hacia el horizonte.
    const near = smooth(-0.15, -0.9, y);                         // 1 mirando recto abajo
    add(c, NEUTRAL, 0.035 + 0.03 * near + 0.05 * smooth(-0.12, 0, y));
  } else {
    // Paredes: se oscurecen hacia el techo.
    add(c, NEUTRAL, 0.045 * (1 - y) + 0.012);
  }
  // Caja cenital larga sobre el coche (a lo largo de X).
  add(c, NEUTRAL, 6.5 * band(y, 0.78, 1.01, 0.05) * softbox(z, 0.3, 0.06));
  // Paneles difusores grandes a los lados: degradado suave en puertas y aletas (si no, se ven negras).
  add(c, NEUTRAL, 0.7 * band(Math.abs(z), 0.55, 1.01, 0.12) * band(y, -0.05, 0.55, 0.12) * (0.6 + 0.4 * (1 - Math.abs(x))));
  // Tiras verticales a cada lado, algo adelantadas y retrasadas: líneas de reflejo en los costados.
  for (const side of [-1, 1]) for (const az of [-0.45, 0.5]) {
    const u = x - az;                                              // posición a lo largo del costado
    add(c, NEUTRAL, 3.2 * band(side * z, 0.75, 1.01, 0.04) * softbox(u, 0.09, 0.03) * band(y, 0.02, 0.62, 0.06));
  }
  // Luz principal cálida, delante a la izquierda y algo alta (difusor grande).
  const key = x * 0.66 + y * 0.48 - z * 0.58;
  add(c, WARM, 16 * smooth(0.955, 0.99, key) + 1.2 * smooth(0.8, 0.98, key));
  // Relleno frío detrás a la derecha, bajo.
  const fill = -x * 0.7 + y * 0.25 + z * 0.67;
  add(c, COOL, 2.4 * smooth(0.93, 0.985, fill));
  // Contraluz suave por detrás y arriba.
  add(c, NEUTRAL, 1.4 * smooth(0.92, 0.97, -x * 0.75 + y * 0.66));
  // Horizonte: el reflejo clásico a lo largo de los costados.
  add(c, NEUTRAL, 0.55 * band(y, -0.01, 0.06, 0.025));
  return c;
}

// --- Radiance RGBE con RLE por canal (scanlines 2,2,ancho) ------------------------------------------
function rgbe([r, g, b]) {
  const m = Math.max(r, g, b);
  if (m < 1e-32) return [0, 0, 0, 0];
  const e = Math.floor(Math.log2(m)) + 1;   // como frexp: m = f·2^e con f en [0,5, 1)
  const s = 256 / 2 ** e;
  return [Math.min(255, Math.floor(r * s)), Math.min(255, Math.floor(g * s)), Math.min(255, Math.floor(b * s)), e + 128];
}
/** Codifica un canal: tramos repetidos (>2) como 128+n, el resto como literales de hasta 128. */
function rle(bytes) {
  const out = [];
  let i = 0;
  while (i < bytes.length) {
    let run = 1;
    while (i + run < bytes.length && run < 127 && bytes[i + run] === bytes[i]) run++;
    if (run > 2) { out.push(128 + run, bytes[i]); i += run; continue; }
    const start = i;
    while (i < bytes.length && i - start < 128) {
      if (i + 2 < bytes.length && bytes[i] === bytes[i + 1] && bytes[i] === bytes[i + 2]) break;
      i++;
    }
    out.push(i - start, ...bytes.slice(start, i));
  }
  return out;
}

const chunks = [Buffer.from(`#?RADIANCE\nFORMAT=32-bit_rle_rgbe\nEXPOSURE=1.0\n\n-Y ${H} +X ${W}\n`, 'ascii')];
for (let row = 0; row < H; row++) {
  const lat = Math.PI / 2 - (row + 0.5) / H * Math.PI;           // de arriba (+π/2) a abajo
  const px = [];
  for (let col = 0; col < W; col++) {
    const lon = (col + 0.5) / W * 2 * Math.PI - Math.PI;
    px.push(rgbe(radiance([Math.cos(lat) * Math.cos(lon), Math.sin(lat), Math.cos(lat) * Math.sin(lon)])));
  }
  const line = [2, 2, W >> 8, W & 255];
  for (let ch = 0; ch < 4; ch++) line.push(...rle(px.map(p => p[ch])));
  chunks.push(Buffer.from(line));
}
mkdirSync(outDir, { recursive: true });
const file = resolve(outDir, 'studio.hdr');
const data = Buffer.concat(chunks);
writeFileSync(file, data);
console.log(`Estudio HDR: ${file} (${(data.length / 1024).toFixed(0)} KB)`);
