package dev.nullsect0r.logbook.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.nullsect0r.logbook.ui.theme.LocalPalette
import dev.nullsect0r.logbook.ui.theme.MapStyle
import dev.nullsect0r.logbook.ui.theme.Square
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/**
 * Pick a place's centre (PLAN §8b): the pin stays in the middle and the map moves under it, with
 * the radius drawn as a circle. [onMove] gets the centre when the map settles.
 */
@Composable
fun PlaceMap(lat: Double, lng: Double, radiusM: Int, zoom: Double?, onMove: (Double, Double) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val radius by rememberUpdatedState(radiusM)
    val moved by rememberUpdatedState(onMove)
    var style by remember { mutableStateOf<Style?>(null) }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    val view = remember {
        MapLibre.getInstance(ctx.applicationContext)
        MapView(ctx, MapLibreMapOptions.createFromAttributes(ctx).attributionEnabled(false).logoEnabled(false)
            .compassEnabled(false).rotateGesturesEnabled(false).tiltGesturesEnabled(false)).apply { onCreate(null) }
    }
    DisposableEffect(lifecycle, view) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) view.onStop()
            view.onDestroy()
        }
    }
    val json = remember(p) { MapStyle.json(p) }
    LaunchedEffect(view, json) {
        view.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = false
            m.cameraPosition = CameraPosition.Builder().target(LatLng(lat, lng)).zoom(zoom ?: zoomFor(radiusM)).build()
            m.setStyle(Style.Builder().fromJson(json)) { s -> style = s; drawRadius(s, m.cameraPosition.target, radius) }
            m.addOnCameraMoveListener { style?.let { s -> drawRadius(s, m.cameraPosition.target, radius) } }
            m.addOnCameraIdleListener { m.cameraPosition.target?.let { t -> moved(t.latitude, t.longitude) } }
        }
    }
    LaunchedEffect(radiusM, style) { val m = map; val s = style; if (m != null && s != null) drawRadius(s, m.cameraPosition.target, radiusM) }

    Box(modifier.semantics { contentDescription = "Map. Drag to move the pin." }) {
        AndroidView({ view }, Modifier.fillMaxSize())
        // The pin: a square head on a stem, its foot on the centre.
        Column(Modifier.align(Alignment.Center).offset(y = (-13).dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(16.dp).background(p.signal, Square).border(2.dp, p.paper, Square))
            Box(Modifier.width(2.dp).height(10.dp).background(p.ink))
        }
    }
}

private fun zoomFor(radiusM: Int) = (16.5 - ln(radiusM / 150.0) / ln(2.0)).coerceIn(12.0, 18.0)

private fun drawRadius(s: Style, c: LatLng?, radiusM: Int) {
    c ?: return
    val n = 72
    val dLat = radiusM / 111_320.0
    val dLng = dLat / cos(Math.toRadians(c.latitude)).coerceAtLeast(0.01)
    val ring = (0..n).map { i -> val a = 2 * PI * i / n; Point.fromLngLat(c.longitude + dLng * cos(a), c.latitude + dLat * sin(a)) }
    runCatching { s.getSourceAs<GeoJsonSource>(MapStyle.RADIUS_SOURCE)?.setGeoJson(Polygon.fromLngLats(listOf(ring))) }
}
