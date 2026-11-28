# Mi Passat

App Android personal para llevar todo lo del coche: Volkswagen Passat B8 berlina de 2015, gris oscuro, matrícula 1829 JHP.

Kotlin · Jetpack Compose · Material 3 · SceneView/Filament · Room · Hilt · DataStore · WorkManager · Supabase.

## Estado por fases

| Fase | Contenido | Estado |
|---|---|---|
| 1 | Esqueleto, datos locales, modelo 3D, dashboard HUD, depósito animado | **Hecha** |
| 2 | Mantenimiento: registros, intervalos, barras de progreso, notificaciones | Pendiente |
| 3 | Repostajes manuales y estadísticas | Pendiente |
| 4 | Captura de notificaciones del banco, pregunta de litros, importación de extractos | Pendiente |
| 5 | Supabase: sincronización, código para compartir el garaje, JSON | Pendiente |
| 6 | Actualizaciones (releases de GitHub) y changelog | Pendiente |
| 7 | Extras: widget, Bluetooth, aparcamiento, gasolineras, guantera, OBD2, modo viaje | Pendiente |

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

1. Consigue un `.glb` del Passat B8 berlina (por ejemplo, convierte un `.fbx` u `.obj` con Blender: *Archivo > Exportar > glTF 2.0 (.glb)*).
2. Orienta el modelo con el **morro hacia +X**, el techo hacia +Y y las ruedas apoyadas en Y = 0. Si no puedes reorientarlo, ajusta `CUSTOM_MODEL_ROTATION_Y` en `feature/dashboard/car3d/CarViewer.kt`.
3. Cópialo como `app/src/main/assets/models/passat_b8_custom.glb`. La app lo detecta y lo usa en lugar del aproximado, escalado a la longitud real del coche.
4. Si los puntos interactivos no caen en su sitio, copia `passat_hud.json` como `passat_hud_custom.json` y ajusta las coordenadas de `hotspots` (en metros: X adelante, Y arriba, Z lado derecho).

Los archivos `*_custom.*` están en `.gitignore`: los modelos comprados suelen tener licencia personal y no deben subirse al repositorio público.

Para retocar el modelo aproximado: edita `tools/passat-model/generate.mjs` y míralo en el navegador con `node tools/passat-model/serve.mjs`, abriendo `http://localhost:5178/tools/passat-model/preview.html` (`?v=side`, `?v=rear34`, `?v=top`).

## Modelo de consumo

`domain/FuelModel.kt` estima el combustible día a día:

- Consumo diario: los litros de cada repostaje divididos entre los días desde el anterior, combinados con una media móvil ponderada (cada dato anterior pesa un 25 % menos).
- El nivel parte del valor que indiques en Ajustes, o del primer repostaje. Un depósito lleno lo devuelve a la capacidad (70 L por defecto).
- El L/100 km se mide entre dos llenados con km anotados. Hasta entonces se usa 5,6 (diésel) o 7,2 (gasolina) para la autonomía.

## Supabase

Abre `supabase/schema.sql` en *SQL Editor* de tu proyecto y ejecútalo. No hay cuentas: la app envía el identificador del garaje en la cabecera `x-garage-id` y las políticas RLS solo dejan acceder a ese garaje. La sincronización llega en la fase 5.

## Añadir patrones de notificación

Llega en la fase 4. Esta sección explicará dónde se definen las apps y palabras clave vigiladas y cómo probar el parser.
