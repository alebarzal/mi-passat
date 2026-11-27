// Servidor estático mínimo para la vista previa del modelo: http://localhost:5178/tools/passat-model/preview.html
import { createServer } from 'node:http';
import { readFile } from 'node:fs/promises';
import { resolve, extname, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const types = { '.html': 'text/html', '.glb': 'model/gltf-binary', '.json': 'application/json', '.mjs': 'text/javascript' };
createServer(async (req, res) => {
  const p = resolve(root, '.' + decodeURIComponent(new URL(req.url, 'http://x').pathname));
  if (!p.startsWith(root)) { res.writeHead(403).end(); return; }
  try { const b = await readFile(p); res.writeHead(200, { 'content-type': types[extname(p)] || 'application/octet-stream' }).end(b); }
  catch { res.writeHead(404).end('no encontrado'); }
}).listen(5178, () => console.log('http://localhost:5178/tools/passat-model/preview.html'));
