package com.mipassat.app.feature.dashboard.car3d

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mipassat.app.core.theme.Hud
import com.mipassat.app.domain.CarZone
import com.mipassat.app.domain.Status
import com.google.android.filament.ColorGrading
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Skybox
import com.google.android.filament.ToneMapper
import com.google.android.filament.View
import io.github.sceneview.Scene
import io.github.sceneview.environment.Environment
import io.github.sceneview.math.Direction
import io.github.sceneview.math.Position
import io.github.sceneview.math.Rotation
import io.github.sceneview.node.Node
import io.github.sceneview.rememberMainLightNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.sceneview.rememberView
import io.github.sceneview.node.ModelNode
import io.github.sceneview.rememberCameraNode
import io.github.sceneview.rememberEngine
import io.github.sceneview.rememberEnvironment
import io.github.sceneview.rememberEnvironmentLoader
import io.github.sceneview.rememberModelLoader
import io.github.sceneview.rememberNodes
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot

/** Tarjeta flotante unida a una zona del coche con una línea desplegable. */
data class Callout(val zone: CarZone, val title: String, val value: String, val detail: String, val status: Status)

/** Color de fondo del visor 3D: el cielo de Filament es negro y el HUD lo tapa con el mismo negro. */
private val SceneBlack = Color.Black

/**
 * Visor 3D del Passat con HUD futurista.
 *
 * Capas (de abajo arriba): escena Filament (coche + suelo luminoso) → máscara de escaneo de entrada
 * → wireframe → atenuación del enfoque → puntos interactivos → líneas desplegables y tarjetas.
 *
 * @param focused zona enfocada (zoom de cámara y atenuación del resto) o null.
 * @param sweepKey cambia de valor para lanzar el barrido de luz (p. ej. al registrar un repostaje).
 * @param bayCards tarjeta de cada pieza del vano motor: con el capó abierto se ven con su línea, como las del coche.
 * @param selectedPart pieza del vano resaltada, o null.
 */
@Composable
fun CarViewer(
    callouts: List<Callout>,
    zoneStatus: Map<CarZone, Status>,
    focused: Hotspot?,
    onHotspot: (Hotspot) -> Unit,
    onClearFocus: () -> Unit,
    modifier: Modifier = Modifier,
    sweepKey: Int = 0,
    bayCards: Map<EnginePart, Callout> = emptyMap(),
    selectedPart: EnginePart? = null,
    onEnginePart: (EnginePart) -> Unit = {},
    /** Toque en una tarjeta del coche: abre lo que resume (Taller, Combustible...). */
    onCardClick: (CarZone) -> Unit = {},
    /** Toque en la tarjeta de una pieza del vano: abre su ficha en el Taller. */
    onPartCard: (EnginePart) -> Unit = {},
    /**
     * Alto fijo de la escena 3D: el visor puede cambiar de alto (más alto con el capó abierto), pero
     * la escena no, así Filament no redimensiona su superficie en cada fotograma (daba tirones). Lo
     * que cambia es la parte que se ve, centrada.
     */
    sceneHeight: androidx.compose.ui.unit.Dp = 470.dp,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hud = remember { CarHudModel.load(context) }
    // Solo se reescala y recentra un modelo propio que no venga ya preparado por import.mjs.
    val isCustom = remember { CarHudModel.modelPath(context) == CarHudModel.MODEL_CUSTOM && !hud.file.baked }

    val engine = rememberEngine()
    val modelLoader = rememberModelLoader(engine)
    val environmentLoader = rememberEnvironmentLoader(engine)
    val cameraNode = rememberCameraNode(engine)

    // Iluminación de estudio (assets/environments/studio.hdr, generado con environment.mjs): los
    // reflejos de sus cajas de luz en la pintura y los cristales son lo que hace que parezca real.
    // Sin cielo visible: el fondo sigue negro para el HUD.
    val environment = rememberEnvironment(environmentLoader, isOpaque = true) {
        val black = Skybox.Builder().color(0f, 0f, 0f, 1f).build(engine)
        runCatching { environmentLoader.createHDREnvironment("environments/studio.hdr", createSkybox = false) }.getOrNull()
            ?.let { Environment(it.indirectLight?.apply { intensity = IBL_INTENSITY }, black, it.sphericalHarmonics) }
            // Si no se pudiera cargar, la iluminación neutra de SceneView (como antes).
            ?: environmentLoader.createEnvironment().let { Environment(it.indirectLight, black, it.sphericalHarmonics) }
    }
    // Luz principal más suave: el estudio ya ilumina; esta solo marca volumen desde arriba-delante.
    // Proyecta sombras suaves del propio coche (retrovisores en las puertas, pasos de rueda, bajos).
    val mainLight = rememberMainLightNode(engine) {
        intensity = 42_000f
        color = io.github.sceneview.math.Color(1f, 0.95f, 0.88f, 1f)   // algo cálida, como la luz principal del estudio
        lightDirection = Direction(-0.55f, -1f, 0.45f)
        isShadowCaster = true
    }
    // Bordes suaves (MSAA + FXAA), oclusión ambiental, sombras blandas, tono de color natural
    // (AgX, como en fotografía) y un destello leve en los brillos más fuertes.
    val view = rememberView(engine).also { v ->
        remember(v) {
            v.antiAliasing = View.AntiAliasing.FXAA
            v.multiSampleAntiAliasingOptions = v.multiSampleAntiAliasingOptions.apply { enabled = true; sampleCount = 4 }
            v.ambientOcclusionOptions = v.ambientOcclusionOptions.apply {
                enabled = true; intensity = 1.0f; radius = 0.3f; quality = View.QualityLevel.MEDIUM
            }
            v.setShadowType(View.ShadowType.DPCF)
            v.softShadowOptions = v.softShadowOptions.apply { penumbraScale = 1.6f }
            v.bloomOptions = v.bloomOptions.apply { enabled = true; strength = 0.06f; threshold = true; levels = 6 }
            v.colorGrading = ColorGrading.Builder()
                .toneMapper(ToneMapper.Agx())
                .contrast(1.06f)
                .saturation(1.04f)
                .build(engine)
            true
        }
    }

    val car = remember { arrayOfNulls<ModelNode>(1) }
    val nodes = rememberNodes {
        add(ModelNode(modelInstance = modelLoader.createModelInstance(CarHudModel.FLOOR), autoAnimate = false))
        add(
            ModelNode(
                modelInstance = modelLoader.createModelInstance(CarHudModel.modelPath(context)),
                autoAnimate = false,
                // Un modelo comprado se escala a la longitud real del Passat y se apoya en el suelo.
                scaleToUnits = if (isCustom) hud.file.bounds.length else null,
                centerOrigin = if (isCustom) Position(0f, -1f, 0f) else null,
            ).apply {
                if (isCustom) rotation = io.github.sceneview.math.Rotation(y = CUSTOM_MODEL_ROTATION_Y)
                isShadowCaster = true
                isShadowReceiver = true
            }.also { car[0] = it }
        )
    }

    // Piezas que se abren (nodos con el origen en la bisagra, ver import.mjs): capó al mirar el motor,
    // maletero al mirar la trasera y puerta del conductor al mirar el interior.
    val panels = remember { mutableMapOf<String, Node?>() }
    fun panel(name: String): Node? = panels.getOrPut(name) {
        val model = car[0] ?: return null
        val entity = model.model.getFirstEntityByName(name)
        if (entity == 0) null else model.nodes.firstOrNull { it.entity == entity }
    }
    // Luces: materiales del modelo por nombre ("faro", "luz_diurna", "piloto"; ver import.mjs) y su brillo emisivo.
    val lightMaterials = remember { mutableMapOf<String, List<MaterialInstance>>() }
    val lightLevels = remember { mutableMapOf<String, Float>() }
    fun lightOn(material: String, level: Float, glow: FloatArray) {
        if (lightLevels[material] == level) return
        val mats = lightMaterials.getOrPut(material) {
            val model = car[0] ?: return
            // Por el nombre del material glTF; si gltfio no lo conserva en la instancia, por el de la
            // instancia del asset (mismo orden que los materiales del archivo).
            (model.materialInstances.flatten() + model.modelInstance.materialInstances)
                .filter { runCatching { it.name }.getOrNull() == material }.distinct()
        }
        lightLevels[material] = level
        // Encendido con un pequeño retardo respecto a la animación, como un relé.
        val k = ((level - 0.15f) / 0.85f).coerceIn(0f, 1f)
        mats.forEach { m -> runCatching { m.setParameter("emissiveFactor", glow[0] * k, glow[1] * k, glow[2] * k) } }
    }
    val hoodOpen = remember { Animatable(0f) }
    val trunkOpen = remember { Animatable(0f) }
    val doorOpen = remember { Animatable(0f) }
    LaunchedEffect(focused) {
        val spec = tween<Float>(1100, easing = FastOutSlowInEasing)
        // Se abre cuando la cámara ya va llegando; se cierra en cuanto se suelta la zona.
        if (focused != null) delay(350)
        launch { hoodOpen.animateTo(if (focused == Hotspot.HOOD) 1f else 0f, spec) }
        launch { trunkOpen.animateTo(if (focused == Hotspot.PLATE) 1f else 0f, spec) }
        launch { doorOpen.animateTo(if (focused == Hotspot.INTERIOR) 1f else 0f, spec) }
    }

    val orbit = remember { OrbitCamera() }
    var projection by remember { mutableStateOf<Projection?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis() + 2_500L) }
    var lastFrame by remember { mutableLongStateOf(0L) }

    // Entrada: escaneo láser + wireframe que se rellena hasta el modelo final.
    val intro = remember { Animatable(0f) }
    val calloutsIn = remember { Animatable(0f) }
    // Empieza cuando Filament ya pinta (hay proyección), no antes. derivedStateOf: la proyección
    // cambia en cada fotograma y leerla aquí directamente recompondría todo el visor 60 veces por
    // segundo (era el tirón al hacer scroll); así solo cambia una vez, de false a true.
    val ready by remember { derivedStateOf { projection != null } }
    LaunchedEffect(ready) {
        if (!ready) return@LaunchedEffect
        intro.animateTo(1f, tween(2400, easing = LinearEasing))
        calloutsIn.animateTo(1f, tween(1100, easing = FastOutSlowInEasing))
    }

    // Zoom a una zona: interpolamos entre la pose de partida y la de destino.
    val focusAnim = remember { Animatable(1f) }
    val from = remember { mutableStateOf(OrbitCamera.Pose(0f, 0f, 0f, floatArrayOf(0f, 0f, 0f))) }
    val to = remember { mutableStateOf<OrbitCamera.Pose?>(null) }
    LaunchedEffect(focused) {
        orbit.limits = null
        from.value = OrbitCamera.Pose(orbit.yaw, orbit.pitch, orbit.distance, orbit.target.copyOf())
        val dest = if (focused == Hotspot.HOOD && viewSize.width > 0) {
            val base = OrbitCamera.poseFor(focused, hud.position(focused))
            // Hueco central libre: el ancho menos las dos columnas de tarjetas, y un margen para que
            // tampoco tapen el cuerpo de cada pieza (no solo su punto).
            val w = viewSize.width.toFloat()
            val free = with(density) { w / 2 - (BAY_CARD_PAD + BAY_CARD_W + BAY_PIECE_MARGIN).dp.toPx() }
            val pts = EnginePart.entries.map { hud.position(it) }
            base.copy(distance = OrbitCamera.fitDistance(base, pts, kotlin.math.tan(Math.toRadians(H_FOV_DEG / 2)).toFloat(), (free / (w / 2)).coerceIn(0.2f, 0.9f)))
        } else if (focused != null) {
            OrbitCamera.poseFor(focused, hud.position(focused))
        } else {
            OrbitCamera.Pose(orbit.yaw, HOME_PITCH, HOME_DISTANCE, HOME_TARGET)
        }
        to.value = dest
        focusAnim.snapTo(0f)
        focusAnim.animateTo(1f, tween(950, easing = FastOutSlowInEasing))
        to.value = null
        // Con una zona enfocada solo se puede girar un poco alrededor de ella.
        if (focused != null) orbit.limits = dest
    }

    val carHud = remember { Animatable(1f) }
    LaunchedEffect(focused) { carHud.animateTo(if (focused == Hotspot.HOOD) 0f else 1f, tween(if (focused == Hotspot.HOOD) 250 else 600)) }

    // Barrido de luz al registrar un repostaje.
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(sweepKey) {
        if (sweepKey != 0) { sweep.snapTo(0f); sweep.animateTo(1f, tween(1300, easing = FastOutSlowInEasing)) }
    }

    val pulse by rememberInfiniteTransition(label = "pulso").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1500), RepeatMode.Restart), label = "pulso",
    )
    val focusedState by rememberUpdatedState(focused)
    val onPart by rememberUpdatedState(onEnginePart)
    val onCard by rememberUpdatedState(onCardClick)
    val onPartCardState by rememberUpdatedState(onPartCard)
    /** Tarjetas del coche que se ven del todo en el último fotograma (para saber cuál se toca). */
    val cardRects = remember { mutableMapOf<CarZone, Rect>() }
    val textMeasurer = rememberTextMeasurer()
    val calloutLayout = remember { CalloutLayout() }
    val bayLayout = remember { BayLayout() }

    val sceneH = with(density) { sceneHeight.toPx() }
    Box(modifier.clipToBounds().onSizeChanged { viewSize = it }, contentAlignment = androidx.compose.ui.Alignment.Center) {
        Scene(
            // Más alta que el visor en reposo: sobresale por arriba y por abajo, centrada y recortada.
            modifier = Modifier.fillMaxWidth().requiredHeight(sceneHeight),
            engine = engine,
            modelLoader = modelLoader,
            environmentLoader = environmentLoader,
            view = view,
            environment = environment,
            mainLightNode = mainLight,
            cameraNode = cameraNode,
            childNodes = nodes,
            cameraManipulator = null,
            onGestureListener = null,
            onFrame = { nanos ->
                val dt = if (lastFrame == 0L) 0f else ((nanos - lastFrame) / 1e9f).coerceAtMost(0.05f)
                lastFrame = nanos
                val now = System.currentTimeMillis()

                // Rotación lenta automática en reposo.
                val target = to.value
                if (target == null && focusedState == null && now - lastTouch > IDLE_MS) orbit.yaw += dt * AUTO_ROTATE

                if (target != null) {
                    val f = focusAnim.value
                    val a = from.value
                    orbit.yaw = lerpAngle(a.yaw, target.yaw, f)
                    orbit.pitch = lerp(a.pitch, target.pitch, f)
                    orbit.distance = lerp(a.distance, target.distance, f)
                    for (i in 0..2) orbit.target[i] = lerp(a.target[i], target.target[i], f)
                }
                // Capó, maletero y puerta: giran sobre su bisagra.
                panel("capo")?.rotation = Rotation(z = HOOD_ANGLE * hoodOpen.value)
                panel("maletero")?.rotation = Rotation(z = TRUNK_ANGLE * trunkOpen.value)
                panel("puerta_conductor")?.rotation = Rotation(y = DOOR_ANGLE * doorOpen.value)
                // Faros encendidos con el capó abierto y pilotos de freno con el maletero abierto.
                lightOn("faro", hoodOpen.value, HEADLIGHT_GLOW)
                lightOn("luz_diurna", hoodOpen.value, HEADLIGHT_GLOW)
                lightOn("piloto", trunkOpen.value, BRAKE_GLOW)

                // Acercamiento suave durante la entrada.
                val introDist = lerp(INTRO_DISTANCE, 0f, easeOut(intro.value))
                orbit.clamp()

                val eye = orbit.eye()
                val dir = floatArrayOf(eye[0] - orbit.target[0], eye[1] - orbit.target[1], eye[2] - orbit.target[2])
                val len = hypot(hypot(dir[0], dir[1]), dir[2])
                val k = (len + introDist) / len
                val e = floatArrayOf(orbit.target[0] + dir[0] * k, orbit.target[1] + dir[1] * k, orbit.target[2] + dir[2] * k)
                cameraNode.position = Position(e[0], e[1], e[2])
                cameraNode.lookAt(Position(orbit.target[0], orbit.target[1], orbit.target[2]))
                if (viewSize.width > 0) {
                    val tanV = kotlin.math.tan(Math.toRadians(H_FOV_DEG / 2)) * sceneH / viewSize.width
                    cameraNode.setProjection(Math.toDegrees(2 * kotlin.math.atan(tanV)))
                }

                if (viewSize.width > 0) {
                    val p = DoubleArray(16); val v = DoubleArray(16)
                    cameraNode.camera.getProjectionMatrix(p)
                    cameraNode.camera.getViewMatrix(v)
                    projection = Projection(Projection.multiply(p, v), viewSize.width.toFloat(), sceneH, e, (viewSize.height - sceneH) / 2f)
                }
            },
        )

        // Capa HUD: dibujo + gestos (girar, zoom con dos dedos, tocar zonas).
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        lastTouch = System.currentTimeMillis()
                        if (to.value != null) return@detectTransformGestures
                        orbit.yaw -= pan.x * 0.008f
                        orbit.pitch += pan.y * 0.005f
                        orbit.distance /= zoom
                        orbit.clamp()
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { tap ->
                        lastTouch = System.currentTimeMillis()
                        val proj = projection ?: return@detectTapGestures
                        val touch = with(density) { 44.dp.toPx() }
                        // Con el capó abierto, primero las piezas del vano.
                        if (focusedState == Hotspot.HOOD && hoodOpen.value > BAY_VISIBLE_FROM) {
                            // La tarjeta de una pieza abre su ficha en el Taller; el punto la elige.
                            bayLayout.hit(tap)?.let { onPartCardState(it); return@detectTapGestures }
                            val part = EnginePart.entries
                                .mapNotNull { pt -> proj.toScreen(hud.position(pt))?.let { pt to (it - tap).getDistance() } }
                                .filter { it.second < touch * 0.75f }
                                .minByOrNull { it.second }?.first
                            if (part != null) { onPart(part); return@detectTapGestures }
                        }
                        // Tarjetas del coche: llevan a su sección.
                        cardRects.entries.firstOrNull { it.value.contains(tap) }?.let { onCard(it.key); return@detectTapGestures }
                        val hit = Hotspot.entries
                            .filterNot { it == Hotspot.HOOD && focusedState == Hotspot.HOOD }
                            .mapNotNull { h ->
                                val p = hotspotPosition(hud, h, proj)
                                if (!proj.faces(p, hotspotNormal(h, proj, hud))) return@mapNotNull null
                                proj.toScreen(p)?.let { h to (it - tap).getDistance() }
                            }
                            .filter { it.second < touch }
                            .minByOrNull { it.second }?.first
                        if (hit != null) onHotspot(hit) else if (focusedState != null) onClearFocus()
                    }
                },
        ) {
            val proj = projection ?: return@Canvas
            val t = intro.value

            // 1) Máscara del escaneo: tapa el modelo aún no "escaneado".
            val scanT = ((t - 0.30f) / 0.62f).coerceIn(0f, 1f)
            val scanX = lerp(-0.05f, 1.05f, easeInOut(scanT)) * size.width
            if (scanT < 1f) drawRect(SceneBlack, topLeft = Offset(scanX, 0f), size = Size(size.width - scanX, size.height))

            // 2) Wireframe luminoso: se dibuja trazo a trazo y se desvanece al aparecer el modelo.
            val drawT = (t / 0.45f).coerceIn(0f, 1f)
            val wireAlpha = if (t < 0.75f) 1f else (1f - (t - 0.75f) / 0.25f).coerceAtLeast(0f)
            if (wireAlpha > 0f) drawWireframe(hud, proj, drawT, wireAlpha * 0.85f, if (scanT in 0.001f..0.999f) scanX else null)

            // 3) Línea de escaneo.
            if (scanT in 0.001f..0.999f) {
                val w = 26.dp.toPx()
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Hud.Cyan.copy(alpha = 0.35f), Hud.Cyan, Color.Transparent), startX = scanX - w, endX = scanX + 4f),
                    topLeft = Offset(scanX - w, 0f), size = Size(w + 4f, size.height),
                )
            }

            // 4) Barrido de luz (repostaje).
            if (sweep.value < 1f) {
                val sx = lerp(-0.2f, 1.2f, sweep.value) * size.width
                val w = size.width * 0.18f
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Hud.Amber.copy(alpha = 0.35f), Color.Transparent), startX = sx - w, endX = sx + w),
                    topLeft = Offset(sx - w, 0f), size = Size(2 * w, size.height),
                )
            }

            // 5) Enfoque: el resto del coche se atenúa alrededor de la zona elegida.
            focused?.let { h ->
                val c = proj.toScreen(hotspotPosition(hud, h, proj)) ?: return@let
                drawRect(
                    Brush.radialGradient(
                        0f to Color.Transparent, 0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.72f),
                        center = c, radius = size.maxDimension * 0.75f,
                    ),
                )
            }

            // Piezas del vano motor: aparecen al terminar de abrirse el capó.
            val bayA = if (focused == Hotspot.HOOD) ((hoodOpen.value - BAY_VISIBLE_FROM) / (1f - BAY_VISIBLE_FROM)).coerceIn(0f, 1f) else 0f

            // 6) Puntos interactivos con color de estado (los avisos laten).
            if (t >= 0.85f) {
                val a = ((t - 0.85f) / 0.15f).coerceIn(0f, 1f) * carHud.value
                for (h in Hotspot.entries) {
                    if (carHud.value <= 0.01f) break
                    // Con el capó abierto su punto quedaría en medio del motor: mandan las piezas.
                    if (h == Hotspot.HOOD && focused == Hotspot.HOOD) continue
                    val p = hotspotPosition(hud, h, proj)
                    if (!proj.faces(p, hotspotNormal(h, proj, hud))) continue
                    val s = proj.toScreen(p) ?: continue
                    val st = zoneStatus[h.zone] ?: Status.UNKNOWN
                    val col = if (st == Status.UNKNOWN) Hud.Cyan else Hud.status(st)
                    val r = 5.dp.toPx()
                    if (st == Status.SOON || st == Status.OVERDUE) {
                        drawCircle(col.copy(alpha = (1f - pulse) * 0.55f * a), radius = r * (1.4f + pulse * 2.4f), center = s)
                    }
                    drawCircle(col.copy(alpha = 0.25f * a), radius = r * 2.1f, center = s)
                    drawCircle(col.copy(alpha = a), radius = r, center = s, style = Stroke(1.6.dp.toPx()))
                    drawCircle(col.copy(alpha = a), radius = r * 0.45f, center = s)
                }
            }

            // 6b) Piezas del vano con su rótulo; la elegida, resaltada.
            if (bayA > 0f) drawEngineBay(textMeasurer, hud, proj, bayCards, selectedPart, bayA, pulse, bayLayout) else bayLayout.reset()

            // 7) Líneas desplegables hacia las tarjetas.
            val ci = calloutsIn.value
            if (ci > 0f) {
                val placed = callouts.mapNotNull { c ->
                    val h = calloutHotspot(c.zone, proj, hud) ?: return@mapNotNull null
                    val a = proj.toScreen(hotspotPosition(hud, h, proj)) ?: return@mapNotNull null
                    Triple(c, h, a)
                }
                // Esquina de cada tarjeta: la combinación con líneas más cortas, sin cruces ni pasar por
                // encima de otra tarjeta; solo se cambia si mejora claramente (si no, bailan al girar).
                calloutLayout.assign(placed.map { it.first.zone to it.third }, size, this)
                cardRects.clear()
                placed.forEachIndexed { i, (c, h, a) ->
                    val visible = focused == null || focused.zone == c.zone
                    // Con el vano a la vista, las tarjetas se apartan para dejar sitio a las piezas.
                    val bayFade = carHud.value
                    val stagger = ((ci - i * 0.12f) / 0.64f).coerceIn(0f, 1f)
                    if (stagger <= 0f) return@forEachIndexed
                    val rect = calloutLayout.rectFor(c.zone, size, this) ?: return@forEachIndexed
                    drawCallout(textMeasurer, c, a, rect, calloutRoute(a, rect, size, this), stagger, (if (visible) 1f else 0.18f) * bayFade)
                    if (visible && stagger >= 1f && bayFade > 0.5f) cardRects[c.zone] = rect
                }
            }
        }
    }
}

// ----------------------------------------------------------------------------------------------
// Parámetros de cámara

/**
 * Campo de visión horizontal (grados). Fijo en horizontal: si el visor crece en alto (capó abierto)
 * el coche no se agranda, solo se ve más por arriba y por abajo. Con el visor de 380 dp equivale a
 * los 30° verticales de antes en un móvil de unos 400 dp de ancho.
 */
private const val H_FOV_DEG = 32.0
private const val HOME_PITCH = 0.14f
/** Distancia de reposo: el coche entero cabe en diagonal con margen (a 8,2 m se cortaba el morro). */
private const val HOME_DISTANCE = 9.4f
private val HOME_TARGET = floatArrayOf(0f, 0.6f, 0f)
private const val INTRO_DISTANCE = 4.5f
private const val AUTO_ROTATE = 0.16f   // rad/s
private const val IDLE_MS = 3500L
/** Apertura máxima de capó, maletero y puerta del conductor (grados). */
private const val HOOD_ANGLE = 52f
private const val TRUNK_ANGLE = -62f
private const val DOOR_ANGLE = -60f
/** Apertura del capó (0..1) a partir de la cual se ven y se pueden tocar las piezas del vano. */
private const val BAY_VISIBLE_FROM = 0.75f
/**
 * Brillo emisivo de faros (blanco algo frío, LED) y pilotos de freno (rojo). Filament escala la
 * emisión con la exposición de la cámara, por eso los valores son altos; el bloom hace el halo.
 */
private val HEADLIGHT_GLOW = floatArrayOf(17f, 17.5f, 19f)
private val BRAKE_GLOW = floatArrayOf(24f, 0.8f, 0.5f)
/** Intensidad de la luz del estudio (IBL). */
private const val IBL_INTENSITY = 30_000f

/** Si el modelo comprado mira hacia otro eje, gíralo aquí (grados alrededor de Y). Ver README. */
const val CUSTOM_MODEL_ROTATION_Y = 0f

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun easeOut(t: Float) = 1f - (1f - t) * (1f - t) * (1f - t)
private fun easeInOut(t: Float) = if (t < 0.5f) 4 * t * t * t else 1 - (-2 * t + 2).let { it * it * it } / 2
private fun lerpAngle(a: Float, b: Float, t: Float): Float {
    val twoPi = (2 * PI).toFloat()
    var d = (b - a) % twoPi
    if (d > PI) d -= twoPi
    if (d < -PI) d += twoPi
    return a + d * t
}

// ----------------------------------------------------------------------------------------------
// Puntos y tarjetas

/** Posición del punto; la matrícula usa la delantera o la trasera según cuál se vea. */
private fun hotspotPosition(hud: CarHudModel, h: Hotspot, proj: Projection): FloatArray {
    val p = hud.position(h)
    if (h != Hotspot.PLATE) return p
    return if (proj.faces(p, h.normal)) p else floatArrayOf(-p[0], 0.43f, p[2])
}

private fun hotspotNormal(h: Hotspot, proj: Projection, hud: CarHudModel): FloatArray {
    if (h != Hotspot.PLATE) return h.normal
    return if (proj.faces(hud.position(h), h.normal)) h.normal else floatArrayOf(1f, 0f, 0f)
}

/** Para cada zona, el punto visible del que sale la línea. */
private fun calloutHotspot(zone: CarZone, proj: Projection, hud: CarHudModel): Hotspot? {
    val candidates = when (zone) {
        CarZone.TIRES -> listOf(Hotspot.WHEEL_FR, Hotspot.WHEEL_FL, Hotspot.WHEEL_RR, Hotspot.WHEEL_RL)
        CarZone.ENGINE -> listOf(Hotspot.HOOD)
        CarZone.FUEL -> listOf(Hotspot.FUEL)
        CarZone.DOCUMENTS -> listOf(Hotspot.PLATE)
        else -> emptyList()
    }
    return candidates.firstOrNull { proj.faces(hotspotPosition(hud, it, proj), hotspotNormal(it, proj, hud)) }
        ?: candidates.firstOrNull { it == Hotspot.PLATE }
}

private enum class Slot { TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

private fun slotFor(zone: CarZone) = when (zone) {
    CarZone.ENGINE -> Slot.TOP_LEFT
    CarZone.FUEL -> Slot.TOP_RIGHT
    CarZone.TIRES -> Slot.BOTTOM_LEFT
    else -> Slot.BOTTOM_RIGHT
}

private fun DrawScope.drawWireframe(hud: CarHudModel, proj: Projection, progress: Float, alpha: Float, scanX: Float?) {
    val glow = Hud.Cyan.copy(alpha = 0.18f * alpha)
    val core = Hud.Cyan.copy(alpha = 0.9f * alpha)
    for (line in hud.lines) {
        val n = line.size / 3
        val upTo = ceil(n * progress).toInt().coerceIn(0, n)
        if (upTo < 2) continue
        val path = Path()
        var started = false
        for (i in 0 until upTo) {
            val s = proj.toScreen(line[i * 3], line[i * 3 + 1], line[i * 3 + 2]) ?: continue
            if (!started) { path.moveTo(s.x, s.y); started = true } else path.lineTo(s.x, s.y)
        }
        drawPath(path, glow, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(path, core, style = Stroke(0.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
    // Brillo extra en la franja que está escaneando.
    if (scanX != null) {
        drawRect(Hud.Cyan.copy(alpha = 0.06f), topLeft = Offset(scanX - 2.dp.toPx(), 0f), size = Size(2.dp.toPx(), size.height))
    }
}

/** Rectángulo de la tarjeta en cada esquina del visor. */
private fun slotRect(slot: Slot, size: Size, d: androidx.compose.ui.unit.Density): Rect = with(d) {
    val pad = 12.dp.toPx(); val cardW = 142.dp.toPx(); val cardH = 56.dp.toPx()
    val left = slot == Slot.TOP_LEFT || slot == Slot.BOTTOM_LEFT
    val top = slot == Slot.TOP_LEFT || slot == Slot.TOP_RIGHT
    val x = if (left) pad else size.width - pad - cardW
    val y = if (top) pad + 4.dp.toPx() else size.height - pad - cardH - 6.dp.toPx()
    Rect(x, y, x + cardW, y + cardH)
}

/**
 * Recorrido de la línea desde el punto del coche hasta la tarjeta, sin volver hacia atrás:
 * - Si el punto queda al lado de la tarjeta, diagonal hasta un codo y entrada horizontal por el lateral.
 * - Si queda encima o debajo, diagonal hasta un codo y entrada vertical por arriba o por abajo.
 */
private fun calloutRoute(anchor: Offset, rect: Rect, size: Size, d: androidx.compose.ui.unit.Density): List<Offset> = with(d) {
    val leftCard = rect.center.x < size.width / 2
    val reach = 22.dp.toPx()
    val sideX = if (leftCard) rect.right else rect.left
    val beside = if (leftCard) anchor.x > rect.right + reach * 1.2f else anchor.x < rect.left - reach * 1.2f
    if (beside) {
        val y = rect.center.y
        listOf(anchor, Offset(sideX + if (leftCard) reach else -reach, y), Offset(sideX, y))
    } else {
        val x = anchor.x.coerceIn(rect.left + 18.dp.toPx(), rect.right - 18.dp.toPx())
        val above = anchor.y < rect.top
        val edgeY = if (above) rect.top else rect.bottom
        listOf(anchor, Offset(x, edgeY + if (above) -18.dp.toPx() else 18.dp.toPx()), Offset(x, edgeY))
    }
}

private fun cross(a: Offset, b: Offset, c: Offset, d: Offset): Boolean {
    fun o(p: Offset, q: Offset, r: Offset) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
    val o1 = o(a, b, c); val o2 = o(a, b, d); val o3 = o(c, d, a); val o4 = o(c, d, b)
    return (o1 > 0) != (o2 > 0) && (o3 > 0) != (o4 > 0)
}

private fun segmentHitsRect(a: Offset, b: Offset, r: Rect): Boolean {
    if (r.contains(a) || r.contains(b)) return true
    val corners = listOf(r.topLeft, r.topRight, r.bottomRight, r.bottomLeft)
    return corners.indices.any { cross(a, b, corners[it], corners[(it + 1) % 4]) }
}

/**
 * Reparto de tarjetas en las cuatro esquinas. Prueba todas las combinaciones (como mucho 24) y
 * puntúa: longitud de las líneas + fuerte penalización por cruces y por pasar sobre otra tarjeta.
 * Las tarjetas se deslizan hacia su esquina (sin saltos) y solo cambian si la mejora es clara.
 */
private class CalloutLayout {
    private val slots = mutableMapOf<CarZone, Slot>()
    private val pos = mutableMapOf<CarZone, Offset>()

    private fun cost(items: List<Pair<CarZone, Offset>>, assign: Map<CarZone, Slot>, size: Size, d: androidx.compose.ui.unit.Density): Float {
        val routes = items.map { (z, a) -> z to calloutRoute(a, slotRect(assign.getValue(z), size, d), size, d) }
        val rects = assign.mapValues { slotRect(it.value, size, d) }
        var c = 0f
        routes.forEach { (_, r) -> r.zipWithNext().forEach { (p, q) -> c += (q - p).getDistance() } }
        for (i in routes.indices) for (j in i + 1 until routes.size) {
            val ri = routes[i].second.zipWithNext(); val rj = routes[j].second.zipWithNext()
            if (ri.any { (a, b) -> rj.any { (c2, d2) -> cross(a, b, c2, d2) } }) c += 10_000f
        }
        routes.forEach { (z, r) ->
            rects.filterKeys { it != z }.values.forEach { rect -> if (r.zipWithNext().any { (a, b) -> segmentHitsRect(a, b, rect) }) c += 3_000f }
        }
        return c
    }

    fun assign(items: List<Pair<CarZone, Offset>>, size: Size, d: androidx.compose.ui.unit.Density) {
        if (items.isEmpty()) return
        fun perms(left: List<Slot>, k: Int): List<List<Slot>> =
            if (k == 0) listOf(emptyList()) else left.flatMap { s -> perms(left - s, k - 1).map { listOf(s) + it } }
        val options = perms(Slot.entries, items.size.coerceAtMost(4)).map { p -> items.map { it.first }.zip(p).toMap() }
        val best = options.minBy { cost(items, it, size, d) }
        val current = items.map { it.first }.takeIf { zs -> zs.all { it in slots } && zs.map { slots[it] }.toSet().size == zs.size }
            ?.associateWith { slots.getValue(it) }
        val keep = current != null && cost(items, current, size, d) <= cost(items, best, size, d) * 1.25f + 40f
        if (!keep) slots.putAll(best)
    }

    /** Posición actual de la tarjeta, deslizándose un tramo cada fotograma hacia su esquina. */
    fun rectFor(zone: CarZone, size: Size, d: androidx.compose.ui.unit.Density): Rect? {
        val target = slotRect(slots[zone] ?: return null, size, d)
        val p = pos[zone]?.let { it + (target.topLeft - it) * 0.18f } ?: target.topLeft
        pos[zone] = p
        return Rect(p, target.size)
    }
}

/**
 * Tarjetas de las piezas del vano motor, como las del coche: dos columnas en los laterales del visor
 * y una línea desplegable desde cada pieza. Las piezas de la mitad izquierda van a la columna
 * izquierda y se ordenan de arriba abajo según su altura en pantalla, así las líneas no se cruzan.
 * Las tarjetas se deslizan a su sitio al girar el coche y se pueden tocar ([hit]).
 */
private class BayLayout {
    private val pos = mutableMapOf<EnginePart, Offset>()
    /** Rectángulos de la última vez que se dibujaron (para saber qué tarjeta se toca). */
    val rects = mutableMapOf<EnginePart, Rect>()

    fun place(anchors: Map<EnginePart, Offset>, size: Size, d: androidx.compose.ui.unit.Density): Map<EnginePart, Rect> = with(d) {
        val w = BAY_CARD_W.dp.toPx(); val h = BAY_CARD_H.dp.toPx(); val pad = BAY_CARD_PAD.dp.toPx()
        // Mitad y mitad por posición horizontal (la columna izquierda se lleva la que sobre).
        val byX = anchors.entries.sortedBy { it.value.x }
        val leftN = (byX.size + 1) / 2
        val columns = listOf(byX.take(leftN) to true, byX.drop(leftN) to false)
        val out = mutableMapOf<EnginePart, Rect>()
        for ((items, left) in columns) {
            val sorted = items.sortedBy { it.value.y }
            if (sorted.isEmpty()) continue
            val gap = ((size.height - pad * 2 - h * sorted.size) / (sorted.size - 1).coerceAtLeast(1)).coerceIn(4.dp.toPx(), 14.dp.toPx())
            val total = h * sorted.size + gap * (sorted.size - 1)
            val top = ((size.height - total) / 2).coerceAtLeast(pad)
            sorted.forEachIndexed { i, (part, _) ->
                val target = Offset(if (left) pad else size.width - pad - w, top + i * (h + gap))
                val p = pos[part]?.let { it + (target - it) * 0.2f } ?: target
                pos[part] = p
                out[part] = Rect(p, Size(w, h))
            }
        }
        rects.clear(); rects.putAll(out)
        out
    }

    fun hit(tap: Offset): EnginePart? = rects.entries.firstOrNull { it.value.contains(tap) }?.key
    fun reset() { pos.clear(); rects.clear() }
}

/** Ancho y alto (dp) de las tarjetas del vano: más pequeñas que las del coche, caben 5 por columna. */
private const val BAY_CARD_W = 104
/** Margen de las tarjetas al borde y espacio libre (dp) que se deja alrededor de cada pieza. */
private const val BAY_CARD_PAD = 8
private const val BAY_PIECE_MARGIN = 18
private const val BAY_CARD_H = 46

private fun DrawScope.drawEngineBay(
    tm: TextMeasurer,
    hud: CarHudModel,
    proj: Projection,
    cards: Map<EnginePart, Callout>,
    selected: EnginePart?,
    progress: Float,
    pulse: Float,
    layout: BayLayout,
) {
    val anchors = EnginePart.entries.mapNotNull { p -> proj.toScreen(hud.position(p))?.let { p to it } }.toMap()
    val rects = layout.place(anchors, size, this)
    // Orden de aparición: de arriba abajo, alternando columnas.
    val order = rects.entries.sortedBy { it.value.top }.map { it.key }
    order.forEachIndexed { i, part ->
        val anchor = anchors[part] ?: return@forEachIndexed
        val rect = rects[part] ?: return@forEachIndexed
        val c = cards[part] ?: Callout(CarZone.ENGINE, part.short, "—", "", Status.UNKNOWN)
        val isSel = part == selected
        val stagger = ((progress - i * 0.06f) / 0.55f).coerceIn(0f, 1f)
        if (stagger <= 0f) return@forEachIndexed
        val alpha = if (selected == null || isSel) 1f else 0.4f
        val col = if (c.status == Status.UNKNOWN) Hud.Cyan else Hud.status(c.status)
        // Punto de la pieza: late si es la elegida o si pide atención.
        val r = 4.dp.toPx()
        if (isSel) drawCircle(col.copy(alpha = (1f - pulse) * 0.6f), radius = r * (1.6f + pulse * 2.6f), center = anchor)
        else if (c.status == Status.SOON || c.status == Status.OVERDUE) drawCircle(col.copy(alpha = (1f - pulse) * 0.4f * alpha), radius = r * (1.3f + pulse * 1.8f), center = anchor)
        drawCircle(Color.Black.copy(alpha = 0.5f * alpha * stagger), radius = r * 1.9f, center = anchor)
        drawCircle(col.copy(alpha = alpha * stagger), radius = r, center = anchor, style = Stroke(1.4.dp.toPx()))
        // Siempre entrando por el lateral interior de la tarjeta: en vertical cruzaría las de la columna.
        val leftCard = rect.center.x < size.width / 2
        val sideX = if (leftCard) rect.right else rect.left
        val elbow = Offset(sideX + (if (leftCard) 1 else -1) * 16.dp.toPx(), rect.center.y)
        drawCallout(tm, c, anchor, rect, listOf(anchor, elbow, Offset(sideX, rect.center.y)), stagger, alpha, compact = true, highlight = isSel)
    }
}

private fun DrawScope.drawCallout(
    tm: TextMeasurer,
    c: Callout,
    anchor: Offset,
    rect: Rect,
    route: List<Offset>,
    progress: Float,
    alpha: Float,
    /** Tarjeta pequeña (piezas del vano motor). */
    compact: Boolean = false,
    /** Borde y fondo más marcados (pieza elegida). */
    highlight: Boolean = false,
) {
    val cardX = rect.left; val cardY = rect.top; val cardW = rect.width

    val color = if (c.status == Status.UNKNOWN) Hud.Cyan else Hud.status(c.status)
    val path = Path().apply { moveTo(route[0].x, route[0].y); route.drop(1).forEach { lineTo(it.x, it.y) } }
    val lineP = (progress / 0.6f).coerceIn(0f, 1f)
    val measure = PathMeasure().apply { setPath(path, false) }
    val seg = Path()
    measure.getSegment(0f, measure.length * lineP, seg, true)
    drawPath(seg, color.copy(alpha = 0.22f * alpha), style = Stroke((if (compact) 4 else 5).dp.toPx(), cap = StrokeCap.Round))
    drawPath(seg, color.copy(alpha = 0.95f * alpha), style = Stroke((if (highlight) 1.8 else if (compact) 1.0 else 1.2).dp.toPx(), cap = StrokeCap.Round))
    drawCircle(color.copy(alpha = alpha), radius = 2.5.dp.toPx(), center = anchor)

    val cardA = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f) * alpha
    if (cardA <= 0f) return
    val corner = CornerRadius((if (compact) 8 else 10).dp.toPx())
    drawRoundRect(Color(0xE00A131C).copy(alpha = 0.88f * cardA), rect.topLeft, rect.size, corner)
    if (highlight) drawRoundRect(color.copy(alpha = 0.14f * cardA), rect.topLeft, rect.size, corner)
    drawRoundRect(color.copy(alpha = (if (highlight) 0.95f else 0.55f) * cardA), rect.topLeft, rect.size, corner,
        style = Stroke((if (highlight) 1.6 else 1.0).dp.toPx()))
    val padX = (if (compact) 8 else 10).dp.toPx()
    val inner = (cardW - padX * 2).toInt()
    val textX = cardX + padX
    // Medidas de texto: normal (56 dp de alto) o compacta (46 dp).
    val (titleSp, valueSp, detailSp) = if (compact) Triple(8.sp, 12.5.sp, 9.sp) else Triple(9.sp, 15.sp, 10.sp)
    val (titleY, valueY, detailY) = if (compact) Triple(5, 15, 31) else Triple(7, 19, 38)
    drawText(
        tm.measure(c.title.uppercase(), TextStyle(color = Hud.TextMuted.copy(alpha = cardA), fontSize = titleSp, letterSpacing = 1.sp, fontWeight = FontWeight.Medium),
            maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = inner)),
        topLeft = Offset(textX, cardY + titleY.dp.toPx()),
    )
    drawText(
        tm.measure(c.value, TextStyle(color = Hud.Text.copy(alpha = cardA), fontSize = valueSp, fontWeight = FontWeight.SemiBold),
            maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = inner)),
        topLeft = Offset(textX, cardY + valueY.dp.toPx()),
    )
    drawText(
        tm.measure(c.detail, TextStyle(color = color.copy(alpha = 0.9f * cardA), fontSize = detailSp),
            maxLines = 1, overflow = TextOverflow.Ellipsis, constraints = Constraints(maxWidth = inner)),
        topLeft = Offset(textX, cardY + detailY.dp.toPx()),
    )
}

