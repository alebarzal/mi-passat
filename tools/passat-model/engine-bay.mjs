// Vano motor del Passat B8 2.0 TDI: lo que se ve (y se revisa) al abrir el capó.
//
// Lo usa import.mjs al importar el modelo y también se puede aplicar solo, sobre el modelo ya
// importado, para retocar las piezas sin tener el GLB original:
//
//   node tools/passat-model/engine-bay.mjs
//
// Reemplaza las piezas del vano en passat_b8_custom.glb y los puntos "bay_*" de passat_hud_custom.json.
// Coordenadas de la app: metros, X adelante, Y arriba, Z lado derecho. El capó cerrado va de y≈0,95
// (atrás, x = 1,27) a y≈0,78 (delante) y baja hacia los lados: todo queda por debajo (lo comprueba).
//
// Disposición aproximada de un B8 con volante a la izquierda (-Z):
//   izquierda: depósito de frenos junto al salpicadero, batería, caja del filtro de aire y, delante,
//              la boca del limpiaparabrisas;
//   centro:    motor con su tapa, tapón de aceite y varilla;
//   derecha:   vaso de expansión del refrigerante, filtro de gasoil, tapa de la distribución y
//              poleas de la correa de accesorios.

import { NodeIO } from '@gltf-transform/core';
import { ALL_EXTENSIONS } from '@gltf-transform/extensions';
import { prune } from '@gltf-transform/functions';
import { readFileSync, writeFileSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

/** Nodos del vano (los de versiones anteriores incluidos) para poder rehacerlo. */
export const BAY_NODES = [
  'vano_motor', 'bloque_motor', 'tapa_motor', 'tapon_aceite', 'varilla_aceite',
  'deposito_refrigerante', 'tapon_refrigerante', 'tapon_limpiaparabrisas', 'cuello_limpiaparabrisas',
  'deposito_frenos', 'tapon_frenos', 'bateria', 'tapa_bateria', 'borne_positivo', 'borne_negativo',
  'caja_filtro_aire', 'tapa_filtro_aire', 'tubo_admision', 'filtro_combustible', 'tapa_filtro_combustible',
  'tapa_distribucion', 'polea_cigueñal', 'polea_alternador', 'correa_accesorios',
];

/** Puntos interactivos de cada pieza (encima de ella), en el JSON del HUD. */
export const BAY_HOTSPOTS = {
  bay_oil: [1.62, 0.845, -0.05],
  bay_coolant: [1.415, 0.84, 0.49],
  bay_brake: [1.35, 0.8, -0.29],
  bay_washer: [1.985, 0.735, -0.56],
  bay_battery: [1.51, 0.765, -0.54],
  bay_air: [1.8, 0.755, -0.54],
  bay_fuel_filter: [1.78, 0.765, 0.5],
  bay_timing: [1.68, 0.78, 0.33],
  bay_belt: [1.83, 0.6, 0.395],
};

/**
 * Añade las piezas del vano a la escena del documento.
 * @param acc (type, array) => accessor del buffer del documento.
 */
export function addEngineBay(doc, acc) {
  const root = doc.getRoot(), scene = root.listScenes()[0];
  const mats = new Map(root.listMaterials().map(m => [m.getName(), m]));
  // Reutiliza el material si ya existe (al reaplicar), si no lo crea.
  const mat = (name, color, metallic, roughness) => (mats.get(name) ??
    doc.createMaterial(name)).setBaseColorFactor([...color, 1]).setMetallicFactor(metallic).setRoughnessFactor(roughness);

  const bay = mat('vano', [0.012, 0.012, 0.013], 0, 0.9);
  const engine = mat('motor', [0.06, 0.062, 0.066], 0.5, 0.45);
  const cover = mat('tapa_motor', [0.02, 0.02, 0.022], 0.1, 0.55);
  const plastic = mat('plastico_negro', [0.018, 0.018, 0.02], 0, 0.6);
  const yellow = mat('tapon_aceite', [0.85, 0.55, 0.03], 0, 0.4);
  const tank = mat('deposito_refrigerante', [0.75, 0.74, 0.7], 0, 0.35);
  const pink = mat('tapon_refrigerante', [0.8, 0.12, 0.45], 0, 0.4);
  const blue = mat('tapon_limpiaparabrisas', [0.08, 0.3, 0.85], 0, 0.4);
  const brakeFluid = mat('deposito_frenos', [0.8, 0.58, 0.16], 0, 0.3);   // plástico translúcido con DOT 4 ámbar
  const battery = mat('bateria', [0.03, 0.03, 0.032], 0, 0.5);
  const red = mat('borne_positivo', [0.75, 0.05, 0.04], 0, 0.45);
  const airbox = mat('caja_filtro_aire', [0.1, 0.1, 0.11], 0, 0.75);
  const filter = mat('filtro_combustible', [0.28, 0.29, 0.3], 0.8, 0.35);
  const pulley = mat('polea', [0.55, 0.56, 0.58], 1, 0.3);
  const rubber = mat('correa', [0.01, 0.01, 0.01], 0, 0.85);

  const node = (name, P, N, material) => {
    const prim = doc.createPrimitive().setMaterial(material)
      .setAttribute('POSITION', acc('VEC3', new Float32Array(P))).setAttribute('NORMAL', acc('VEC3', new Float32Array(N)));
    scene.addChild(doc.createNode(name).setMesh(doc.createMesh(name).addPrimitive(prim)));
  };
  /** Caja alineada con los ejes, de min a max. */
  const box = (name, [x0, y0, z0], [x1, y1, z1], material) => {
    const P = [], N = [];
    const face = (n, a, b, c, d) => { for (const v of [a, b, c, a, c, d]) { P.push(...v); N.push(...n); } };
    face([1, 0, 0], [x1, y0, z1], [x1, y0, z0], [x1, y1, z0], [x1, y1, z1]);
    face([-1, 0, 0], [x0, y0, z0], [x0, y0, z1], [x0, y1, z1], [x0, y1, z0]);
    face([0, 1, 0], [x0, y1, z1], [x1, y1, z1], [x1, y1, z0], [x0, y1, z0]);
    face([0, -1, 0], [x0, y0, z0], [x1, y0, z0], [x1, y0, z1], [x0, y0, z1]);
    face([0, 0, 1], [x0, y0, z1], [x1, y0, z1], [x1, y1, z1], [x0, y1, z1]);
    face([0, 0, -1], [x1, y0, z0], [x0, y0, z0], [x0, y1, z0], [x1, y1, z0]);
    node(name, P, N, material);
  };
  /**
   * Cilindro (prisma de 20 lados) con tapas. axis 'y' = vertical con la base en c; axis 'z' = tumbado
   * hacia el lado del coche, de c hacia +Z.
   */
  const cyl = (name, c, r, h, material, axis = 'y') => {
    const P = [], N = [], S = 20;
    const at = (a, t) => axis === 'y'
      ? [c[0] + Math.cos(a) * r, c[1] + t, c[2] + Math.sin(a) * r]
      : [c[0] + Math.cos(a) * r, c[1] + Math.sin(a) * r, c[2] + t];
    const nr = a => axis === 'y' ? [Math.cos(a), 0, Math.sin(a)] : [Math.cos(a), Math.sin(a), 0];
    const up = axis === 'y' ? [0, 1, 0] : [0, 0, 1], down = up.map(v => -v);
    const center = t => axis === 'y' ? [c[0], c[1] + t, c[2]] : [c[0], c[1], c[2] + t];
    for (let i = 0; i < S; i++) {
      const a0 = i / S * 2 * Math.PI, a1 = (i + 1) / S * 2 * Math.PI;
      const side = axis === 'y'
        ? [[at(a0, 0), a0], [at(a1, h), a1], [at(a1, 0), a1], [at(a0, 0), a0], [at(a0, h), a0], [at(a1, h), a1]]
        : [[at(a0, 0), a0], [at(a1, 0), a1], [at(a1, h), a1], [at(a0, 0), a0], [at(a1, h), a1], [at(a0, h), a0]];
      for (const [p, a] of side) { P.push(...p); N.push(...nr(a)); }
      const top = axis === 'y' ? [center(h), at(a1, h), at(a0, h)] : [center(h), at(a0, h), at(a1, h)];
      const bottom = axis === 'y' ? [center(0), at(a0, 0), at(a1, 0)] : [center(0), at(a1, 0), at(a0, 0)];
      for (const p of top) { P.push(...p); N.push(...up); }
      for (const p of bottom) { P.push(...p); N.push(...down); }
    }
    node(name, P, N, material);
  };

  // Fondo del vano: al abrir no debe verse el suelo a través del coche.
  box('vano_motor', [1.27, 0.34, -0.66], [2.16, 0.66, 0.66], bay);

  // Motor transversal con su tapa, tapón de aceite y varilla (asa amarilla).
  box('bloque_motor', [1.42, 0.62, -0.4], [1.9, 0.76, 0.3], engine);
  box('tapa_motor', [1.46, 0.76, -0.34], [1.84, 0.8, 0.24], cover);
  cyl('tapon_aceite', [1.62, 0.8, -0.05], 0.03, 0.035, yellow);
  cyl('varilla_aceite', [1.52, 0.76, 0.17], 0.013, 0.07, yellow);

  // Lado derecho: vaso de expansión (tapón rosa, G13), filtro de gasoil, distribución y correa.
  box('deposito_refrigerante', [1.33, 0.62, 0.4], [1.5, 0.8, 0.58], tank);
  cyl('tapon_refrigerante', [1.415, 0.8, 0.49], 0.032, 0.03, pink);
  cyl('filtro_combustible', [1.78, 0.6, 0.5], 0.045, 0.13, filter);
  cyl('tapa_filtro_combustible', [1.78, 0.73, 0.5], 0.05, 0.02, plastic);
  box('tapa_distribucion', [1.5, 0.48, 0.3], [1.86, 0.765, 0.36], plastic);
  cyl('polea_cigueñal', [1.8, 0.5, 0.36], 0.07, 0.03, pulley, 'z');
  cyl('polea_alternador', [1.64, 0.66, 0.36], 0.035, 0.03, pulley, 'z');
  // Correa: tramo que une las dos poleas (por fuera de ellas).
  box('correa_accesorios', [1.64, 0.52, 0.392], [1.86, 0.69, 0.398], rubber);

  // Lado izquierdo: depósito de frenos, batería, filtro de aire y limpiaparabrisas.
  box('deposito_frenos', [1.3, 0.66, -0.36], [1.4, 0.765, -0.22], brakeFluid);
  cyl('tapon_frenos', [1.35, 0.765, -0.29], 0.028, 0.025, plastic);
  box('bateria', [1.4, 0.6, -0.64], [1.62, 0.73, -0.44], battery);
  box('tapa_bateria', [1.41, 0.73, -0.63], [1.61, 0.745, -0.45], plastic);
  cyl('borne_positivo', [1.44, 0.745, -0.47], 0.016, 0.018, red);
  cyl('borne_negativo', [1.58, 0.745, -0.47], 0.016, 0.018, plastic);
  box('caja_filtro_aire', [1.67, 0.6, -0.64], [1.93, 0.71, -0.44], airbox);
  box('tapa_filtro_aire', [1.675, 0.71, -0.635], [1.925, 0.735, -0.445], airbox);
  box('tubo_admision', [1.72, 0.65, -0.44], [1.8, 0.71, -0.4], plastic);
  cyl('cuello_limpiaparabrisas', [1.985, 0.6, -0.56], 0.02, 0.07, plastic);
  cyl('tapon_limpiaparabrisas', [1.985, 0.67, -0.56], 0.028, 0.05, blue);
}

/** Quita las piezas del vano que hubiera (para rehacerlo). */
export function removeEngineBay(doc) {
  for (const n of doc.getRoot().listNodes()) {
    if (!BAY_NODES.includes(n.getName())) continue;
    n.getMesh()?.dispose();
    n.dispose();
  }
}

// --- Uso directo: rehace el vano del modelo ya importado ---------------------------------------------
if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const dir = resolve(dirname(fileURLToPath(import.meta.url)), '../../app/src/main/assets/models');
  const glbPath = resolve(dir, 'passat_b8_custom.glb'), hudPath = resolve(dir, 'passat_hud_custom.json');
  const io = new NodeIO().registerExtensions(ALL_EXTENSIONS);
  const doc = await io.read(glbPath);
  const buffer = doc.getRoot().listBuffers()[0];
  const acc = (type, arr) => doc.createAccessor().setType(type).setArray(arr).setBuffer(buffer);

  removeEngineBay(doc);
  addEngineBay(doc, acc);

  // Comprobación: nada debe asomar por el capó cerrado. Se mira la chapa del capó (nodo "capo", con
  // el origen en la bisagra) por encima de cada punto.
  const capo = doc.getRoot().listNodes().find(n => n.getName() === 'capo');
  if (capo) {
    const t = capo.getTranslation(), hood = [];
    for (const prim of capo.getMesh().listPrimitives()) {
      if (prim.getMaterial()?.getName() !== 'pintura_gris_oscuro') continue;
      const pos = prim.getAttribute('POSITION');
      for (let i = 0; i < pos.getCount(); i++) { const p = pos.getElement(i, []); hood.push([p[0] + t[0], p[1] + t[1], p[2] + t[2]]); }
    }
    const below = ([x, y, z]) => {
      const near = hood.filter(p => Math.abs(p[0] - x) < 0.08 && Math.abs(p[2] - z) < 0.08);
      return near.length ? Math.min(...near.map(p => p[1])) - y : null;
    };
    for (const [k, p] of Object.entries(BAY_HOTSPOTS)) {
      const gap = below([p[0], p[1] - 0.015, p[2]]);
      console.log(`${k.padEnd(16)} hueco bajo el capó: ${gap == null ? '—' : (gap * 100).toFixed(1) + ' cm'}${gap != null && gap < 0.01 ? '  ¡ROZA!' : ''}`);
    }
  }

  await doc.transform(prune());
  await io.write(glbPath, doc);
  const hud = JSON.parse(readFileSync(hudPath, 'utf8'));
  hud.hotspots = { ...Object.fromEntries(Object.entries(hud.hotspots).filter(([k]) => !k.startsWith('bay_'))), ...BAY_HOTSPOTS };
  writeFileSync(hudPath, JSON.stringify(hud));
  console.log('Vano motor actualizado:', glbPath);
}
