// Genera la iluminación de estudio del visor 3D: app/src/main/assets/environments/studio.hdr
//
//   node tools/passat-model/environment.mjs
//
// Es un mapa equirectangular HDR (Radiance .hdr) de un estudio de fotografía de coches:
// fondo casi negro, una caja de luz larga encima del coche, dos laterales, un foco principal
// y una línea de horizonte. Los reflejos de esas luces sobre la pintura y los cristales son los
// que hacen que el coche parezca real (con un entorno plano la pintura se ve de plástico).

import { writeFileSync, mkdirSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const W = 1024, H = 512;
const outDir = resolve(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/environments');

const smooth = (a, b, x) => { const t = Math.min(1, Math.max(0, (x - a) / (b - a))); return t * t * (3 - 2 * t); };
/** 1 dentro de [lo, hi] con bordes suaves de ancho `soft`. */
const band = (x, lo, hi, soft) => smooth(lo - soft, lo + soft, x) * (1 - smooth(hi - soft, hi + soft, x));

/** Radiancia (r, g, b) en la dirección d = (x adelante, y arriba, z derecha). */
function radiance([x, y, z]) {
  // Fondo: suelo muy oscuro, paredes que se aclaran un poco hacia el techo.
  let v = y < 0 ? 0.012 : 0.02 + 0.05 * y;
  let warm = 0;
  // Caja de luz larga sobre el coche, a lo largo del eje X.
  v += 7.0 * band(y, 0.80, 1.01, 0.03) * band(z, -0.28, 0.28, 0.04);
  // Cajas laterales (reflejos largos en las puertas).
  v += 2.6 * band(Math.abs(z), 0.80, 1.01, 0.05) * band(y, 0.18, 0.55, 0.05) * band(x, -0.55, 0.55, 0.08);
  // Foco principal delante a la izquierda, algo cálido.
  const key = x * 0.62 + y * 0.55 - z * 0.56;
  const k = 14.0 * smooth(0.965, 0.985, key);
  v += k; warm += k * 0.08;
  // Contraluz trasero suave.
  v += 1.8 * smooth(0.93, 0.97, -x * 0.8 + y * 0.6);
  // Línea de horizonte: el reflejo clásico a lo largo del costado.
  v += 0.9 * band(y, -0.015, 0.05, 0.02);
  return [v + warm, v + warm * 0.6, v * 0.98];
}

// --- Radiance RGBE con RLE "nuevo" (scanlines 2,2,ancho) -------------------------------------------
function rgbe([r, g, b]) {
  const m = Math.max(r, g, b);
  if (m < 1e-32) return [0, 0, 0, 0];
  const e = Math.floor(Math.log2(m)) + 1;   // como frexp: m = f·2^e con f en [0,5, 1)
  const s = 256 / 2 ** e;
  return [Math.min(255, Math.floor(r * s)), Math.min(255, Math.floor(g * s)), Math.min(255, Math.floor(b * s)), e + 128];
}

const chunks = [Buffer.from(`#?RADIANCE\nFORMAT=32-bit_rle_rgbe\nEXPOSURE=1.0\n\n-Y ${H} +X ${W}\n`, 'ascii')];
for (let row = 0; row < H; row++) {
  const lat = Math.PI / 2 - (row + 0.5) / H * Math.PI;          // de arriba (+π/2) a abajo
  const px = [];
  for (let col = 0; col < W; col++) {
    const lon = (col + 0.5) / W * 2 * Math.PI - Math.PI;
    const d = [Math.cos(lat) * Math.cos(lon), Math.sin(lat), Math.cos(lat) * Math.sin(lon)];
    px.push(rgbe(radiance(d)));
  }
  const line = [2, 2, W >> 8, W & 255];
  for (let ch = 0; ch < 4; ch++) {
    for (let i = 0; i < W; i += 128) {                           // tramos literales de hasta 128
      const n = Math.min(128, W - i);
      line.push(n);
      for (let j = 0; j < n; j++) line.push(px[i + j][ch]);
    }
  }
  chunks.push(Buffer.from(line));
}
mkdirSync(outDir, { recursive: true });
const file = resolve(outDir, 'studio.hdr');
writeFileSync(file, Buffer.concat(chunks));
console.log(`Estudio HDR: ${file}`);
