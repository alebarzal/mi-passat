# Mi Passat

App Android personal para llevar todo lo del coche: Volkswagen Passat B8 berlina de 2015, gris oscuro, matrícula 1829 JHP.

Kotlin · Jetpack Compose · Material 3 · SceneView/Filament · Room · Hilt · DataStore · WorkManager · Supabase.

## Estado por fases

| Fase | Contenido | Estado |
|---|---|---|
| 1 | Esqueleto, datos locales, modelo 3D, dashboard HUD, depósito animado | **Hecha** |
| 2 | Mantenimiento: registros, intervalos, barras de progreso, notificaciones | **Hecha** |
| 3 | Repostajes manuales y estadísticas | **Hecha** |
| 4 | Captura de notificaciones del banco, pregunta de litros, importación de extractos | **Hecha** |
| 5 | Supabase: sincronización, código para compartir el garaje, JSON | **Hecha** |
| 6 | Actualizaciones (releases de GitHub) y changelog | **Hecha** |
| 7 | Extras: widget, Bluetooth, aparcamiento, modo viaje, gasolineras, guantera y OBD2 | **Hecha** |

## Importar facturas (PDF)

Desde **Taller** o **Combustible** (botón *Importar factura PDF*) o con *Abrir con* / *Compartir* desde Gmail, Archivos o Drive. El PDF se lee en el móvil (PdfBox-Android), no se envía a ningún sitio. Se muestra una revisión antes de guardar:

- **Taller**: taller, fecha, matrícula (avisa si no es la del coche), km si vienen, total y un registro por tipo de mantenimiento reconocido. Lo que no es un mantenimiento concreto (chequeos, controles...) se suma al registro principal, así el gasto cuadra con la factura. Detecta facturas ya importadas por su número.
- **Gasolinera**: si es un ticket de combustible, propone un repostaje con litros, €/L y total.

El reconocimiento está en `data/importer/InvoiceParser.kt` (etiquetas, líneas "código - descripción" con importes y palabras clave por tipo). Para otro taller con otro formato, añade su caso ahí y una prueba en `InvoiceParserTest`. Para probar con facturas reales sin subirlas al repositorio:

```powershell
$env:MIPASSAT_FACTURAS = "C:\ruta\facturas"; .\gradlew.bat :app:testDebugUnitTest --tests '*RealInvoiceTest*'
```

## Actualizaciones

La app comprueba las releases de GitHub de este repositorio (`GITHUB_REPO` en `local.properties`, por defecto `alebarzal/mi-passat`):

- **Al abrir** muestra un aviso con las novedades y el botón *Descargar e instalar*. Descarga el APK y abre el instalador de Android, que pide confirmación (la primera vez, permiso para instalar desde Mi Passat).
- **Cada 12 h**, en segundo plano, avisa con una notificación si hay versión nueva.
- **Tras actualizar**, la primera vez enseña el changelog (`app/src/main/assets/changelog.json`).

### Publicar una actualización

1. Sube `versionCode` y `versionName` en `app/build.gradle.kts` y añade la entrada al principio de `changelog.json`.
2. Compila: `.\gradlew.bat :app:assembleDebug`.
3. Crea la release con la etiqueta `v` + versión y el APK adjunto:

   ```powershell
   gh release create v0.2.1 app\build\outputs\apk\debug\app-debug.apk#mi-passat-0.2.1.apk --title "Mi Passat 0.2.1" --notes "Novedades..."
   ```

Las actualizaciones solo se instalan encima si van firmadas con la misma clave: compila siempre en el mismo ordenador (usa `~/.android/debug.keystore`). Si cambias de ordenador, copia ese archivo.

## Compilar

Requisitos: JDK 17 o superior y el SDK de Android (API 35). No hace falta Android Studio.

1. Crea `local.properties` en la raíz (no se sube a Git):

   ```properties
   sdk.dir=C\:\\Users\\TU_USUARIO\\AppData\\Local\\Android\\Sdk
   # Opcional hasta la fase 5:
   SUPABASE_URL=https://xxxx.supabase.co
   SUPABASE_ANON_KEY=eyJ...
   ```

2. Compila e instala:

   ```powershell
   .\gradlew.bat :app:assembleDebug
   adb install -r app\build\outputs\apk\debug\app-debug.apk
   ```

## Estructura

```
app/src/main/java/com/mipassat/app/
├─ MiPassatApp.kt, MainActivity.kt   Arranque (Hilt + WorkManager)
├─ core/theme, core/ui, core/util    Tema HUD, tarjetas de cristal, formatos en español
├─ data/local                        Room: tablas, DAOs (caché sin conexión)
├─ data/settings                     DataStore: garaje, depósito, combustible
├─ data/repository                   GarageRepository: única puerta a los datos
├─ domain                            Tipos de mantenimiento, cálculo de avisos, modelo de consumo
├─ di                                Módulos de Hilt
├─ feature/dashboard                 Pantalla principal, depósito 3D
│  └─ car3d                          Visor 3D, cámara orbital, HUD (wireframe, callouts)
├─ feature/settings                  Ajustes
└─ navigation                        Barra inferior y rutas
app/src/main/assets/models/          passat_b8.glb, hud_floor.glb, passat_hud.json
tools/passat-model/                  Generador del modelo aproximado y vista previa web
supabase/schema.sql                  Tablas y políticas RLS para pegar en Supabase
```

## El dashboard 3D

- **Modelo**: `passat_b8.glb`, recreación del B8 berlina pre-restyling con las cotas reales (4,767 × 1,832 × 1,456 m, batalla 2,791 m, 215/60 R16). Carrocería por secciones con la línea de hombro marcada; faros, parrilla de cuatro barras cromadas con emblema VW, ventanillas con moldura cromada, pilotos partidos, juntas de puertas, manetas, tapa del depósito y matrículas 1829 JHP proyectados sobre la superficie; llantas de 10 radios; pintura gris con barniz (KHR_materials_clearcoat). Se genera con `node tools/passat-model/generate.mjs` (menos de 1 s).
- **Cámara**: la controla la app (`OrbitCamera`), no el manipulador de SceneView. Así se animan la entrada, la rotación automática en reposo y el zoom a cada zona, y el HUD proyecta sus líneas con la misma matriz que Filament.
- **HUD** (`CarViewer`): escaneo láser de entrada sobre un wireframe luminoso que se rellena hasta el modelo, puntos interactivos (ruedas, capó, depósito y matrícula) con color de estado y pulso, y líneas desplegables trazo a trazo hacia tarjetas que siguen al coche al girar.
- **Depósito** (`FuelTank`): cristal translúcido dibujado en Canvas con oleaje, burbujas e inclinación por el sensor de gravedad.

## Cambiar el modelo 3D

**Modelo actual**: [Volkswagen Passat B8](https://sketchfab.com/3d-models/volkswagen-passat-b8-98c3a29331834026838439c38e5a97e4) de Mihai Candrea (subido a Sketchfab por romanian_guy_0069), con licencia [CC BY 4.0](http://creativecommons.org/licenses/by/4.0/). Se puede redistribuir citando al autor, así que está en el repositorio (`passat_b8_custom.glb` + `passat_hud_custom.json`) y el crédito aparece en Ajustes. Se ha adaptado con:

```powershell
cd tools\passat-model; npm install; cd ..\..
node tools/passat-model/import.mjs C:\ruta\volkswagen_passat_b8.glb
```

`import.mjs` lo gira y escala al sistema de la app (4,767 m, ruedas en Y = 0), quita la malla de colisión, pinta la carrocería en gris oscuro metalizado con barniz, lo simplifica (16 MB → 3 MB, ~99.000 triángulos) y genera el wireframe del HUD con cortes reales de la carrocería y los puntos interactivos sobre su superficie. Vista previa: `?m=custom` (y `&hud=1` para ver el wireframe, `&car=0` para verlo solo).

Con otro modelo:

1. Consigue un `.glb` del Passat B8 berlina (por ejemplo, convierte un `.fbx` u `.obj` con Blender: *Archivo > Exportar > glTF 2.0 (.glb)*).
2. Orienta el modelo con el **morro hacia +X**, el techo hacia +Y y las ruedas apoyadas en Y = 0. Si no puedes reorientarlo, ajusta `CUSTOM_MODEL_ROTATION_Y` en `feature/dashboard/car3d/CarViewer.kt`.
3. Cópialo como `app/src/main/assets/models/passat_b8_custom.glb`. La app lo detecta y lo usa en lugar del aproximado, escalado a la longitud real del coche.
4. Si los puntos interactivos no caen en su sitio, copia `passat_hud.json` como `passat_hud_custom.json` y ajusta las coordenadas de `hotspots` (en metros: X adelante, Y arriba, Z lado derecho).

Los demás archivos `*_custom.*` están en `.gitignore`: los modelos comprados suelen tener licencia personal y no deben subirse al repositorio público.

Easter egg: en el maletero hay un peluche de [Mudkip](https://sketchfab.com/3d-models/mudkip-c42ac43343da4bb78bde122675228c83) de nguyenlouis32 (CC BY 4.0, crédito en Ajustes). El original está en `tools/passat-model/assets/mudkip.glb`; `easter-egg.mjs` lo deja estático, lo escala a 30 cm y lo sienta en el suelo del maletero (`import.mjs` lo llama; también se puede aplicar solo con `node tools/passat-model/easter-egg.mjs`).

El vano motor (motor, depósitos, batería, filtros, distribución y correa) está en `tools/passat-model/engine-bay.mjs`: `import.mjs` lo añade al importar, y `node tools/passat-model/engine-bay.mjs` lo rehace sobre el modelo ya importado (comprueba que nada roce el capó cerrado). Sus puntos `bay_*` del JSON son las piezas que se tocan con el capó abierto (`feature/dashboard/car3d/EngineBay.kt`). Para verlo: `preview.html?m=custom&open=1&p=4.3,2.9,1&t=1.65,0.7,0`; con las tarjetas tal como salen en la app (mismo encuadre y reparto): `preview-bay.html` (`?yaw=0.85` para girarlo).

Para retocar el modelo aproximado: edita `tools/passat-model/generate.mjs` y míralo en el navegador con `node tools/passat-model/serve.mjs`, abriendo `http://localhost:5178/tools/passat-model/preview.html` (`?v=side`, `?v=rear34`, `?v=top`).

## Modelo de consumo

`domain/FuelModel.kt` estima el combustible día a día:

- **Con viajes medidos** (Bluetooth del coche elegido en *Viajes*): al conectarse el Bluetooth, `CarBluetoothReceiver` arranca `TripService`, que mide los km con el GPS. Al desconectarse, el coche queda aparcado en el último punto del GPS, se deja de medir y, si no vuelve a conectarse en 3 minutos, el viaje se cierra. El depósito baja cada día *km del día × L/100 km*. Los L/100 km se calibran con los repostajes (litros que entran / km medidos desde el anterior, ponderado): si algún trayecto no se mide, el calibrado sube y lo compensa. Con más de 10 días sin viajes medidos se vuelve a la media diaria. Sin permiso de ubicación «todo el tiempo» solo se guardan salida y llegada, y los km se estiman en línea recta × 1,3.
- Sin viajes: consumo diario con los litros de cada repostaje divididos entre los días desde el anterior, combinados con una media móvil ponderada (cada dato anterior pesa un 25 % menos).
- El nivel parte del valor que indiques en Ajustes, o del primer repostaje. Un depósito lleno lo devuelve a la capacidad (70 L por defecto).
- El L/100 km se mide entre dos llenados con km anotados. Hasta entonces se usa 5,6 (diésel) o 7,2 (gasolina) para la autonomía.

## Supabase

1. Crea un proyecto gratuito en [supabase.com](https://supabase.com).
2. En *SQL Editor* pega `supabase/schema.sql` entero y ejecútalo (se puede volver a ejecutar: no borra nada).
3. En la app, *Ajustes > Sincronización y garaje compartido*: pega la URL del proyecto y la clave **anon** (*Project Settings > API*) y pulsa *Conectar*. También se pueden poner en `local.properties` (`SUPABASE_URL`, `SUPABASE_ANON_KEY`) al compilar.

No hay cuentas: la app envía el identificador del garaje en la cabecera `x-garage-id` y las políticas RLS solo dejan acceder a ese garaje. `data/sync/SyncManager.kt` sube lo cambiado (upsert por id, gana el `updatedAt` más reciente, los borrados viajan como `deleted`) y baja lo cambiado según `server_at`, la hora del servidor que pone un trigger. Se sincroniza al abrir, cada 30 min y unos segundos después de cada cambio. Para compartir el coche, la otra persona pega el **código del garaje** en *Unirme a un garaje* y sus datos se suman a los tuyos. Las fotos de tickets y los archivos de la guantera se suben a la tabla `files` (en Base64, hasta 8 MB cada uno) con las mismas políticas RLS, y se bajan en el otro móvil.

## Gasolineras, guantera y OBD2

- **Gasolineras** (`data/prices/FuelPrices.kt`): precios oficiales del Ministerio (datos abiertos, cada media hora) de las 3 provincias más cercanas, con una hora de caché. Ordena por precio o distancia y calcula el ahorro de llenar el depósito.
- **Guantera** (`feature/glovebox`): fotos o PDF de los papeles con su caducidad. Los archivos se guardan en el móvil y en la copia de seguridad; la ficha (nombre, tipo, caducidad) también se sincroniza.
- **OBD2** (`data/obd`): adaptador ELM327 por Bluetooth clásico. Datos en vivo (rpm, velocidad, temperaturas, carga, batería, depósito), códigos de avería del motor guardados y pendientes con explicación de los habituales en un TDI, borrado de códigos, y si el coche lo da, km por PID A6. `ObdParser` se prueba en `ObdParserTest`.

## Pagos del banco

Con el *Acceso a notificaciones* (Ajustes > Pagos del banco > Dar acceso), `data/bank/BankNotificationListener.kt` lee las notificaciones de cualquier app (bancos, Google Wallet...). Si `BankParser.parseNotification` reconoce un pago de gasolinera, guarda un repostaje con los litros pendientes y pregunta los litros con una notificación que se contesta sin abrir la app (*Litros (lleno)* o *Litros (parcial)*); parking y peajes se guardan como gasto. No se duplica si ya hay uno de ese día con el mismo importe.

**Importar extracto** (Ajustes o Combustible) lee un CSV, TXT o PDF con texto y propone los movimientos del coche antes de guardarlos.

Para añadir una cadena de gasolineras, un parking o un formato de banco: amplía las listas de `BankParser` (marcas, palabras de parking y peaje, lo que no es un pago) y añade un caso en `BankParserTest`.

## Copia de seguridad

Ajustes > Copia de seguridad exporta todo a un JSON (`data/backup/BackupManager.kt`: tablas, ajustes y fotos de tickets) y lo restaura. Con una carpeta elegida, `BackupWorker` hace una copia al día y guarda las 7 últimas.
